#pragma once

// VideoRecv only. Hold a prefix of the next frame while looking for late
// shards of the passive frame. Never wait for another datagram to arrive.
#define REPAIR_BATCH_PACKETS 16
#define REPAIR_BATCH_BYTES (24 * 1024)
// Reserve the final 50 us of the 500 us budget for releasing the prefix.
#define REPAIR_BATCH_PROBE_US 450

static struct {
    unsigned count, reads, bytes;
    uint16_t base;
    uint32_t fec, timestamp;
    uint64_t startUs, cutoffWallUs;
    struct {
        PRTPV_QUEUE_ENTRY entry;
        uint64_t arrivalMs;
    } slots[REPAIR_BATCH_PACKETS];
} repairBatch;

static void discardRepairBatch(void) {
    for (unsigned i = 0; i < repairBatch.count; i++)
        free(repairBatch.slots[i].entry->packet);
    repairBatch.count = 0;
}

static void flushRepairBatch(PRTP_VIDEO_QUEUE q) {
    // A newly read packet may still be awaiting authentication. Keep its
    // arrival time separate from the original times of the saved packets.
    bool haveArrival = repair.haveArrival;
    uint64_t arrival = repair.arrivalMs;
    for (unsigned i = 0; i < repairBatch.count; i++) {
        PRTPV_QUEUE_ENTRY e = repairBatch.slots[i].entry;
        repair.haveArrival = true;
        repair.arrivalMs = repairBatch.slots[i].arrivalMs;
        if (repairAdd(q, e->packet, e->length, e) != RTPF_RET_QUEUED) free(e->packet);
    }
    repairBatch.count = 0;
    repair.haveArrival = haveArrival;
    repair.arrivalMs = arrival;
}

static bool batchProbeExpired(void) {
    return PltGetMicroseconds() - repairBatch.startUs >= REPAIR_BATCH_PROBE_US;
}

// Called only at the ordinary RtpvAddPacket site: after AES-GCM verification
// (when negotiated), size checks and RTP byte-order conversion.
static int addWithRepairBatch(PRTP_VIDEO_QUEUE q, PRTP_PACKET p, int length, PRTPV_QUEUE_ENTRY e) {
    if (reporter.running) {
        if (feedback.haveHighest && isBefore16(p->sequenceNumber, feedback.highest))
            feedback.window.reordered++;
        else {
            feedback.highest = p->sequenceNumber;
            feedback.haveHighest = true;
        }
    }
    if (!repair.passiveUntil || !repair.haveArrival || !videoRx.lastKernelUs ||
        !(p->header & FLAG_EXTENSION) || length < MAX_RTP_HEADER_SIZE + (int)sizeof(NV_VIDEO_PACKET)) {
        if (repairBatch.count) flushRepairBatch(q);
        return repairAdd(q, p, length, e);
    }

    PNV_VIDEO_PACKET nv = (PNV_VIDEO_PACKET)((char*)p + MAX_RTP_HEADER_SIZE);
    uint32_t frame = LE32(nv->frameIndex);
    if (repairBatch.count && batchProbeExpired()) flushRepairBatch(q);
    if (repair.passiveUntil && frame == q->currentFrameNumber + 1 && !nv->multiFecBlocks) {
        uint32_t fec = LE32(nv->fecInfo);
        unsigned data = fec >> 22, index = (fec >> 12) & 1023;
        uint16_t base = (uint16_t)(p->sequenceNumber - index);
        uint32_t layout = fec & ~0x3ff000u;
        // A single-packet frame or any parity shard goes directly to the
        // original FEC queue. Do not speculate about a second group.
        if (data > 1 && index < data && videoRx.bufferCost <= REPAIR_BATCH_BYTES / 2 &&
            !isBefore16(p->sequenceNumber, q->nextContiguousSequenceNumber) &&
            (!repairBatch.count || (base == repairBatch.base && layout == repairBatch.fec &&
                                    p->timestamp == repairBatch.timestamp))) {
            if (!repairBatch.count) {
                repairBatch.base = base;
                repairBatch.fec = layout;
                repairBatch.timestamp = p->timestamp;
                repairBatch.reads = 1;
                repairBatch.bytes = videoRx.bufferCost;
                repairBatch.startUs = videoRx.lastReadUs;
                repairBatch.cutoffWallUs = videoRx.lastReadUs + videoRx.clockOffsetUs;
            }
            for (unsigned i = 0; i < repairBatch.count; i++) {
                if (repairBatch.slots[i].entry->packet->sequenceNumber == p->sequenceNumber)
                    return RTPF_RET_REJECTED;
            }
            e->packet = p;
            e->length = length;
            repairBatch.slots[repairBatch.count].entry = e;
            repairBatch.slots[repairBatch.count++].arrivalMs = repair.arrivalMs;
            repair.haveArrival = false;
            if (repairBatch.count == data || repairBatch.reads >= REPAIR_BATCH_PACKETS ||
                repairBatch.bytes + videoRx.bufferCost > REPAIR_BATCH_BYTES || batchProbeExpired())
                flushRepairBatch(q);
            return RTPF_RET_QUEUED;
        }
    }
    if (repairBatch.count && (int32_t)(frame - q->currentFrameNumber) > 0)
        flushRepairBatch(q);
    int status = repairAdd(q, p, length, e);
    if (repairBatch.count && (!repair.passiveUntil || repairBatch.reads >= REPAIR_BATCH_PACKETS ||
                             batchProbeExpired())) flushRepairBatch(q);
    return status;
}
