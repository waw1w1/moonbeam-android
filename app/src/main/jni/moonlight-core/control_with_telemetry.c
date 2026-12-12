// Keep the upstream submodule intact while using its private encrypted sender.
#include "moonlight-common-c/src/ControlStream.c"
#include <jni.h>

// Reserved gap between UTF-8 and gamepad channels. Keep statistics ordered
// independently of urgent control traffic. Older peers may only offer channel 0.
#define TELEMETRY_CHANNEL 0x07

static bool controlChannelHasRoom(uint8_t target, unsigned limit) {
    unsigned pending = 0;
    PltLockMutex(&enetMutex);
    if (peer && peer->state == ENET_PEER_STATE_CONNECTED) {
        uint8_t channel = peer->channelCount > target ? target : CTRL_CHANNEL_GENERIC;
        ENetList* lists[] = { &peer->outgoingSendReliableCommands, &peer->sentReliableCommands,
                              &peer->outgoingCommands };
        for (unsigned i = 0; i < 3 && pending < limit; i++) {
            for (ENetListIterator it = enet_list_begin(lists[i]); it != enet_list_end(lists[i]);
                 it = enet_list_next(it)) {
                ENetOutgoingCommand* cmd = (ENetOutgoingCommand*)it;
                if (cmd->packet && cmd->command.header.channelID == channel &&
                    (cmd->packet->flags & ENET_PACKET_FLAG_RELIABLE) && ++pending == limit) break;
            }
        }
    }
    else pending = limit;
    PltUnlockMutex(&enetMutex);
    return pending < limit;
}

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendTelemetry(JNIEnv* env, jclass clazz, jbyteArray payload) {
    jbyte bytes[56];
    if (!encryptedControlStream || !IS_SUNSHINE() || (*env)->GetArrayLength(env, payload) != sizeof(bytes)) {
        return;
    }
    (*env)->GetByteArrayRegion(env, payload, 0, sizeof(bytes), bytes);
    // Only the independent reporter sends here. Never replay stale windows on
    // congestion. Sequence numbers advance even if a sample cannot be queued.
    if (controlChannelHasRoom(TELEMETRY_CHANNEL, 2)) {
        sendMessageAndForget(0x5510, sizeof(bytes), bytes, TELEMETRY_CHANNEL, ENET_PACKET_FLAG_RELIABLE, false);
    }
}

static bool repairAdvertised, feedbackAdvertised;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_setVideoExtensions(JNIEnv* env, jclass clazz, jboolean enabled, jboolean feedback) {
    // Set under MoonBridge's connection lock before native threads start.
    repairAdvertised = enabled;
    feedbackAdvertised = feedback;
}

bool networkFeedbackAvailable(void) {
    return feedbackAdvertised && encryptedControlStream && IS_SUNSHINE() && peer != NULL;
}

void sendNetworkFeedback(const uint32_t fields[16]) {
    const uint8_t channel = 0x0B;
    if (networkFeedbackAvailable() && controlChannelHasRoom(channel, 2) &&
        sendMessageEnet(0x5513, 64, fields, channel, ENET_PACKET_FLAG_RELIABLE, true)) {
        flushInputOnControlStream();
    }
}

bool videoRepairAvailable(void) {
    return repairAdvertised && encryptedControlStream && IS_SUNSHINE() && peer != NULL;
}

// Separate reliable sequences let a fast retry overtake a lost first request.
// ENet may retransmit already committed commands. Never remove them selectively:
// that would leave a permanent hole in the reliable sequence.
#define REPAIR_FIRST_CHANNEL 0x09
#define REPAIR_RETRY_CHANNEL 0x0A

bool sendVideoRepairNow(const uint8_t payload[12], bool retry, uint64_t deadline) {
    if (!videoRepairAvailable()) return false;
    uint8_t channel = retry ? REPAIR_RETRY_CHANNEL : REPAIR_FIRST_CHANNEL;
    // With throttle zero, even reliable messages share one MTU of flight
    // allowance. Leave space for inputs and telemetry (24 x 40 bytes total).
    if (!controlChannelHasRoom(channel, retry ? 8 : 16) || PltGetMillis() >= deadline) return false;
    // Queue with the standard encrypted sender, then flush without its optional
    // 10 ms reliable backpressure loop. The worker never waits for an ACK.
    if (!sendMessageEnet(0x5511, 12, payload, channel, ENET_PACKET_FLAG_RELIABLE, true)) return false;
    flushInputOnControlStream();
    return true;
}

void logRepairSenderDrops(void);
void snapshotVideoRepair(uint32_t sequence, uint32_t fields[8]);

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendRepairStats(JNIEnv* env, jclass clazz, jint seq) {
    if (!videoRepairAvailable()) return;
    uint32_t fields[8];
    snapshotVideoRepair((uint32_t)seq, fields);
    logRepairSenderDrops();
    // Keep diagnostic retries independent of the existing 0x5510 stream.
    const uint8_t channel = 0x08;
    if (controlChannelHasRoom(channel, 2)) {
        sendMessageAndForget(0x5512, sizeof(fields), fields, channel, ENET_PACKET_FLAG_RELIABLE, false);
    }
}
