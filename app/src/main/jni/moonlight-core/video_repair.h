#pragma once

bool videoRepairAvailable(void);
void sendVideoRepair(const uint8_t payload[12]);

// Single owner: VideoRecv. Keep the original packet allocation and queue entry.
// At most 16 groups and 2048 deferred datagrams (also capped at 4 MiB).
typedef struct {
    uint32_t frame;
    uint16_t base, data, count;
    uint8_t block, attempts;
    uint64_t seen[16], deadline, requestAt;
    PRTPV_QUEUE_ENTRY first, last;
} RepairGroup;

static struct {
    bool enabled;
    unsigned count, held;
    uint64_t nextBlockDeadline;
    RepairGroup groups[16];
} repair;

static void repairSend(uint16_t base, uint64_t mask) {
    uint8_t payload[12] = {1, 0, (uint8_t)(base >> 8), (uint8_t)base};
    for (int i = 0; i < 8; i++) payload[11 - i] = (uint8_t)(mask >> (8 * i));
    sendVideoRepair(payload);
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

static void repairClear(void) {
    while (repair.count) repairRemove();
    repair.nextBlockDeadline = 0;
    repair.enabled = false;
}

static void repairStart(bool enabled) {
    repairClear();
    repair.enabled = enabled;
    if (enabled) repairSend(0, 0);
}

static bool repairStale(PRTP_VIDEO_QUEUE q, uint32_t frame, unsigned block) {
    return (int32_t)(frame - q->currentFrameNumber) < 0 ||
           (frame == q->currentFrameNumber && block < q->multiFecCurrentBlockNumber);
}

// Feed the front group immediately, including parity. Future groups can request
// their own repairs in parallel, but cannot displace an incomplete front group.
static int repairTick(PRTP_VIDEO_QUEUE q, uint64_t now) {
    while (repair.count) {
        RepairGroup* g = repair.groups;
        while (g->first && !repairStale(q, g->frame, g->block)) {
            PRTPV_QUEUE_ENTRY e = g->first;
            g->first = e->next;
            if (!g->first) g->last = NULL;
            repair.held--;
            // A retransmission is deliberately out of order. Use the queue's
            // existing reordering mode to suppress speculative RFI until expiry.
            q->receivedOosData = true;
            q->lastOosFramePresentationTimestamp = (uint64_t)e->packet->timestamp * 1000 / PTS_DIVISOR;
            if (RtpvAddPacket(q, e->packet, e->length, e) != RTPF_RET_QUEUED) free(e->packet);
        }
        if (q->pendingFecBlockList.count && !repairStale(q, g->frame, g->block)) {
            if (now < g->deadline) break;
            reportFinalFrameFecStatus(q);
            RtpvCleanupQueue(q);
            notifyFrameLost(q->currentFrameNumber, false);
            q->currentFrameNumber++;
            q->multiFecCurrentBlockNumber = 0;
            q->reportedLostFrame = false;
        }
        repairRemove();
    }

    // A completed non-final block can be stranded if the next block never starts.
    if (!repair.count && q->completedFecBlockList.count) {
        if (!repair.nextBlockDeadline) repair.nextBlockDeadline = now + 40;
        if (now < repair.nextBlockDeadline) return (int)(repair.nextBlockDeadline - now);
        RtpvCleanupQueue(q);
        notifyFrameLost(q->currentFrameNumber, false);
        q->currentFrameNumber++;
        q->multiFecCurrentBlockNumber = 0;
        q->reportedLostFrame = false;
    }
    repair.nextBlockDeadline = 0;
    uint64_t wake = now + 40;
    for (unsigned i = 0; i < repair.count; i++) {
        RepairGroup* g = &repair.groups[i];
        if (i == 0 && g->deadline < wake) wake = g->deadline;
        if (g->count >= g->data || g->attempts >= 2 || now >= g->deadline) continue;
        if (now >= g->requestAt) {
            for (unsigned j = 0; j < g->data; j += 64) {
                unsigned bits = g->data - j;
                uint64_t valid = bits >= 64 ? UINT64_MAX : (UINT64_C(1) << bits) - 1;
                uint64_t missing = valid & ~g->seen[j / 64];
                if (missing) repairSend((uint16_t)(g->base + j), missing);
            }
            g->attempts++;
            g->requestAt = now + 8;
        }
        if (g->attempts < 2 && g->requestAt < wake) wake = g->requestAt;
    }
    return (int)(wake - now);
}

static int repairAdd(PRTP_VIDEO_QUEUE q, PRTP_PACKET p, int length, PRTPV_QUEUE_ENTRY e) {
    if (!repair.enabled) return RtpvAddPacket(q, p, length, e);
    uint64_t now = PltGetMillis();
    repairTick(q, now);
    if (!(p->header & FLAG_EXTENSION) || length < MAX_RTP_HEADER_SIZE + (int)sizeof(NV_VIDEO_PACKET))
        return RTPF_RET_REJECTED;
    PNV_VIDEO_PACKET nv = (PNV_VIDEO_PACKET)((char*)p + MAX_RTP_HEADER_SIZE);
    uint32_t frame = LE32(nv->frameIndex), fec = LE32(nv->fecInfo);
    unsigned block = (nv->multiFecBlocks >> 4) & 3;
    unsigned data = fec >> 22, index = (fec >> 12) & 1023;
    uint16_t base = (uint16_t)(p->sequenceNumber - index);
    if (!data || index >= data + (data * ((fec >> 4) & 255) + 99) / 100 ||
        repairStale(q, frame, block) || isBefore16(p->sequenceNumber, q->nextContiguousSequenceNumber))
        return RTPF_RET_REJECTED;

    unsigned i = 0;
    while (i < repair.count && ((int32_t)(frame - repair.groups[i].frame) > 0 ||
           (frame == repair.groups[i].frame && block > repair.groups[i].block))) i++;
    RepairGroup* g = &repair.groups[i];
    if (i && (repair.held >= 2048 ||
              (repair.held + 1) * (StreamConfig.packetSize + MAX_RTP_HEADER_SIZE + sizeof(*e)) > 4 * 1024 * 1024))
        return RTPF_RET_REJECTED;
    if (i == repair.count || frame != g->frame || block != g->block) {
        if (repair.count == 16 || (!i && repair.count)) return RTPF_RET_REJECTED;
        memmove(g + 1, g, (repair.count - i) * sizeof(*g));
        repair.count++;
        uint32_t rtt = 24;
        LiGetEstimatedRttInfo(&rtt, NULL);
        *g = (RepairGroup){ .frame = frame, .block = block, .base = base, .data = data,
                            .deadline = now + (rtt >= 28 ? 40 : rtt + 12), .requestAt = now + 3 };
        if (i && !g[-1].attempts) g[-1].requestAt = now;
    }
    uint64_t bit = UINT64_C(1) << (index % 64);
    if (g->base != base || g->data != data || (g->seen[index / 64] & bit)) return RTPF_RET_REJECTED;
    g->seen[index / 64] |= bit;
    g->count++;
    if (!g->attempts && i + 1 == repair.count) {
        // Allow FEC a short quiet interval. Request immediately at the end of the block.
        unsigned parity = (data * ((fec >> 4) & 255) + 99) / 100;
        g->requestAt = now + (index + 1 == data + parity ? 0 : 3);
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
