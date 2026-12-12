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
// Permit authentication of recent late shards for matching. Never inspect
// unauthenticated RTP contents or re-open a closed block.
static uint32_t feedbackFrameFloor(PRTP_VIDEO_QUEUE q) {
    uint32_t current = RtpvGetCurrentFrameNumber(q);
    return reporter.running && repair.enabled ? (current > 8 ? current - 8 : 0) : current;
}
#define RtpvGetCurrentFrameNumber feedbackFrameFloor
#include "moonlight-common-c/src/VideoStream.c"
#undef RtpvGetCurrentFrameNumber
#undef startVideoStream
#undef stopVideoStream

int startVideoStream(void* rendererContext, int drFlags) {
    startFeedback();
    if (videoRepairAvailable() && startRepairSender()) {
        // MediaCodec can wait repeatedly for an input buffer. Use common-c's
        // existing decoder thread and bounded decode queue for repair sessions.
        VideoCallbacks.capabilities &= ~CAPABILITY_DIRECT_SUBMIT;
    }
    int result = startUpstreamVideo(rendererContext, drFlags);
    if (result != 0) {
        discardRepairBatch();
        stopRepairSender();
        stopFeedback();
    }
    return result;
}

void stopVideoStream(void) {
    stopUpstreamVideo();
    discardRepairBatch();
    // The receive thread is joined. Discard stale work and join before control teardown.
    stopRepairSender();
    stopFeedback();
}
