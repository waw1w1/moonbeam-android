// Keep the upstream submodule intact while using its private encrypted sender.
#include "moonlight-common-c/src/Limelight-internal.h"

#include <stdatomic.h>

// Wire payload, independent of the optional feedback protocol. Only the
// stream's video, audio and legacy TCP control receivers write this counter.
static _Atomic uint32_t streamBytes;

void countStreamBytes(int size) {
    if (size > 0) atomic_fetch_add_explicit(&streamBytes, (uint32_t)size, memory_order_relaxed);
}

static ssize_t receiveControlTcp(SOCKET s, void* data, size_t size, int flags) {
    ssize_t received = recv(s, data, size, flags);
    countStreamBytes((int)received);
    return received;
}

static bool decryptWithLocalUpdates(PPLT_CRYPTO_CONTEXT ctx, int algorithm, int flags,
        unsigned char* key, int keyLength, unsigned char* iv, int ivLength,
        unsigned char* tag, int tagLength, unsigned char* input, int inputLength,
        unsigned char* output, int* length);
#define recv receiveControlTcp
#define PltDecryptMessage decryptWithLocalUpdates
#include "moonlight-common-c/src/ControlStream.c"
#undef PltDecryptMessage
#undef recv
#include <jni.h>

// ENet counts complete UDP datagrams before unpacking any commands. This
// includes retransmits, ACKs and encrypted patches exactly once. Only the
// per-stream reporter samples it, discarding its first delta on each start.
JNIEXPORT jlong JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_takeStreamBytes(JNIEnv* env, jclass clazz) {
    static uint32_t previousControl;
    PltLockMutex(&enetMutex);
    uint32_t control = client ? client->totalReceivedData : 0;
    PltUnlockMutex(&enetMutex);
    uint32_t delta = control - previousControl;
    previousControl = control;
    return (jlong)delta + atomic_exchange_explicit(&streamBytes, 0, memory_order_relaxed);
}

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

static bool repairAdvertised, feedbackAdvertised, localUpdatesAdvertised;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_setVideoExtensions(JNIEnv* env, jclass clazz,
        jboolean enabled, jboolean feedback, jboolean localUpdates) {
    // Set under MoonBridge's connection lock before native threads start.
    repairAdvertised = enabled;
    feedbackAdvertised = feedback;
    localUpdatesAdvertised = localUpdates;
}

static bool localUpdatesAvailable(void) {
    return localUpdatesAdvertised && IS_SUNSHINE() && encryptedControlStream &&
           (EncryptionFeaturesEnabled & SS_ENC_CONTROL_V2) && peer != NULL;
}

void bridgeLocalUpdate(const unsigned char* payload, int length);

// Inspect the authenticated V2 header before common-c removes its length field.
// Leave all normal processing and ownership with the upstream control stream.
static bool decryptWithLocalUpdates(PPLT_CRYPTO_CONTEXT ctx, int algorithm, int flags,
        unsigned char* key, int keyLength, unsigned char* iv, int ivLength,
        unsigned char* tag, int tagLength, unsigned char* input, int inputLength,
        unsigned char* output, int* length) {
    if (!PltDecryptMessage(ctx, algorithm, flags, key, keyLength, iv, ivLength,
                           tag, tagLength, input, inputLength, output, length)) return false;
    if (*length >= 4 && output[0] == 0x14 && output[1] == 0x55 && localUpdatesAvailable()) {
        int size = output[2] | (output[3] << 8);
        // A zero-length notification requests fallback without forwarding bad data.
        bridgeLocalUpdate(output + 4, size == *length - 4 && size <= 1100 ? size : 0);
    }
    return true;
}

JNIEXPORT jboolean JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_canUseLocalUpdates(JNIEnv* env, jclass clazz) {
    return localUpdatesAvailable();
}

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendLocalUpdateStatus(JNIEnv* env, jclass clazz,
        jint status, jint seq, jint frame, jint width, jint height) {
    if (!localUpdatesAvailable() || status < 1 || status > 3) return;
    const uint8_t channel = 0x0C;
    uint32_t fields[] = { BE32(1), BE32((uint32_t)status), BE32((uint32_t)seq),
                          BE32((uint32_t)frame), BE32((uint32_t)width), BE32((uint32_t)height) };
    if (controlChannelHasRoom(channel, 3) &&
        sendMessageEnet(0x5515, sizeof(fields), fields, channel,
                        status == 3 ? ENET_PACKET_FLAG_RELIABLE : ENET_PACKET_FLAG_UNSEQUENCED, true)) {
        flushInputOnControlStream();
    }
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
