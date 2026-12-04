#pragma once
#include "moonlight-common-c/src/Limelight-internal.h"

static void deliverRepairPacket(PRTP_VIDEO_QUEUE q, PRTPV_QUEUE_ENTRY entry);

// At this call site common-c has completed all FEC blocks and removed the
// first entry. Check the complete late frame before handing over any part.
#define queueRtpPacket(entry) deliverRepairPacket(queue, entry)
#include "moonlight-common-c/src/RtpVideoQueue.c"
#undef queueRtpPacket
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
            free(entry->packet);
            purgeListEntries(&q->completedFecBlockList);
            // RtpvAddPacket advances the frame after submitCompletedFrame returns.
            notifyFrameLost(q->currentFrameNumber, false);
            return;
        }
    }
    queueRtpPacket(entry);
}
