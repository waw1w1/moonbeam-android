#pragma once
#include "moonlight-common-c/src/Limelight-internal.h"

static void deliverRepairPacket(PRTP_VIDEO_QUEUE q, PRTPV_QUEUE_ENTRY entry);

// At this call site common-c has completed all FEC blocks and removed the
// first entry. Check the complete late frame before handing over any part.
#define queueRtpPacket(entry) deliverRepairPacket(queue, entry)
#include "moonlight-common-c/src/RtpVideoQueue.c"
#undef queueRtpPacket
#include "network_feedback.h"

// Save header values before common-c takes ownership. Only count original
// data actually fed to the queue, never the synthetic shards it creates.
static int feedbackAdd(PRTP_VIDEO_QUEUE q, PRTP_PACKET p, int length, PRTPV_QUEUE_ENTRY e, bool matched) {
    if (!reporter.running || !(p->header & FLAG_EXTENSION) ||
        length < MAX_RTP_HEADER_SIZE + (int)sizeof(NV_VIDEO_PACKET))
        return RtpvAddPacket(q, p, length, e);

    PNV_VIDEO_PACKET nv = (PNV_VIDEO_PACKET)((char*)p + MAX_RTP_HEADER_SIZE);
    uint32_t frame = LE32(nv->frameIndex), fec = LE32(nv->fecInfo);
    unsigned block = q->multiFecCapable ? (nv->multiFecBlocks >> 4) & 3 : 0;
    unsigned index = (fec >> 12) & 1023;
    uint32_t previous = q->currentFrameNumber;
    unsigned previousBlock = q->multiFecCurrentBlockNumber;
    feedback.rejected = false;
    int status = RtpvAddPacket(q, p, length, e);
    if (feedback.current.data && (frame != previous || block != previousBlock) &&
        (status == RTPF_RET_QUEUED || previous != q->currentFrameNumber)) {
        feedbackFinish(false, previous);
        previous++;
    }
    if (status != RTPF_RET_QUEUED) {
        if (previous != q->currentFrameNumber && !feedback.current.data)
            feedbackFinish(false, q->currentFrameNumber - 1);
        return status;
    }
    // No FEC layout is known for wholly skipped frames. Count one failed
    // block per skipped frame without guessing its original data count.
    if ((int32_t)(frame - previous) > 0) {
        feedback.window.failed += frame - previous;
        feedback.failedFrame = frame - 1;
    }
    feedback.current.data = fec >> 22;
    if (index < feedback.current.data) {
        feedback.current.seen[index / 64] |= UINT64_C(1) << (index % 64);
        feedback.current.used += matched;
    }
    if (q->currentFrameNumber != frame || q->multiFecCurrentBlockNumber != block)
        feedbackFinish(!feedback.rejected, frame);
    return status;
}

#include "video_repair.h"

static bool validLateFrame(PRTP_VIDEO_QUEUE q, PRTPV_QUEUE_ENTRY first) {
    unsigned block = 0;
    bool start = true;
    for (PRTPV_QUEUE_ENTRY e = first; e; e = e == first ? q->completedFecBlockList.head : e->next) {
        if (e->isParity || !(e->packet->header & FLAG_EXTENSION) ||
            e->length <= MAX_RTP_HEADER_SIZE + (int)sizeof(NV_VIDEO_PACKET)) return false;
        PNV_VIDEO_PACKET nv = (PNV_VIDEO_PACKET)((char*)e->packet + MAX_RTP_HEADER_SIZE);
        if (!(nv->flags & FLAG_EOF) && e->length != StreamConfig.packetSize + MAX_RTP_HEADER_SIZE)
            return false;
        if (e == first) {
            // Sunshine's short frame header is 8 bytes. The extended header
            // depends on the negotiated host version (see VideoDepacketizer).
            uint8_t kind = *(uint8_t*)(nv + 1);
            if (kind != 1 && kind != 0x81) return false;
            int header = kind == 1 ? 8 : APP_VERSION_AT_LEAST(7, 1, 450) ? 44 :
                         APP_VERSION_AT_LEAST(7, 1, 446) ? 41 : 24;
            if (e->length <= MAX_RTP_HEADER_SIZE + (int)sizeof(*nv) + header) return false;
        }
        if (nv->frameIndex != q->currentFrameNumber || block > q->multiFecLastBlockNumber ||
            ((nv->multiFecBlocks >> 4) & 3) != block ||
            (nv->multiFecBlocks >> 6) != q->multiFecLastBlockNumber ||
            (nv->flags & ~(FLAG_SOF | FLAG_EOF | FLAG_CONTAINS_PIC_DATA)) ||
            !!(nv->flags & FLAG_SOF) != start) return false;
        start = (nv->flags & FLAG_EOF) != 0;
        if (start) block++;
    }
    return start && block == q->multiFecLastBlockNumber + 1U;
}

static void deliverRepairPacket(PRTP_VIDEO_QUEUE q, PRTPV_QUEUE_ENTRY entry) {
    if (repair.passiveUntil && !repair.passiveChecked) {
        repair.passiveChecked = true;
        if (!validLateFrame(q, entry)) {
            repair.passiveRejected = true;
            feedback.rejected = true;
            free(entry->packet);
            purgeListEntries(&q->completedFecBlockList);
            // RtpvAddPacket advances the frame after submitCompletedFrame returns.
            notifyFrameLost(q->currentFrameNumber, false);
            return;
        }
    }
    queueRtpPacket(entry);
}
