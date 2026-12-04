// Compile the upstream queue here so expiry uses its normal FEC reporting and cleanup.
#include "moonlight-common-c/src/RtpVideoQueue.c"
#include "video_repair.h"
#include "repair_sender.h"

static int startRepairSocket(SOCKET s, int timeout) {
    repairStart(repairSender.running);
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
    int received = recvUdpSocket(s, data, size, useSelect);
    if (received > 0 && repair.enabled) repairRecordReceive(PltGetMillis());
    return received;
}

static void cleanupWithRepair(PRTP_VIDEO_QUEUE q) {
    repairClear();
    RtpvCleanupQueue(q);
}

// Only hook the video receiver. The upstream submodule and audio socket are unchanged.
#define startVideoStream startUpstreamVideo
#define stopVideoStream stopUpstreamVideo
#define setNonFatalRecvTimeoutMs startRepairSocket
#define recvUdpSocket(...) receiveWithRepair(&rtpQueue, __VA_ARGS__)
#define RtpvAddPacket repairAdd
#define RtpvCleanupQueue cleanupWithRepair
#include "moonlight-common-c/src/VideoStream.c"
#undef startVideoStream
#undef stopVideoStream

int startVideoStream(void* rendererContext, int drFlags) {
    if (videoRepairAvailable() && startRepairSender()) {
        // MediaCodec can wait repeatedly for an input buffer. Use common-c's
        // existing decoder thread and bounded decode queue for repair sessions.
        VideoCallbacks.capabilities &= ~CAPABILITY_DIRECT_SUBMIT;
    }
    int result = startUpstreamVideo(rendererContext, drFlags);
    if (result != 0) stopRepairSender();
    return result;
}

void stopVideoStream(void) {
    stopUpstreamVideo();
    // The receive thread is joined. Discard stale work and join before control teardown.
    stopRepairSender();
}
