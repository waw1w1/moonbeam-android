# Android.mk for moonlight-core and binding
MY_LOCAL_PATH := $(call my-dir)

include $(call all-subdir-makefiles)

LOCAL_PATH := $(MY_LOCAL_PATH)

include $(CLEAR_VARS)
LOCAL_MODULE := stream_crypto
LOCAL_SRC_FILES := $(addprefix mbedtls/library/, \
    aes.c aesce.c aesni.c block_cipher.c cipher.c cipher_wrap.c constant_time.c \
    ctr_drbg.c entropy.c entropy_poll.c gcm.c md.c platform.c platform_util.c \
    psa_crypto.c psa_crypto_aead.c psa_crypto_cipher.c psa_crypto_client.c \
    psa_crypto_driver_wrappers_no_static.c psa_crypto_hash.c psa_crypto_mac.c \
    psa_crypto_random.c psa_crypto_rsa.c psa_crypto_slot_management.c psa_util.c sha256.c threading.c)
LOCAL_C_INCLUDES := $(LOCAL_PATH) $(LOCAL_PATH)/mbedtls/include
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_C_INCLUDES)
LOCAL_CFLAGS := -DMBEDTLS_CONFIG_FILE=\"stream_crypto_config.h\"
LOCAL_EXPORT_CFLAGS := $(LOCAL_CFLAGS) -DUSE_PSA_CRYPTO
ifeq ($(NDK_DEBUG),0)
LOCAL_CFLAGS += -flto -Os
endif
include $(BUILD_STATIC_LIBRARY)

# Keep the recovery loops at the NDK's normal optimization level. Optimizing
# them for minimum size slows down reconstruction on some CPUs.
include $(CLEAR_VARS)
LOCAL_MODULE := stream_fec
LOCAL_SRC_FILES := moonlight-common-c/nanors/deps/obl/oblas_common.c \
                   moonlight-common-c/nanors/deps/obl/oblas_lite.c \
                   moonlight-common-c/nanors/rs.c
LOCAL_C_INCLUDES := $(LOCAL_PATH)/moonlight-common-c/nanors/deps/obl \
                    $(LOCAL_PATH)/moonlight-common-c/nanors
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_C_INCLUDES)
LOCAL_BRANCH_PROTECTION := standard
include $(BUILD_STATIC_LIBRARY)

include $(CLEAR_VARS)
LOCAL_MODULE    := moonlight-core

LOCAL_SRC_FILES := audio_with_traffic.c \
                   moonlight-common-c/src/ByteBuffer.c \
                   moonlight-common-c/src/Connection.c \
                   moonlight-common-c/src/ConnectionTester.c \
                   control_with_telemetry.c \
                   moonlight-common-c/src/FakeCallbacks.c \
                   input_with_assist.c \
                   moonlight-common-c/src/LinkedBlockingQueue.c \
                   moonlight-common-c/src/Misc.c \
                   moonlight-common-c/src/Platform.c \
                   moonlight-common-c/src/PlatformCrypto.c \
                   moonlight-common-c/src/PlatformSockets.c \
                   moonlight-common-c/src/RtpAudioQueue.c \
                   moonlight-common-c/src/RtspConnection.c \
                   moonlight-common-c/src/RtspParser.c \
                   moonlight-common-c/src/SdpGenerator.c \
                   moonlight-common-c/src/SimpleStun.c \
                   depacketizer_with_repair.c \
                   video_with_repair.c \
                   moonlight-common-c/enet/callbacks.c \
                   moonlight-common-c/enet/compress.c \
                   moonlight-common-c/enet/host.c \
                   moonlight-common-c/enet/list.c \
                   moonlight-common-c/enet/packet.c \
                   moonlight-common-c/enet/peer.c \
                   moonlight-common-c/enet/protocol.c \
                   moonlight-common-c/enet/unix.c \
                   moonlight-common-c/enet/win32.c \
                   simplejni.c \
                   callbacks.c \
                   hdr_update.c \
                   minisdl.c \


LOCAL_C_INCLUDES := $(LOCAL_PATH)/moonlight-common-c/enet/include \
                    $(LOCAL_PATH)/moonlight-common-c/src \

LOCAL_CFLAGS := -DHAS_SOCKLEN_T=1 -DLC_ANDROID -DHAVE_CLOCK_GETTIME=1

ifeq ($(NDK_DEBUG),1)
LOCAL_CFLAGS += -DLC_DEBUG
endif

LOCAL_LDLIBS := -llog -landroid

LOCAL_STATIC_LIBRARIES := libopus cpufeatures stream_fec
ifeq ($(STREAM_CRYPTO),psa)
LOCAL_STATIC_LIBRARIES += stream_crypto
else
LOCAL_STATIC_LIBRARIES += libcrypto
endif
LOCAL_LDFLAGS += -Wl,--exclude-libs,ALL
# Compact relocation tables without changing the supported ABIs.
# Android packed relocations are supported from API 23 (our minSdk).
ifeq ($(NDK_DEBUG),0)
# JNIEXPORT keeps the Java entry points visible. Everything else is internal
# to this shared object and can be discarded when unreferenced.
LOCAL_CFLAGS += -fvisibility=hidden -flto -Oz
LOCAL_LDFLAGS += -flto -Wl,-O2,--lto-O2,--pack-dyn-relocs=android,--icf=safe
endif

LOCAL_BRANCH_PROTECTION := standard

include $(BUILD_SHARED_LIBRARY)

$(call import-module,android/cpufeatures)
