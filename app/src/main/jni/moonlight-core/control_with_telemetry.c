// Keep the upstream submodule intact while using its private encrypted sender.
#include "moonlight-common-c/src/ControlStream.c"
#include <jni.h>

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_sendTelemetry(JNIEnv* env, jclass clazz, jbyteArray payload) {
    jbyte bytes[56];
    if (!encryptedControlStream || !IS_SUNSHINE() || (*env)->GetArrayLength(env, payload) != sizeof(bytes)) {
        return;
    }
    (*env)->GetByteArrayRegion(env, payload, 0, sizeof(bytes), bytes);
    // Best effort only. No reliable flag, ACK wait or connection failure callback.
    sendMessageAndForget(0x5510, sizeof(bytes), bytes, CTRL_CHANNEL_GENERIC, 0, false);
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

void sendVideoRepair(const uint8_t payload[12]) {
    if (videoRepairAvailable()) {
        sendMessageEnet(0x5511, 12, payload, CTRL_CHANNEL_GENERIC, ENET_PACKET_FLAG_UNSEQUENCED, false);
    }
}
