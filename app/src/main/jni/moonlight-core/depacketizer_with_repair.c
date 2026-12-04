#include "moonlight-common-c/src/Limelight-internal.h"

// VideoRecv owns this hint. Suppress only the exact interval already queued,
// never an expanded loss range, a decoder refresh, or a later session.
static bool hinted;
static uint32_t hintedFrame;

static void reportUnlessHinted(uint32_t first, uint32_t last) {
    if (hinted && first == hintedFrame && last == hintedFrame) return;
    connectionDetectedFrameLoss(first, last);
}

// Leave all upstream parsing, continuity checks and drop transitions intact.
#define connectionDetectedFrameLoss reportUnlessHinted
#include "moonlight-common-c/src/VideoDepacketizer.c"
#undef connectionDetectedFrameLoss

bool hintVideoFrameLoss(uint32_t frame) {
    // No partial decode unit can have escaped the FEC queue. In any other
    // recovery state fall back to notifyFrameLost() at the original deadline.
    if (hinted || decodingFrame || strictIdrFrameWait || !idrFrameProcessed ||
        waitingForIdrFrame || waitingForRefInvalFrame || dropStatePending ||
        nextFrameNumber != frame || startFrameNumber != frame ||
        !isReferenceFrameInvalidationEnabled() ||
        (!(VideoCallbacks.capabilities & CAPABILITY_DIRECT_SUBMIT) && LiGetPendingVideoFrames() > 0))
        return false;

    connectionDetectedFrameLoss(frame, frame);
    hintedFrame = frame;
    hinted = true;
    return true;
}

void clearVideoFrameHint(void) {
    hinted = false;
}
