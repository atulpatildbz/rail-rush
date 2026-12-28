#include <jni.h>
#include <stddef.h>
#include <stdint.h>
#include "subway_android.h"

static _Thread_local int tl_blood_thread_entered = 0;

static inline void ensure_blood_thread(void) {
    if (!tl_blood_thread_entered) {
        (void)blood_thread_enter();
        tl_blood_thread_entered = 1;
    }
}

JNIEXPORT jlong JNICALL
Java_com_railrush_app_NativeBridge_nativeCreate(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jlong)subway_create();
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeDestroy(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jint)subway_destroy((uint64_t)handle);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeSetViewport(
    JNIEnv *env, jclass cls, jlong handle, jfloat w, jfloat h
) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jint)subway_set_viewport((uint64_t)handle, (float)w, (float)h);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeStep(
    JNIEnv *env, jclass cls, jlong handle, jfloat dt
) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jint)subway_step((uint64_t)handle, (float)dt);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeInput(
    JNIEnv *env, jclass cls, jlong handle, jint action
) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jint)subway_input((uint64_t)handle, (uint32_t)action);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeUiAction(
    JNIEnv *env, jclass cls, jlong handle, jint op, jint arg
) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jint)subway_ui_action((uint64_t)handle, (uint32_t)op, (uint32_t)arg);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeCopyTris(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf, jint max_tris
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL || max_tris <= 0) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_RenderTri)) {
        return 0;
    }
    size_t cap_tris = (size_t)cap / sizeof(subway_core_RenderTri);
    size_t count = (size_t)max_tris < cap_tris ? (size_t)max_tris : cap_tris;
    return (jint)subway_copy_tris((uint64_t)handle, (subway_core_RenderTri *)ptr, count);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeCopyAudio(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf, jint max_cues
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL || max_cues <= 0) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_AudioCue)) {
        return 0;
    }
    size_t cap_cues = (size_t)cap / sizeof(subway_core_AudioCue);
    size_t count = (size_t)max_cues < cap_cues ? (size_t)max_cues : cap_cues;
    return (jint)subway_copy_audio((uint64_t)handle, (subway_core_AudioCue *)ptr, count);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeHud(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_HudState)) {
        return 0;
    }
    return (jint)subway_hud((uint64_t)handle, (subway_core_HudState *)ptr);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeSceneHeader(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_SceneHeader)) {
        return 0;
    }
    return (jint)subway_scene_header((uint64_t)handle, (subway_core_SceneHeader *)ptr);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeCopyScene(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf, jint max_items
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL || max_items <= 0) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_SceneItem)) {
        return 0;
    }
    size_t cap_items = (size_t)cap / sizeof(subway_core_SceneItem);
    size_t count = (size_t)max_items < cap_items ? (size_t)max_items : cap_items;
    return (jint)subway_copy_scene((uint64_t)handle, (subway_core_SceneItem *)ptr, count);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeSaveState(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL) {
        return 0;
    }
    void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_SaveProfile)) {
        return 0;
    }
    return (jint)subway_save_state((uint64_t)handle, (subway_core_SaveProfile *)ptr);
}

JNIEXPORT jint JNICALL
Java_com_railrush_app_NativeBridge_nativeLoadState(
    JNIEnv *env, jclass cls, jlong handle, jobject direct_buf
) {
    (void)cls;
    ensure_blood_thread();
    if (direct_buf == NULL) {
        return 0;
    }
    const void *ptr = (*env)->GetDirectBufferAddress(env, direct_buf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, direct_buf);
    if (ptr == NULL || cap < (jlong)sizeof(subway_core_SaveProfile)) {
        return 0;
    }
    return (jint)subway_load_state((uint64_t)handle, (const subway_core_SaveProfile *)ptr);
}

JNIEXPORT jlong JNICALL
Java_com_railrush_app_NativeBridge_nativeSimHash(JNIEnv *env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    ensure_blood_thread();
    return (jlong)subway_sim_hash((uint64_t)handle);
}
