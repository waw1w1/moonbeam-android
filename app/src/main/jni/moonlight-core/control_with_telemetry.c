// Keep the upstream submodule intact while using its private encrypted sender.
#include "moonlight-common-c/src/ControlStream.c"
#include <jni.h>

// Reserved gap between UTF-8 and gamepad channels. Keep statistics ordered
// independently of urgent control traffic. Older peers may only offer channel 0.
#define TELEMETRY_CHANNEL 0x07

static bool telemetryHasRoom(uint8_t target) {
    unsigned pending = 0;
    PltLockMutex(&enetMutex);
    if (peer && peer->state == ENET_PEER_STATE_CONNECTED) {
        uint8_t channel = peer->channelCount > target ? target : CTRL_CHANNEL_GENERIC;
        ENetList* lists[] = { &peer->outgoingSendReliableCommands, &peer->sentReliableCommands,
                              &peer->outgoingCommands };
        for (unsigned i = 0; i < 3 && pending < 2; i++) {
            for (ENetListIterator it = enet_list_begin(lists[i]); it != enet_list_end(lists[i]);
                 it = enet_list_next(it)) {
                ENetOutgoingCommand* cmd = (ENetOutgoingCommand*)it;
                if (cmd->packet && cmd->command.header.channelID == channel &&
                    (cmd->packet->flags & ENET_PACKET_FLAG_RELIABLE) && ++pending == 2) break;
            }
        }
    }
    else pending = 2;
    PltUnlockMutex(&enetMutex);
    return pending < 2;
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
    if (telemetryHasRoom(TELEMETRY_CHANNEL)) {
        sendMessageAndForget(0x5510, sizeof(bytes), bytes, TELEMETRY_CHANNEL, ENET_PACKET_FLAG_RELIABLE, false);
    }
}

static bool repairAdvertised;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_setVideoRepairEnabled(JNIEnv* env, jclass clazz, jboolean enabled) {
    // Set under MoonBridge's connection lock before native threads start.
    repairAdvertised = enabled;
}

bool videoRepairAvailable(void) {
    return repairAdvertised && encryptedControlStream && IS_SUNSHINE() && peer != NULL;
}

void sendVideoRepairNow(const uint8_t payload[12]) {
    if (videoRepairAvailable()) {
        sendMessageEnet(0x5511, 12, payload, CTRL_CHANNEL_GENERIC, ENET_PACKET_FLAG_UNSEQUENCED, false);
    }
}

void snapshotVideoRepair(uint32_t sequence, uint32_t fields[8]);

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendRepairStats(JNIEnv* env, jclass clazz, jint seq) {
    if (!videoRepairAvailable()) return;
    uint32_t fields[8];
    snapshotVideoRepair((uint32_t)seq, fields);
    // Keep diagnostic retries independent of the existing 0x5510 stream.
    const uint8_t channel = 0x08;
    if (telemetryHasRoom(channel)) {
        sendMessageAndForget(0x5512, sizeof(fields), fields, channel, ENET_PACKET_FLAG_RELIABLE, false);
    }
}
