#pragma once
#include <time.h>

// Owned by VideoRecv. Kernel timestamps use CLOCK_REALTIME, whereas common-c
// uses a relative monotonic clock. Convert only the packet age, never the epoch.
static struct {
    uint64_t lastReadUs, lastKernelUs, lastExitUs, outsideUs;
    int64_t clockOffsetUs;
    uint32_t dropped;
    unsigned bufferCost;
    bool timestamps, overflow;
} videoRx;

static int startRepairSocket(SOCKET s, int timeout) {
    repairStart(repairSender.running);
    if (repair.enabled) {
        int on = 1;
        memset(&videoRx, 0, sizeof(videoRx));
        videoRx.timestamps = setsockopt(s, SOL_SOCKET, SO_TIMESTAMPNS, &on, sizeof(on)) == 0;
        videoRx.overflow = setsockopt(s, SOL_SOCKET, SO_RXQ_OVFL, &on, sizeof(on)) == 0;
        Limelog("Video UDP: kernel timestamps=%d overflow counter=%d\n", videoRx.timestamps, videoRx.overflow);
    }
    return setNonFatalRecvTimeoutMs(s, timeout);
}

static uint64_t videoTimeUs(struct timespec t) {
    return (uint64_t)t.tv_sec * 1000000 + t.tv_nsec / 1000;
}

static void recordVideoArrival(struct msghdr* msg) {
    struct timespec realtime = {0};
    bool haveClock = clock_gettime(CLOCK_REALTIME, &realtime) == 0;
    uint64_t readUs = PltGetMicroseconds();
    uint64_t kernelUs = 0;
    uint32_t dropped = videoRx.dropped;
    for (struct cmsghdr* c = CMSG_FIRSTHDR(msg); c; c = CMSG_NXTHDR(msg, c)) {
        if (c->cmsg_level != SOL_SOCKET) continue;
        if (c->cmsg_type == SCM_TIMESTAMPNS && c->cmsg_len == CMSG_LEN(sizeof(struct timespec))) {
            struct timespec stamp;
            memcpy(&stamp, CMSG_DATA(c), sizeof(stamp));
            if (stamp.tv_sec > 0 && stamp.tv_nsec >= 0 && stamp.tv_nsec < 1000000000)
                kernelUs = videoTimeUs(stamp);
        }
        if (c->cmsg_type == SO_RXQ_OVFL && c->cmsg_len == CMSG_LEN(sizeof(dropped)))
            memcpy(&dropped, CMSG_DATA(c), sizeof(dropped));
    }

    uint64_t wallUs = haveClock ? videoTimeUs(realtime) : 0;
    int64_t offset = (int64_t)wallUs - (int64_t)readUs;
    // Reject clock steps, truncated ancillary data, implausible ages and missing
    // timestamps. In these cases use the real read time, never an invented grace period.
    bool valid = kernelUs && wallUs >= kernelUs && wallUs - kernelUs <= 500000 &&
                 wallUs - kernelUs <= readUs && !(msg->msg_flags & MSG_CTRUNC) &&
                 (!videoRx.clockOffsetUs || llabs(offset - videoRx.clockOffsetUs) <= 2000);
    uint64_t ageUs = valid ? wallUs - kernelUs : 0;
    repair.arrivalMs = (readUs - ageUs) / 1000;
    repair.haveArrival = true;
    repairRecordReceive(readUs / 1000);

    uint64_t gap = readUs - videoRx.lastReadUs;
    if (videoRx.lastReadUs && (gap >= 30000 || dropped != videoRx.dropped)) {
        int kernelGap = valid && videoRx.lastKernelUs && kernelUs >= videoRx.lastKernelUs ?
            (int)((kernelUs - videoRx.lastKernelUs) / 1000) : -1;
        Limelog("Video UDP: read_gap=%d kernel_gap=%d queue_age=%d outside_recv=%d ms socket_drops=%d\n",
                (int)(gap / 1000), kernelGap, valid ? (int)(ageUs / 1000) : -1,
                (int)(videoRx.outsideUs / 1000),
                videoRx.overflow ? (int)(dropped - videoRx.dropped) : -1);
    }
    videoRx.outsideUs = 0;
    videoRx.lastReadUs = readUs;
    videoRx.lastKernelUs = valid ? kernelUs : 0;
    videoRx.clockOffsetUs = haveClock ? offset : 0;
    videoRx.dropped = dropped;
}

#include "repair_batch.h"

static int receiveRepairDatagram(PRTP_VIDEO_QUEUE q, SOCKET s, char* data, int size) {
    // Charge the maximum datagram or allocated receive buffer, whichever
    // is larger. Invalid, stale and duplicate wire packets also consume budget.
    unsigned allocated = StreamConfig.packetSize + MAX_RTP_HEADER_SIZE + sizeof(RTPV_QUEUE_ENTRY);
    videoRx.bufferCost = allocated > (unsigned)size ? allocated : (unsigned)size;
    if (repairBatch.count && (repairBatch.reads >= REPAIR_BATCH_PACKETS ||
            repairBatch.bytes + videoRx.bufferCost > REPAIR_BATCH_BYTES || batchProbeExpired())) {
        flushRepairBatch(q);
        return 0;
    }
    bool polled = false;
    for (;;) {
        union {
            struct cmsghdr align;
            char buf[CMSG_SPACE(sizeof(struct timespec)) + CMSG_SPACE(sizeof(uint32_t))];
        } control;
        struct iovec iov = { .iov_base = data, .iov_len = size };
        struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1,
                              .msg_control = control.buf, .msg_controllen = sizeof(control.buf) };
        // Probe before expiry, including after poll timeout or a delayed wakeup.
        // The empty-queue observation cannot justify advancing beyond this instant.
        uint64_t before = PltGetMillis();
        int n = (int)recvmsg(s, &msg, MSG_DONTWAIT);
        if (n > 0) {
            recordVideoArrival(&msg);
            if (repairBatch.count) {
                repairBatch.reads++;
                repairBatch.bytes += videoRx.bufferCost;
                if (!videoRx.lastKernelUs || videoRx.lastKernelUs > repairBatch.cutoffWallUs ||
                    repair.arrivalMs >= repair.passiveUntil || batchProbeExpired())
                    flushRepairBatch(q);
            }
            if (msg.msg_flags & MSG_TRUNC) return 0;
            // Advance time even for datagrams later rejected by decryption or
            // an RTP header check. Never use their contents before validation.
            if ((repair.count && repair.arrivalMs >= repair.groups[0].deadline) ||
                (repair.nextBlockDeadline && repair.arrivalMs >= repair.nextBlockDeadline))
                repairTick(q, repair.arrivalMs);
            return n;
        }
        int error = errno;
        if (repairBatch.count) {
            // No poll and no timer on the look-ahead path.
            flushRepairBatch(q);
            if (n < 0 && error != EAGAIN && error != EWOULDBLOCK && error != EINTR && error != ECONNREFUSED) {
                errno = error;
                return -1;
            }
            return 0;
        }
        if (!n || errno == EINTR || errno == ECONNREFUSED) return 0;
        if (errno != EAGAIN && errno != EWOULDBLOCK) return -1;

        int wait = UDP_RECV_POLL_TIMEOUT_MS;
        if (repair.count || repair.nextBlockDeadline) {
            bool wasPassive = repair.passiveUntil != 0;
            wait = repairTick(q, before);
            // Return to the receive loop at the active deadline. Subsequent
            // idle polls wake on the first datagram or the cleanup timer.
            if (!wasPassive && repair.passiveUntil) return 0;
            if (!repair.count && !repair.nextBlockDeadline) return 0;
        }
        if (polled) return 0;
        uint64_t now = PltGetMillis();
        if (now >= before + wait) return 0;
        struct pollfd fd = { .fd = s, .events = POLLIN };
        int ready = pollSockets(&fd, 1, (int)(before + wait - now));
        if (ready < 0) return errno == EINTR ? 0 : -1;
        polled = true;
    }
}

void countStreamBytes(int size);

static int receiveWithRepair(PRTP_VIDEO_QUEUE q, SOCKET s, char* data, int size, bool useSelect) {
    int result;
    if (repair.enabled) {
        if (videoRx.lastExitUs) videoRx.outsideUs += PltGetMicroseconds() - videoRx.lastExitUs;
        result = receiveRepairDatagram(q, s, data, size);
        videoRx.lastExitUs = PltGetMicroseconds();
    }
    else result = recvUdpSocket(s, data, size, useSelect);
    countStreamBytes(result);
    if (reporter.running && result >= 0) {
        // UDP payload bytes, including encryption overhead, FEC and repeats.
        if (result > 0) feedback.window.bytes += result;
        feedbackPoll(PltGetMillis());
    }
    return result;
}
