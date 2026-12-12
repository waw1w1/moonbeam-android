#pragma once
#include <errno.h>
#include <pthread.h>
#include <semaphore.h>
#include <stdatomic.h>

bool sendVideoRepairNow(const uint8_t payload[12], bool retry, uint64_t deadline);

typedef struct {
    uint8_t bytes[12];
    uint64_t deadline;
    unsigned packets;
} RepairRequest;

// One producer (VideoRecv), one consumer. Publish only fully copied entries.
// Bounded, independent lanes keep retries from crowding out first attempts.
typedef struct {
    _Atomic unsigned read, write;
    RepairRequest entries[32];
} RepairLane;

static struct {
    sem_t ready;
    pthread_t thread;
    _Atomic bool running;
    RepairLane first, retry;
    _Atomic unsigned full, expired, refused;
} repairSender;

static bool takeRepair(RepairLane* lane, RepairRequest* request) {
    unsigned read = atomic_load_explicit(&lane->read, memory_order_relaxed);
    if (read == atomic_load_explicit(&lane->write, memory_order_acquire)) return false;
    *request = lane->entries[read % 32];
    atomic_store_explicit(&lane->read, read + 1, memory_order_release);
    return true;
}

static void* repairSenderLoop(void* unused) {
    while (atomic_load(&repairSender.running)) {
        if (sem_wait(&repairSender.ready) != 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (!atomic_load(&repairSender.running)) break;
        RepairRequest request;
        bool retry = !takeRepair(&repairSender.first, &request);
        if (retry && !takeRepair(&repairSender.retry, &request)) continue;
        if (PltGetMillis() >= request.deadline)
            atomic_fetch_add(&repairSender.expired, request.packets);
        else {
            uint64_t sent = PltGetMillis();
            if (sendVideoRepairNow(request.bytes, retry, request.deadline))
                feedbackRequested(request.bytes, sent);
            else atomic_fetch_add(&repairSender.refused, request.packets);
        }
    }
    return NULL;
}

static bool startRepairSender(void) {
    if (sem_init(&repairSender.ready, 0, 0) != 0) return false;
    repairSender.first.read = repairSender.first.write = 0;
    repairSender.retry.read = repairSender.retry.write = 0;
    repairSender.full = repairSender.expired = repairSender.refused = 0;
    repairSender.running = true;
    if (pthread_create(&repairSender.thread, NULL, repairSenderLoop, NULL) != 0) {
        repairSender.running = false;
        sem_destroy(&repairSender.ready);
        Limelog("Repair sender unavailable, using standard video queue\n");
    }
    return repairSender.running;
}

// Counts are in requested RTP packets, not control messages. Only full-queue
// drops precede the existing 0x5512 requested counter.
void logRepairSenderDrops(void) {
    unsigned full = atomic_exchange(&repairSender.full, 0);
    unsigned expired = atomic_exchange(&repairSender.expired, 0);
    unsigned refused = atomic_exchange(&repairSender.refused, 0);
    if (full || expired || refused) {
        Limelog("Repair sender: queue full=%u expired=%u ENet refused/late=%u\n", full, expired, refused);
    }
}

static void stopRepairSender(void) {
    if (!atomic_exchange(&repairSender.running, false)) return;
    sem_post(&repairSender.ready);
    pthread_join(repairSender.thread, NULL);
    sem_destroy(&repairSender.ready);
    logRepairSenderDrops();
}

bool sendVideoRepair(const uint8_t payload[12], bool retry, uint64_t deadline) {
    if (!atomic_load(&repairSender.running) || PltGetMillis() >= deadline) return false;
    RepairLane* lane = retry ? &repairSender.retry : &repairSender.first;
    unsigned write = atomic_load_explicit(&lane->write, memory_order_relaxed);
    uint64_t mask;
    memcpy(&mask, payload + 4, sizeof(mask));
    unsigned packets = __builtin_popcountll(mask);
    if (write - atomic_load_explicit(&lane->read, memory_order_acquire) >= (retry ? 16u : 32u)) {
        atomic_fetch_add(&repairSender.full, packets);
        return false;
    }
    RepairRequest* request = &lane->entries[write % 32];
    memcpy(request->bytes, payload, 12);
    request->deadline = deadline;
    request->packets = packets;
    atomic_store_explicit(&lane->write, write + 1, memory_order_release);
    sem_post(&repairSender.ready);
    return true;
}
