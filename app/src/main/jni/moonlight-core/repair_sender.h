#pragma once
#include <pthread.h>

// The receive thread only copies a request. No ENet lock, encryption, or
// socket service while it is responsible for draining the video socket.
void sendVideoRepairNow(const uint8_t payload[12]);

static struct {
    pthread_mutex_t lock;
    pthread_cond_t ready;
    pthread_t thread;
    bool running;
    unsigned head, count;
    struct {
        uint8_t bytes[12];
        uint64_t queued;
    } entries[64];
} repairSender = { .lock = PTHREAD_MUTEX_INITIALIZER, .ready = PTHREAD_COND_INITIALIZER };

static void* repairSenderLoop(void* unused) {
    pthread_mutex_lock(&repairSender.lock);
    while (repairSender.running) {
        if (!repairSender.count) {
            pthread_cond_wait(&repairSender.ready, &repairSender.lock);
            continue;
        }
        unsigned i = repairSender.head;
        uint8_t bytes[12];
        memcpy(bytes, repairSender.entries[i].bytes, sizeof(bytes));
        uint64_t queued = repairSender.entries[i].queued;
        repairSender.head = (i + 1) % 64;
        repairSender.count--;
        pthread_mutex_unlock(&repairSender.lock);
        if (PltGetMillis() - queued < REPAIR_MAX_WAIT_MS) sendVideoRepairNow(bytes);
        pthread_mutex_lock(&repairSender.lock);
    }
    pthread_mutex_unlock(&repairSender.lock);
    return NULL;
}

static bool startRepairSender(void) {
    repairSender.head = repairSender.count = 0;
    repairSender.running = true;
    if (pthread_create(&repairSender.thread, NULL, repairSenderLoop, NULL) != 0) {
        repairSender.running = false;
        Limelog("Repair sender unavailable, using standard video queue\n");
    }
    return repairSender.running;
}

static void stopRepairSender(void) {
    if (!repairSender.running) return;
    pthread_mutex_lock(&repairSender.lock);
    repairSender.running = false;
    pthread_cond_signal(&repairSender.ready);
    pthread_mutex_unlock(&repairSender.lock);
    pthread_join(repairSender.thread, NULL);
}

bool sendVideoRepair(const uint8_t payload[12]) {
    pthread_mutex_lock(&repairSender.lock);
    bool queued = repairSender.running && repairSender.count < 64;
    if (queued) {
        unsigned i = (repairSender.head + repairSender.count++) % 64;
        memcpy(repairSender.entries[i].bytes, payload, 12);
        repairSender.entries[i].queued = PltGetMillis();
        pthread_cond_signal(&repairSender.ready);
    }
    pthread_mutex_unlock(&repairSender.lock);
    if (!queued) Limelog("Repair sender queue full\n");
    return queued;
}
