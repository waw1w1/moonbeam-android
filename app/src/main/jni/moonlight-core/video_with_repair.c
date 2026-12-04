// Compile the upstream queue here so expiry uses its normal FEC reporting and cleanup.
#include "repair_queue.h"
#include "repair_sender.h"

#include "repair_receive.h"

static void cleanupWithRepair(PRTP_VIDEO_QUEUE q) {
    discardRepairBatch();
    repairClear();
    RtpvCleanupQueue(q);
}

// Only hook the video receiver. The upstream submodule and audio socket are unchanged.
#define startVideoStream startUpstreamVideo
#define stopVideoStream stopUpstreamVideo
#define setNonFatalRecvTimeoutMs startRepairSocket
#define recvUdpSocket(...) receiveWithRepair(&rtpQueue, __VA_ARGS__)
#define RtpvAddPacket addWithRepairBatch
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
    if (result != 0) {
        discardRepairBatch();
        stopRepairSender();
    }
    return result;
}

void stopVideoStream(void) {
    stopUpstreamVideo();
    discardRepairBatch();
    // The receive thread is joined. Discard stale work and join before control teardown.
    stopRepairSender();
}
