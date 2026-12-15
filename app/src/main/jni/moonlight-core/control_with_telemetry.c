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
#define isControlDataInTransit upstreamControlDataInTransit
#define recv receiveControlTcp
#define PltDecryptMessage decryptWithLocalUpdates
#include "moonlight-common-c/src/ControlStream.c"
#undef PltDecryptMessage
#undef recv
#undef isControlDataInTransit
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

static bool repairAdvertised, feedbackAdvertised, assistAdvertised;
static uint32_t localUpdateVersion, localStatsVersion;

// These channels are in the reserved range below CTRL_CHANNEL_GAMEPAD_BASE.
#define LOCAL_STATE_CHANNEL  0x0C
#define LOCAL_FAST_CHANNEL   0x0D
#define LOCAL_RETRY_CHANNEL  0x0E
#define LOCAL_STATS_CHANNEL  0x0F

// Only the local update worker chooses the ACK route during a session.
static uint32_t lastApplied;
static uint64_t nextReliableAck;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_setVideoExtensions(JNIEnv* env, jclass clazz,
        jboolean enabled, jboolean feedback, jint version, jint statsVersion, jboolean assist) {
    // Set under MoonBridge's connection lock before native threads start.
    assistAdvertised = assist;
    repairAdvertised = enabled;
    feedbackAdvertised = feedback;
    localUpdateVersion = version >= 1 && version <= 4 ? (uint32_t)version : 0;
    localStatsVersion = statsVersion == 1 ? 1 : (statsVersion == 2 && localUpdateVersion >= 3 ? 2 : 0);
    lastApplied = 0;
    nextReliableAck = 0;
}

static bool assistAvailable(void) {
    return assistAdvertised && IS_SUNSHINE() && encryptedControlStream &&
           (EncryptionFeaturesEnabled & SS_ENC_CONTROL_V2) && peer != NULL;
}

JNIEXPORT jboolean JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_canUseStreamAssist(JNIEnv* env, jclass clazz) {
    return assistAvailable();
}

bool queueStreamAssistConfig(uint32_t flags, uint32_t tap);

int sendStreamAssistConfig(const unsigned char* fields, bool moreData) {
    return sendMessageEnet(0x5517, 3 * sizeof(uint32_t), fields, CTRL_CHANNEL_MOUSE,
                           ENET_PACKET_FLAG_RELIABLE, moreData) ? 0 : -1;
}

JNIEXPORT jboolean JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_configureStreamAssist(JNIEnv* env, jclass clazz,
        jint flags, jint tap) {
    if (!assistAvailable() || (flags & ~3)) return false;
    return queueStreamAssistConfig((uint32_t)flags, (uint32_t)tap);
}

JNIEXPORT jboolean JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendMicrophone(JNIEnv* env, jclass clazz, jbyteArray frame) {
    // One independent 20 ms IMA block fits common-c's 256-byte plaintext buffer.
    jbyte bytes[168];
    if (!assistAvailable() || (*env)->GetArrayLength(env, frame) != sizeof(bytes)) return false;
    (*env)->GetByteArrayRegion(env, frame, 0, sizeof(bytes), bytes);
    return sendMessageEnet(0x5518, sizeof(bytes), bytes, LOCAL_FAST_CHANNEL,
                           ENET_PACKET_FLAG_UNSEQUENCED, false);
}

void bridgeStreamAssist(jint tap, jint bottom, jint micStatus);

static bool localUpdatesAvailable(void) {
    return localUpdateVersion != 0 && IS_SUNSHINE() && encryptedControlStream &&
           (EncryptionFeaturesEnabled & SS_ENC_CONTROL_V2) && peer != NULL;
}

// InputStream waits for reliable traffic before injecting UTF-8 text. A
// stream of status packets must never extend that keyboard ordering barrier.
bool isControlDataInTransit(void) {
    if (!localUpdatesAvailable()) return upstreamControlDataInTransit();
    bool pending = false;
    PltLockMutex(&enetMutex);
    if (peer->state == ENET_PEER_STATE_CONNECTED && peer->reliableDataInTransit) {
        ENetList* list = &peer->sentReliableCommands;
        for (ENetListIterator it = enet_list_begin(list); it != enet_list_end(list); it = enet_list_next(it)) {
            ENetOutgoingCommand* cmd = (ENetOutgoingCommand*)it;
            uint8_t channel = cmd->command.header.channelID;
            if (cmd->packet && channel != LOCAL_STATE_CHANNEL && channel != LOCAL_FAST_CHANNEL &&
                channel != LOCAL_RETRY_CHANNEL && channel != LOCAL_STATS_CHANNEL) {
                pending = true;
                break;
            }
        }
    }
    PltUnlockMutex(&enetMutex);
    return pending;
}

static uint32_t localThrottle(void) {
    PltLockMutex(&enetMutex);
    uint32_t value = peer && peer->state == ENET_PEER_STATE_CONNECTED ? peer->packetThrottle : UINT32_MAX;
    PltUnlockMutex(&enetMutex);
    return value;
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
    if (*length == 20 && output[0] == 0x19 && output[1] == 0x55 &&
            output[2] == 16 && output[3] == 0 && assistAvailable()) {
        uint32_t fields[4];
        memcpy(fields, output + 4, sizeof(fields));
        if (BE32(fields[0]) == 1 && BE32(fields[2]) <= 10000 && BE32(fields[3]) <= 2)
            bridgeStreamAssist((jint)BE32(fields[1]), BE32(fields[2]), BE32(fields[3]));
    }
    if (*length >= 4 && output[0] == 0x14 && output[1] == 0x55 && localUpdatesAvailable()) {
        int size = output[2] | (output[3] << 8);
        // A zero-length notification requests fallback without forwarding bad data.
        int limit = localUpdateVersion >= 2 ? 832 : 1100;
        bridgeLocalUpdate(output + 4, size == *length - 4 && size <= limit ? size : 0);
    }
    return true;
}

JNIEXPORT jboolean JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_canUseLocalUpdates(JNIEnv* env, jclass clazz) {
    return localUpdatesAvailable();
}

JNIEXPORT jint JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_localUpdateVersion(JNIEnv* env, jclass clazz) {
    return localUpdatesAvailable() ? (jint)localUpdateVersion : 0;
}

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendLocalUpdateStatus(JNIEnv* env, jclass clazz,
        jint status, jint seq, jint frame, jint width, jint height) {
    if (!localUpdatesAvailable() || status < 1 || status > (localUpdateVersion >= 2 ? 4 : 3)) return;
    uint32_t fields[] = { BE32(localUpdateVersion), BE32((uint32_t)status), BE32((uint32_t)seq),
                          BE32((uint32_t)frame), BE32((uint32_t)width), BE32((uint32_t)height) };
    uint8_t channel = LOCAL_STATE_CHANNEL;
    uint32_t flags = ENET_PACKET_FLAG_RELIABLE;
    if (status == 4) {
        // Missing data mask shares a channel only with unsequenced APPLIEDs.
        if (width <= 0 || width > UINT16_MAX || height || peer->channelCount <= LOCAL_FAST_CHANNEL ||
            !controlChannelHasRoom(LOCAL_FAST_CHANNEL, 2)) return;
        channel = LOCAL_FAST_CHANNEL;
    }
    else if (status == 2) {
        // An already applied sequence arriving again is the host retrying
        // its final snapshot. Upgrade one ACK, never delay or duplicate it.
        uint64_t now = PltGetMillis();
        bool retry = lastApplied == (uint32_t)seq;
        lastApplied = (uint32_t)seq;
        channel = LOCAL_FAST_CHANNEL;
        flags = ENET_PACKET_FLAG_UNSEQUENCED;
        if (now >= nextReliableAck && peer->channelCount > LOCAL_RETRY_CHANNEL) {
            bool throttled = localThrottle() <= 24;
            // At 65–75 Hz the previous ACK can still be in flight after a
            // 14 ms RTT. Allow one overlapping V3/V4 ACK, never wait for a slot.
            bool rapid = localUpdateVersion >= 3 && throttled;
            if ((retry || throttled) && controlChannelHasRoom(LOCAL_RETRY_CHANNEL, rapid ? 2 : 1)) {
                channel = LOCAL_RETRY_CHANNEL;
                flags = ENET_PACKET_FLAG_RELIABLE;
                nextReliableAck = now + (rapid ? 12 : 32);
            }
        }
    }
    else {
        // Keep READY and RESET ordered. Reserve a second slot for RESET.
        if (!controlChannelHasRoom(channel, status == 3 ? 2 : 1)) return;
        if (status == 3) lastApplied = 0;
    }
    // Batch=true bypasses the reliable sender's optional 10 ms wait.
    if (sendMessageEnet(0x5515, sizeof(fields), fields, channel, flags, true))
        flushInputOnControlStream();
}

static bool localStatsAvailable(void) {
    return localStatsVersion != 0 && localUpdatesAvailable() && peer->channelCount > LOCAL_STATS_CHANNEL;
}

JNIEXPORT jint JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_localUpdateStatsVersion(JNIEnv* env, jclass clazz) {
    return localStatsAvailable() ? (jint)localStatsVersion : 0;
}

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendLocalUpdateStats(JNIEnv* env, jclass clazz, jintArray sample) {
    if (!localStatsAvailable() || (*env)->GetArrayLength(env, sample) != 16 ||
        !controlChannelHasRoom(LOCAL_STATS_CHANNEL, 1)) return;
    jint values[16];
    (*env)->GetIntArrayRegion(env, sample, 0, 16, values);
    if ((*env)->ExceptionCheck(env) || (uint32_t)values[0] != localStatsVersion) return;
    uint32_t fields[16];
    for (unsigned i = 0; i < 16; i++) fields[i] = BE32((uint32_t)values[i]);
    fields[9] = BE32(localThrottle());
    if (sendMessageEnet(0x5516, sizeof(fields), fields, LOCAL_STATS_CHANNEL, ENET_PACKET_FLAG_RELIABLE, true))
        flushInputOnControlStream();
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
