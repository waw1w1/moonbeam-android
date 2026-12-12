#pragma once
#include <stdatomic.h>

bool videoRepairAvailable(void);
bool sendVideoRepair(const uint8_t payload[12], bool retry, uint64_t deadline);
bool hintVideoFrameLoss(uint32_t frame);
void clearVideoFrameHint(void);

// Only VideoRecv writes the cumulative counters. The reporter exchanges the
// window maximum, encoded as ms+1 so zero is distinguishable from no sample.
static struct {
    _Atomic uint32_t fecTimeout, gapTimeout, capacityDrops, requested, recovered, maxGap;
    uint64_t lastPacketMs;
} repairStats;

static void repairRecordReceive(uint64_t now) {
    if (repairStats.lastPacketMs) {
        uint32_t gap = (uint32_t)(now - repairStats.lastPacketMs) + 1;
        uint32_t old = atomic_load(&repairStats.maxGap);
        while (old < gap && !atomic_compare_exchange_weak(&repairStats.maxGap, &old, gap)) {}
    }
    repairStats.lastPacketMs = now;
}

void snapshotVideoRepair(uint32_t sequence, uint32_t fields[8]) {
    fields[0] = BE32(1);
    fields[1] = BE32(sequence);
    fields[2] = BE32(atomic_load(&repairStats.fecTimeout));
    fields[3] = BE32(atomic_load(&repairStats.gapTimeout));
    fields[4] = BE32(atomic_load(&repairStats.capacityDrops));
    fields[5] = BE32(atomic_load(&repairStats.requested));
    fields[6] = BE32(atomic_load(&repairStats.recovered));
    uint32_t gap = atomic_exchange(&repairStats.maxGap, 0);
    fields[7] = BE32(gap - 1);
}

#define REPAIR_MAX_WAIT_MS 42
// Retain at most one frame during silence. This is a cleanup timer only;
// the active deadline, NACK budget and RFI timing never move.
#define REPAIR_IDLE_RETENTION_MS 90

static unsigned repairBudget(uint32_t rtt) {
    unsigned margin = 12;
    if (reporter.running) {
        uint32_t jitter = 0;
        LiGetEstimatedRttInfo(NULL, &jitter);
        // Preserve room for one retry on stable links. Do not extend the
        // 42 ms ceiling on paths with high RTT variation.
        margin = jitter >= 6 ? 20 : 8 + 2 * jitter;
    }
    return rtt >= REPAIR_MAX_WAIT_MS - margin ? REPAIR_MAX_WAIT_MS : rtt + margin;
}

// Single owner: VideoRecv. Keep the original packet allocation and queue entry.
// At most 16 groups and 2048 deferred datagrams (also capped at 4 MiB).
typedef struct {
    uint32_t frame;
    uint16_t base, data, count, span;
    uint8_t block, lastBlock, attempts, gapAttempts, rtt;
    bool requested, gapRequested;
    uint64_t gapRequestAt;
    uint64_t seen[16], matched[16], deadline, requestAt;
    unsigned highest;
    PRTPV_QUEUE_ENTRY first, last;
} RepairGroup;

static struct {
    bool enabled;
    bool haveNext;
    uint16_t nextSeq;
    unsigned count, held;
    uint64_t nextBlockDeadline;
    uint64_t passiveUntil;
    bool passiveChecked, passiveRejected;
    uint64_t arrivalMs;
    bool haveArrival;
    RepairGroup groups[16];
} repair;

static bool repairSend(uint16_t base, uint64_t mask, bool retry, uint64_t deadline) {
    uint8_t payload[12] = {1, 0, (uint8_t)(base >> 8), (uint8_t)base};
    for (int i = 0; i < 8; i++) payload[11 - i] = (uint8_t)(mask >> (8 * i));
    if (!sendVideoRepair(payload, retry, deadline)) return false;
    if (mask) atomic_fetch_add(&repairStats.requested, __builtin_popcountll(mask));
    return true;
}

static void repairRemove(void) {
    PRTPV_QUEUE_ENTRY e = repair.groups[0].first;
    while (e) {
        PRTPV_QUEUE_ENTRY next = e->next;
        free(e->packet);
        repair.held--;
        e = next;
    }
    repair.count--;
    memmove(repair.groups, repair.groups + 1, repair.count * sizeof(RepairGroup));
}

static void finishPassiveRepair(void) {
    if (repair.passiveUntil) {
        clearVideoFrameHint();
        repair.passiveUntil = 0;
        repair.passiveChecked = repair.passiveRejected = false;
    }
}

static void repairClear(void) {
    finishPassiveRepair();
    while (repair.count) repairRemove();
    repair.nextBlockDeadline = 0;
    repair.haveNext = false;
    repair.haveArrival = false;
    repair.enabled = false;
}

static void repairStart(bool enabled) {
    repairClear();
    atomic_store(&repairStats.fecTimeout, 0);
    atomic_store(&repairStats.gapTimeout, 0);
    atomic_store(&repairStats.capacityDrops, 0);
    atomic_store(&repairStats.requested, 0);
    atomic_store(&repairStats.recovered, 0);
    atomic_store(&repairStats.maxGap, 0);
    repairStats.lastPacketMs = 0;
    repair.enabled = enabled;
    if (enabled) repairSend(0, 0, false, PltGetMillis() + REPAIR_MAX_WAIT_MS);
}

static bool repairStale(PRTP_VIDEO_QUEUE q, uint32_t frame, unsigned block) {
    return (int32_t)(frame - q->currentFrameNumber) < 0 ||
           (frame == q->currentFrameNumber && block < q->multiFecCurrentBlockNumber);
}

// A sequence discontinuity alone is not loss. Require a skipped frame/block
// as well, and include every scheduled parity shard in the previous span.
static unsigned repairGap(PRTP_VIDEO_QUEUE q, unsigned i, uint16_t* base) {
    RepairGroup* g = &repair.groups[i];
    uint32_t frame;
    unsigned block;
    if (i == 0) {
        if (!repair.haveNext || q->pendingFecBlockList.count) return 0;
        *base = repair.nextSeq;
        frame = q->currentFrameNumber;
        block = q->multiFecCurrentBlockNumber;
    }
    else {
        RepairGroup* prev = g - 1;
        *base = (uint16_t)(prev->base + prev->span);
        frame = prev->frame + (prev->block == prev->lastBlock);
        block = prev->block == prev->lastBlock ? 0 : prev->block + 1;
    }
    if (g->frame - frame > 8 || (frame == g->frame && g->block <= block)) return 0;
    unsigned gap = (uint16_t)(g->base - *base);
    return gap <= 512 ? gap : 0;
}

static uint64_t repairMask(unsigned bits) {
    return bits >= 64 ? UINT64_MAX : (UINT64_C(1) << bits) - 1;
}

static bool repairBeyondParity(const RepairGroup* g) {
    unsigned holes = g->highest + 1 - g->count;
    return holes > (unsigned)(g->span - g->data);
}

static uint64_t repairRetryAt(RepairGroup* g, uint64_t now) {
    // Prefer one RTT, but leave enough time for the second response.
    if (g->deadline <= now + g->rtt + 3) return g->deadline;
    uint64_t latest = g->deadline - g->rtt - 1;
    uint64_t retry = now + (g->rtt < 3 ? 3 : g->rtt);
    return retry < latest ? retry : latest;
}

// Advance the depacketizer exactly as on a normal timeout. Keep the hint
// live during notifyFrameLost() so the same RFI is not transmitted twice.
static void discardRepairFrame(PRTP_VIDEO_QUEUE q) {
    if (reporter.running) feedbackFinish(false, q->currentFrameNumber);
    if (q->pendingFecBlockList.count) reportFinalFrameFecStatus(q);
    RtpvCleanupQueue(q);
    notifyFrameLost(q->currentFrameNumber, false);
    finishPassiveRepair();
    q->currentFrameNumber++;
    q->multiFecCurrentBlockNumber = 0;
    q->reportedLostFrame = false;
    repair.nextBlockDeadline = 0;
    repair.haveNext = false;
}

static void discardPassiveRepair(PRTP_VIDEO_QUEUE q) {
    LC_ASSERT(repair.passiveUntil && repair.count <= 1);
    discardRepairFrame(q);
    if (repair.count) repairRemove();
}

// Feed the front group immediately, including parity. Future groups can request
// their own repairs in parallel, but cannot displace an incomplete front group.
static int repairTick(PRTP_VIDEO_QUEUE q, uint64_t now) {
    if (repair.passiveUntil && now >= repair.passiveUntil) discardPassiveRepair(q);
    while (repair.count) {
        RepairGroup* g = repair.groups;
        uint16_t base;
        if (repairStale(q, g->frame, g->block)) {
            repairRemove();
            continue;
        }
        if (repairGap(q, 0, &base)) {
            if (now < g->deadline) break;
            repairStats.gapTimeout++;
            Limelog("Repair: whole group expired before frame %u block %u\n", g->frame, g->block);
        }
        else if (!q->pendingFecBlockList.count &&
                 (g->frame != q->currentFrameNumber || g->block != q->multiFecCurrentBlockNumber)) {
            Limelog("Repair: no bounded RTP gap for %u/%u -> %u/%u (trusted=%d, seq=%u -> %u)\n",
                    q->currentFrameNumber, q->multiFecCurrentBlockNumber, g->frame, g->block,
                    repair.haveNext, repair.nextSeq, g->base);
        }
        bool accepted = false;
        while (g->first && !repairStale(q, g->frame, g->block)) {
            PRTPV_QUEUE_ENTRY e = g->first;
            g->first = e->next;
            if (!g->first) g->last = NULL;
            repair.held--;
            // A retransmission is deliberately out of order. Use the queue's
            // existing reordering mode to suppress speculative RFI until expiry.
            q->receivedOosData = true;
            q->lastOosFramePresentationTimestamp = (uint64_t)e->packet->timestamp * 1000 / PTS_DIVISOR;
            unsigned index = (uint16_t)(e->packet->sequenceNumber - g->base);
            bool matched = index < g->data && (g->matched[index / 64] & (UINT64_C(1) << (index % 64)));
            accepted = feedbackAdd(q, e->packet, e->length, e, matched) == RTPF_RET_QUEUED;
            if (!accepted) free(e->packet);
        }
        if (q->pendingFecBlockList.count && !repairStale(q, g->frame, g->block)) {
            if (repair.passiveUntil) return (int)(repair.passiveUntil - now);
            if (now < g->deadline) break;
            repairStats.fecTimeout++;
            if (repair.count == 1 && !q->reportedLostFrame && g->count < g->data &&
                now < g->deadline + REPAIR_IDLE_RETENTION_MS && hintVideoFrameLoss(g->frame)) {
                repair.passiveUntil = g->deadline + REPAIR_IDLE_RETENTION_MS;
                return (int)(repair.passiveUntil - now);
            }
            Limelog("Repair: FEC expired at %u/%u, received %u of %u needed\n",
                    g->frame, g->block, q->pendingFecBlockList.count, g->data);
            discardRepairFrame(q);
        }
        else {
            // Only a successfully completed group establishes a trusted boundary.
            repair.haveNext = accepted && !repair.passiveRejected && (g->block == g->lastBlock ?
                q->currentFrameNumber == g->frame + 1 && !q->multiFecCurrentBlockNumber :
                q->currentFrameNumber == g->frame && q->multiFecCurrentBlockNumber == g->block + 1);
            if (repair.haveNext && g->requested && g->count >= g->data) repairStats.recovered++;
            repair.nextSeq = (uint16_t)(g->base + g->span);
            if (q->currentFrameNumber != g->frame) finishPassiveRepair();
        }
        repairRemove();
    }

    // A completed non-final block can be stranded if the next block never starts.
    if (!repair.count && q->completedFecBlockList.count) {
        if (repair.passiveUntil) {
            // A late non-final block cannot open another active wait.
            repair.nextBlockDeadline = repair.passiveUntil;
            return (int)(repair.passiveUntil - now);
        }
        if (!repair.nextBlockDeadline) {
            uint32_t rtt = 24;
            LiGetEstimatedRttInfo(&rtt, NULL);
            repair.nextBlockDeadline = now + repairBudget(rtt);
        }
        if (now < repair.nextBlockDeadline) return (int)(repair.nextBlockDeadline - now);
        repairStats.gapTimeout++;
        Limelog("Repair: no next block at %u/%u\n", q->currentFrameNumber, q->multiFecCurrentBlockNumber);
        discardRepairFrame(q);
    }
    repair.nextBlockDeadline = 0;
    uint64_t wake = now + REPAIR_MAX_WAIT_MS;
    for (unsigned i = 0; i < repair.count; i++) {
        RepairGroup* g = &repair.groups[i];
        if (i == 0 && g->deadline < wake) wake = g->deadline;
        uint16_t base;
        unsigned gap = repairGap(q, i, &base);
        if (gap && now < g->deadline && g->gapAttempts < 2) {
            if (now >= g->gapRequestAt) {
                for (unsigned j = 0; j < gap; j += 64)
                    g->gapRequested |= repairSend((uint16_t)(base + j), repairMask(gap - j), g->gapAttempts != 0, g->deadline);
                g->gapAttempts++;
                g->gapRequestAt = repairRetryAt(g, now);
            }
            if (g->gapAttempts < 2 && g->gapRequestAt < wake) wake = g->gapRequestAt;
        }
        if (g->count >= g->data || g->attempts >= 2 || now >= g->deadline) continue;
        if (now >= g->requestAt) {
            // Every received parity shard counts towards reconstruction. Keep
            // redundancy for losses on the return path, and start the retry
            // from the other end to cover data not requested on the first pass.
            unsigned need = g->data - g->count;
            // Smaller margins lost recoverable groups under heavy return-path
            // loss. Keep small masks intact and trim only large excesses.
            unsigned budget = 3 * need + (g->attempts ? 12 : 10);
            unsigned limit = g->data;
            if (reporter.running && !g->attempts && g->highest + 1 < g->data &&
                repairBeyondParity(g) && i + 1 == repair.count)
                limit = g->highest + 1; // Early NACK: exclude the unobserved tail.
            unsigned words = (limit + 63) / 64;
            for (unsigned k = 0; k < words && budget; k++) {
                unsigned word = g->attempts ? words - 1 - k : k;
                unsigned j = word * 64;
                uint64_t missing = repairMask(limit - j) & ~g->seen[word];
                unsigned count = __builtin_popcountll(missing);
                while (count > budget) {
                    if (g->attempts) missing &= missing - 1;
                    else missing ^= UINT64_C(1) << (63 - __builtin_clzll(missing));
                    count--;
                }
                if (missing) g->requested |= repairSend((uint16_t)(g->base + j), missing, g->attempts != 0, g->deadline);
                budget -= count;
            }
            g->attempts++;
            g->requestAt = repairRetryAt(g, now);
        }
        if (g->attempts < 2 && g->requestAt < wake) wake = g->requestAt;
    }
    return (int)(wake - now);
}

static int repairAdd(PRTP_VIDEO_QUEUE q, PRTP_PACKET p, int length, PRTPV_QUEUE_ENTRY e) {
    if (!repair.enabled) return feedbackAdd(q, p, length, e, false);
    // Use the timestamp of this datagram, not the time decryption finished.
    uint64_t now = repair.haveArrival ? repair.arrivalMs : PltGetMillis();
    repair.haveArrival = false;
    // Process a newly received shard before issuing any retry that just became
    // due, but never reopen an already expired window.
    if ((repair.count && now >= repair.groups[0].deadline) ||
        (repair.nextBlockDeadline && now >= repair.nextBlockDeadline)) repairTick(q, now);
    if (!(p->header & FLAG_EXTENSION) || length < MAX_RTP_HEADER_SIZE + (int)sizeof(NV_VIDEO_PACKET))
        return RTPF_RET_REJECTED;
    PNV_VIDEO_PACKET nv = (PNV_VIDEO_PACKET)((char*)p + MAX_RTP_HEADER_SIZE);
    uint32_t frame = LE32(nv->frameIndex), fec = LE32(nv->fecInfo);
    unsigned block = (nv->multiFecBlocks >> 4) & 3;
    unsigned lastBlock = nv->multiFecBlocks >> 6;
    unsigned data = fec >> 22, index = (fec >> 12) & 1023;
    unsigned parity = (data * ((fec >> 4) & 255) + 99) / 100;
    uint16_t base = (uint16_t)(p->sequenceNumber - index);
    if (!data || block > lastBlock || index >= data + parity) return RTPF_RET_REJECTED;
    bool matched = reporter.running && index < data && feedbackMatch(p->sequenceNumber, now);
    if (repairStale(q, frame, block) || isBefore16(p->sequenceNumber, q->nextContiguousSequenceNumber)) {
        if (matched) feedback.window.late++;
        return RTPF_RET_REJECTED;
    }

    if (repair.passiveUntil) {
        if (frame != q->currentFrameNumber || block != q->multiFecCurrentBlockNumber) {
            // Never put a newer group behind a passive one, even for one tick.
            discardPassiveRepair(q);
            if (repairStale(q, frame, block)) return RTPF_RET_REJECTED;
        }
        else if (lastBlock != q->multiFecLastBlockNumber ||
                 (!repair.count && base != repair.nextSeq)) {
            return RTPF_RET_REJECTED;
        }
    }

    unsigned i = 0;
    while (i < repair.count && ((int32_t)(frame - repair.groups[i].frame) > 0 ||
           (frame == repair.groups[i].frame && block > repair.groups[i].block))) i++;
    RepairGroup* g = &repair.groups[i];
    // Leave room for the missing front group even when later frames fill the cache.
    unsigned reserve = i ? 1 : 0;
    if (repair.held + reserve >= 2048 ||
        (repair.held + 1 + reserve) * (StreamConfig.packetSize + MAX_RTP_HEADER_SIZE + sizeof(*e)) > 4 * 1024 * 1024) {
        repairStats.capacityDrops++;
        return RTPF_RET_REJECTED;
    }
    if (i == repair.count || frame != g->frame || block != g->block) {
        if (repair.count + reserve >= 16) {
            repairStats.capacityDrops++;
            return RTPF_RET_REJECTED;
        }
        uint16_t start;
        unsigned gap = i < repair.count ? repairGap(q, i, &start) : 0;
        if (i < repair.count && (!gap || (uint16_t)(base - start) + data + parity > gap))
            return RTPF_RET_REJECTED;
        memmove(g + 1, g, (repair.count - i) * sizeof(*g));
        repair.count++;
        uint32_t rtt = 24;
        LiGetEstimatedRttInfo(&rtt, NULL);
        *g = (RepairGroup){ .frame = frame, .block = block, .base = base, .data = data,
                            .span = data + parity, .lastBlock = lastBlock,
                            .rtt = rtt > REPAIR_MAX_WAIT_MS ? REPAIR_MAX_WAIT_MS : rtt,
                            .deadline = now + repairBudget(rtt), .requestAt = now + 3 };
        if (gap) {
            // Splitting a known hole must not restart the timer or retry budget.
            g->deadline = g[1].deadline;
            g->gapAttempts = g->attempts = g[1].gapAttempts;
            g->gapRequested = g->requested = g[1].gapRequested;
            g->gapRequestAt = g->requestAt = g[1].gapRequestAt;
        }
        if (!i && repair.nextBlockDeadline && repair.nextBlockDeadline < g->deadline)
            g->deadline = repair.nextBlockDeadline;
        if (repair.passiveUntil) g->deadline = now;
        if (i && !g[-1].attempts) g[-1].requestAt = now;
    }
    uint64_t bit = UINT64_C(1) << (index % 64);
    if (g->base != base || g->data != data || g->span != data + parity || g->lastBlock != lastBlock ||
        (g->seen[index / 64] & bit)) return RTPF_RET_REJECTED;
    if (matched) g->matched[index / 64] |= bit;
    g->seen[index / 64] |= bit;
    if (index > g->highest) g->highest = index;
    g->count++;
    if (!g->attempts && i + 1 == repair.count) {
        // Allow FEC a short quiet interval. Request immediately at the end of the block.
        if (!reporter.running) g->requestAt = now + (index + 1 == data + parity ? 0 : 3);
        else {
            // When even all remaining parity cannot cover the holes, allow
            // 1 ms for reordering. Later packets must not push this timer out.
            if (g->highest + 1 == g->span) g->requestAt = now;
            else if (repairBeyondParity(g)) {
                if (g->requestAt > now + 1) g->requestAt = now + 1;
            }
            else g->requestAt = now + 3;
        }
    }
    e->packet = p;
    e->length = length;
    e->next = NULL;
    if (g->last) g->last->next = e;
    else g->first = e;
    g->last = e;
    repair.held++;
    repairTick(q, now);
    return RTPF_RET_QUEUED;
}
