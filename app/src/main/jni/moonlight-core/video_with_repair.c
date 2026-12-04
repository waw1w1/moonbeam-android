// Compile the upstream queue here so expiry uses its normal FEC reporting and cleanup.
#include "moonlight-common-c/src/RtpVideoQueue.c"
#include "video_repair.h"

static int startRepairSocket(SOCKET s, int timeout) {
    repairStart(videoRepairAvailable());
    return setNonFatalRecvTimeoutMs(s, timeout);
}

static int receiveWithRepair(PRTP_VIDEO_QUEUE q, SOCKET s, char* data, int size, bool useSelect) {
    if (repair.enabled && (repair.count || repair.nextBlockDeadline)) {
        int wait = repairTick(q, PltGetMillis());
        if (repair.count || repair.nextBlockDeadline) {
            struct pollfd fd = { .fd = s, .events = POLLIN };
            int ready = pollSockets(&fd, 1, wait);
            if (ready <= 0) {
                repairTick(q, PltGetMillis());
                return ready;
            }
        }
    }
    return recvUdpSocket(s, data, size, useSelect);
}

static void cleanupWithRepair(PRTP_VIDEO_QUEUE q) {
    repairClear();
    RtpvCleanupQueue(q);
}

// Only hook the video receiver. The upstream submodule and audio socket are unchanged.
#define setNonFatalRecvTimeoutMs startRepairSocket
#define recvUdpSocket(...) receiveWithRepair(&rtpQueue, __VA_ARGS__)
#define RtpvAddPacket repairAdd
#define RtpvCleanupQueue cleanupWithRepair
#include "moonlight-common-c/src/VideoStream.c"
