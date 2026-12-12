#pragma once
#include <pthread.h>
#include <semaphore.h>
#include <stdatomic.h>
#include <errno.h>

bool networkFeedbackAvailable(void);
void sendNetworkFeedback(const uint32_t fields[16]);

// Only VideoRecv owns the open block, window and sequence. The decoder
// publishes a frame number. The control worker owns the mailbox while full.
typedef struct {
    uint32_t bytes, data, missing, burst, recovered, failed, used, late, reordered;
} NetworkWindow;

static struct {
    NetworkWindow window;
    uint32_t sequence, failedFrame;
    uint64_t start;
    uint16_t highest;
    bool haveHighest, rejected;
    struct {
        unsigned data, used;
        uint64_t seen[16];
    } current;
} feedback;

static struct {
    _Atomic bool running, full;
    _Atomic uint32_t goodFrame;
    uint32_t fields[16];
    sem_t ready;
    pthread_t thread;
} reporter;

void feedbackSubmitted(uint32_t frame) {
    atomic_store(&reporter.goodFrame, frame);
}

// Remember only requests actually handed to ENet. Match each sequence once,
// within a short horizon, including requests for an entirely absent group.
static _Atomic uint64_t requestedAt[4096];

static void feedbackRequested(const uint8_t payload[12], uint64_t now) {
    if (!reporter.running) return;
    uint16_t base = (payload[2] << 8) | payload[3];
    for (unsigned i = 0; i < 64; i++) {
        if (!(payload[11 - i / 8] & (1u << (i % 8)))) continue;
        uint16_t seq = base + i;
        atomic_store(&requestedAt[seq % 4096], ((now + 1) << 16) | seq);
    }
}

static bool feedbackMatch(uint16_t seq, uint64_t arrival) {
    _Atomic uint64_t* slot = &requestedAt[seq % 4096];
    uint64_t stamp = atomic_load(slot);
    return stamp && (uint16_t)stamp == seq && arrival + 1 - (stamp >> 16) <= 250 &&
           atomic_compare_exchange_strong(slot, &stamp, 0);
}

static void feedbackFinish(bool success, uint32_t frame) {
    NetworkWindow* w = &feedback.window;
    unsigned burst = 0, lost = 0;
    for (unsigned i = 0; i < feedback.current.data; i++) {
        if (feedback.current.seen[i / 64] & (UINT64_C(1) << (i % 64))) burst = 0;
        else {
            lost++;
            if (++burst > w->burst) w->burst = burst;
        }
    }
    w->data += feedback.current.data;
    w->missing += lost;
    if (success) {
        w->recovered += lost != 0;
        w->used += feedback.current.used;
    }
    else {
        w->failed++;
        feedback.failedFrame = frame;
    }
    memset(&feedback.current, 0, sizeof(feedback.current));
}

static void feedbackPoll(uint64_t now) {
    NetworkWindow* w = &feedback.window;
    uint64_t elapsed = now - feedback.start;
    if (elapsed < 200 && (elapsed < 80 || !(w->failed || w->used || w->recovered))) return;
    feedback.start = now;
    feedback.sequence++;
    // Never replay an old window after suspend or a blocked control stream.
    if (elapsed <= 5000 && !reporter.full) {
        uint32_t rtt = 0, jitter = 0;
        LiGetEstimatedRttInfo(&rtt, &jitter);
        uint32_t fields[16] = {
            1, feedback.sequence, (uint32_t)elapsed, w->bytes, w->data, w->missing,
            w->burst, w->recovered, w->failed, w->used, w->late, w->reordered,
            atomic_load(&reporter.goodFrame), feedback.failedFrame, rtt, jitter
        };
        for (unsigned i = 0; i < 16; i++) reporter.fields[i] = BE32(fields[i]);
        reporter.full = true;
        sem_post(&reporter.ready);
    }
    *w = (NetworkWindow){0};
}

static void* feedbackLoop(void* unused) {
    while (reporter.running) {
        if (sem_wait(&reporter.ready) != 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (!reporter.running) break;
        sendNetworkFeedback(reporter.fields);
        reporter.full = false;
    }
    return NULL;
}

static void startFeedback(void) {
    if (!networkFeedbackAvailable() || sem_init(&reporter.ready, 0, 0)) return;
    memset(requestedAt, 0, sizeof(requestedAt));
    memset(&feedback, 0, sizeof(feedback));
    feedback.start = PltGetMillis();
    reporter.goodFrame = 0;
    reporter.full = false;
    reporter.running = true;
    if (pthread_create(&reporter.thread, NULL, feedbackLoop, NULL)) {
        reporter.running = false;
        sem_destroy(&reporter.ready);
    }
}

static void stopFeedback(void) {
    if (!atomic_exchange(&reporter.running, false)) return;
    sem_post(&reporter.ready);
    pthread_join(reporter.thread, NULL);
    sem_destroy(&reporter.ready);
}
