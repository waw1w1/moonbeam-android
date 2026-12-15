// Keep Android 10's SurfaceControl APIs optional for the API 23 core.
// Only this translation unit uses weak NDK imports.
#define __ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__
#pragma clang diagnostic error "-Wunguarded-availability"
#include <android/hardware_buffer_jni.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>

#define HDR_JNI(name) Java_com_limelight_binding_video_HdrUpdateLayer_##name
#define ANDROID_Q __attribute__((availability(android, introduced=29)))

JNIEnv* GetThreadEnv(void);

// Source and destination are packed R10G10B10A2. Rectangles within one plane
// never intersect. Transparent foreground texels reveal the other plane.
static bool paint(JNIEnv* env, uint32_t* dst, const AHardwareBuffer_Desc* desc,
                  jintArray commands, jobjectArray sources) {
    int count = (*env)->GetArrayLength(env, sources);
    if (count > 256 || (*env)->GetArrayLength(env, commands) != count * 6 ||
        desc->stride < desc->width || desc->height > SIZE_MAX / sizeof(*dst) / desc->stride)
        return false;

    // No whole-desktop staging bitmap. Only clear gaps between commands.
    if (!count) memset(dst, 0, (size_t)desc->stride * desc->height * sizeof(*dst));
    for (int i = 0; i < count; i++) {
        jint rect[6];
        (*env)->GetIntArrayRegion(env, commands, i * 6, 6, rect);
        uint32_t x = rect[0], y = rect[1], w = rect[2], h = rect[3], color = rect[4], tile = rect[5];
        if (!w || !h || w > desc->width || h > desc->height ||
            x > desc->width - w || y > desc->height - h || tile > w)
            return false;
        if (!i && (w != desc->width || h != desc->height))
            memset(dst, 0, (size_t)desc->stride * desc->height * sizeof(*dst));
        uint32_t* row = dst + (size_t)y * desc->stride + x;
        if (!tile) {
            for (uint32_t j = 0; j < h; j++) {
                uint32_t* line = row + (size_t)j * desc->stride;
                for (uint32_t k = 0; k < w; k++) line[k] = color;
            }
            continue;
        }

        jintArray pixels = (*env)->GetObjectArrayElement(env, sources, i);
        if (!pixels) return false;
        uint32_t n = (*env)->GetArrayLength(env, pixels);
        if (!n || n > 16384 || n % tile || n / tile > h) return false;
        jint* src = (*env)->GetIntArrayElements(env, pixels, NULL);
        if (!src) return false;
        // Expand each distinct pattern row once, in cached CPU memory.
        // Never read back from the potentially write-combined display buffer.
        jint* expanded = tile < w ? malloc(w * sizeof(*expanded)) : NULL;
        if (tile < w && !expanded) {
            (*env)->ReleaseIntArrayElements(env, pixels, src, JNI_ABORT);
            return false;
        }
        uint32_t rows = n / tile;
        for (uint32_t j = 0; j < rows; j++) {
            const jint* line = src + j * tile;
            if (expanded) {
                memcpy(expanded, line, tile * sizeof(*expanded));
                for (uint32_t k = tile; k < w; k += k) {
                    uint32_t run = k < w - k ? k : w - k;
                    memcpy(expanded + k, expanded, run * sizeof(*expanded));
                }
                line = expanded;
            }
            for (uint32_t y = j; y < h; y += rows)
                memcpy(row + (size_t)y * desc->stride, line, w * sizeof(*row));
        }
        free(expanded);
        (*env)->ReleaseIntArrayElements(env, pixels, src, JNI_ABORT);
        (*env)->DeleteLocalRef(env, pixels);
    }
    return true;
}

// Some gralloc implementations accept 10-bit buffers but lose channel bits
// on unlock. Check an unpublished probe, then erase it before submission.
static ANDROID_Q bool preservesPq(AHardwareBuffer* b) {
    static const uint32_t samples[] = {0, 0xc0300801, 0xfff003ff, 0xc00ffc00, 0xe5294a52, 0xffffffff};
    void* data;
    if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &data)) return false;
    if (data) memcpy(data, samples, sizeof(samples));
    if (AHardwareBuffer_unlock(b, NULL) || !data) return false;
    if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, NULL, &data)) return false;
    bool match = data && !memcmp(data, samples, sizeof(samples));
    return AHardwareBuffer_unlock(b, NULL) == 0 && match;
}

JNIEXPORT jboolean JNICALL HDR_JNI(writePixels)(JNIEnv* env, jclass clazz, jobject buffer,
                                               jintArray commands, jobjectArray sources) {
    if (__builtin_available(android 29, *)) {
        AHardwareBuffer* b = AHardwareBuffer_fromHardwareBuffer(env, buffer);
        if (!b) return false;
        AHardwareBuffer_Desc desc;
        AHardwareBuffer_describe(b, &desc);
        void* data = NULL;
        if (desc.format != AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM || !desc.width || !desc.height ||
            (!(*env)->GetArrayLength(env, sources) && (desc.width != 16 || !preservesPq(b))) ||
            AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &data) != 0)
            return false;
        bool ok = data && paint(env, data, &desc, commands, sources);
        return AHardwareBuffer_unlock(b, NULL) == 0 && ok;
    }
    return false;
}

typedef struct {
    ASurfaceControl* root;
    ASurfaceControl* front;
} HdrPlanes;

JNIEXPORT jlong JNICALL HDR_JNI(createPlanes)(JNIEnv* env, jclass clazz, jobject surface) {
    if (__builtin_available(android 29, *)) {
        ANativeWindow* parent = ANativeWindow_fromSurface(env, surface);
        if (!parent) return 0;
        HdrPlanes* p = calloc(1, sizeof(*p));
        if (p) {
            p->root = ASurfaceControl_createFromWindow(parent, "Moonbeam PQ background");
            p->front = ASurfaceControl_createFromWindow(parent, "Moonbeam PQ foreground");
            if (!p->root || !p->front) {
                if (p->root) ASurfaceControl_release(p->root);
                if (p->front) ASurfaceControl_release(p->front);
                free(p);
                p = NULL;
            }
        }
        ANativeWindow_release(parent);
        return (jlong)(uintptr_t)p;
    }
    return 0;
}

JNIEXPORT void JNICALL HDR_JNI(releasePlanes)(JNIEnv* env, jclass clazz, jlong handle) {
    if (__builtin_available(android 29, *)) {
        HdrPlanes* p = (HdrPlanes*)(uintptr_t)handle;
        ASurfaceControl_release(p->root);
        ASurfaceControl_release(p->front);
        free(p);
    }
}

// The main thread holds the live receipt. A late compositor callback owns
// neither the Activity nor a pointer to the native surfaces, even on teardown.
static void committed(void* context, ASurfaceTransactionStats* stats) {
    JNIEnv* env = GetThreadEnv();
    jobject callback = (*env)->NewLocalRef(env, (jweak)context);
    (*env)->DeleteWeakGlobalRef(env, (jweak)context);
    if (callback) {
        jclass cls = (*env)->GetObjectClass(env, callback);
        jmethodID run = cls ? (*env)->GetMethodID(env, cls, "run", "()V") : NULL;
        if (run) (*env)->CallVoidMethod(env, callback, run);
        if (cls) (*env)->DeleteLocalRef(env, cls);
        (*env)->DeleteLocalRef(env, callback);
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

static ANDROID_Q bool setPlane(JNIEnv* env, ASurfaceTransaction* tx, ASurfaceControl* plane,
                               jobject buffer, jint* bounds, int z) {
    if (!buffer) {
        ASurfaceTransaction_setVisibility(tx, plane, ASURFACE_TRANSACTION_VISIBILITY_HIDE);
        return true;
    }
    AHardwareBuffer* b = AHardwareBuffer_fromHardwareBuffer(env, buffer);
    if (!b) return false;
    AHardwareBuffer_Desc desc;
    AHardwareBuffer_describe(b, &desc);
    ARect src = {0, 0, (int)desc.width, (int)desc.height};
    ARect dst = {bounds[0], bounds[1], bounds[2], bounds[3]};
    ASurfaceTransaction_setGeometry(tx, plane, &src, &dst, 0);
    ASurfaceTransaction_setZOrder(tx, plane, z);
    ASurfaceTransaction_setBufferDataSpace(tx, plane, ADATASPACE_BT2020_PQ);
    ASurfaceTransaction_setBufferTransparency(tx, plane, ASURFACE_TRANSACTION_TRANSPARENCY_TRANSLUCENT);
    ASurfaceTransaction_setBuffer(tx, plane, b, -1);
    ASurfaceTransaction_setVisibility(tx, plane, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
    return true;
}

JNIEXPORT jboolean JNICALL HDR_JNI(present)(JNIEnv* env, jclass clazz, jlong handle, jobject root,
        jobject front, jintArray positions, jboolean keepRoot, jobject callback) {
    if (__builtin_available(android 29, *)) {
        HdrPlanes* p = (HdrPlanes*)(uintptr_t)handle;
        jint bounds[8] = {0};
        if (positions) (*env)->GetIntArrayRegion(env, positions, 0, 8, bounds);
        if (!p || (*env)->ExceptionCheck(env)) return false;
        ASurfaceTransaction* tx = ASurfaceTransaction_create();
        if (!tx) return false;
        bool ok = (keepRoot || setPlane(env, tx, p->root, root, bounds, 0)) &&
                  setPlane(env, tx, p->front, front, bounds + 4, 1);
        if (ok && callback) {
            jweak receipt = (*env)->NewWeakGlobalRef(env, callback);
            if (!receipt) ok = false;
            else if (__builtin_available(android 31, *))
                ASurfaceTransaction_setOnCommit(tx, receipt, committed);
            else ASurfaceTransaction_setOnComplete(tx, receipt, committed);
        }
        if (ok) ASurfaceTransaction_apply(tx);
        ASurfaceTransaction_delete(tx);
        return ok;
    }
    return false;
}
