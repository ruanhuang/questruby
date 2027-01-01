/* QuestRuby Phase 1 spike, step 3 slice A: JNI smoke module.
 *
 * Proves the pinned CRuby build can be linked into a JNI shared library
 * for both target ABIs. Runtime execution (emulator/device) is a later
 * slice; this file only needs to compile, link, and export the JNI entry.
 *
 * CRuby entry points are declared directly instead of including ruby.h,
 * whose generated config headers live in the per-ABI build tree. The
 * declarations match the public CRuby C API (VALUE is a pointer-sized
 * integer). Apache-2.0, like the rest of QuestRuby; CRuby itself is
 * BSD-2-Clause (see NOTICE and docs/LICENSE-POLICY.md).
 */
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "questruby_compat_shim.h"

typedef uintptr_t questruby_value;

extern void ruby_sysinit(int *argc, char ***argv);
extern void ruby_init_stack(volatile questruby_value *addr);
extern void ruby_init(void);
extern void *ruby_options(int argc, char **argv);
extern int ruby_executable_node(void *node, int *status);
extern questruby_value rb_eval_string_protect(const char *str, int *state);
extern questruby_value rb_errinfo(void);
extern questruby_value rb_inspect(questruby_value value);
extern char *rb_string_value_cstr(volatile questruby_value *value);
extern long rb_num2long(questruby_value value);
extern questruby_value rb_define_module(const char *name);
extern void rb_define_singleton_method(questruby_value object,
                                       const char *name,
                                       questruby_value (*func)(),
                                       int argc);
extern questruby_value rb_ary_new_capa(long capa);
extern questruby_value rb_ary_push(questruby_value array,
                                   questruby_value value);
extern questruby_value rb_int2inum(long value);
extern questruby_value rb_str_new_cstr(const char *str);

/* BitmapFactory bridge (docs/BITMAPFACTORY-BRIDGE.md): the shim calls
 * QuestRuby.decode_bitmap_rgba(path) for non-PNG bitmaps; this C
 * function, registered as that singleton method at interpreter start,
 * calls BitmapBridge.decodeFileToRgba through JNI reflection and
 * converts [width, height, r, g, b, a, ...] to the shim's
 * [width, height, rows] shape. Any failure returns nil so the shim
 * raises RGSSError; no Java exception crosses into Ruby. Runs only on
 * the Ruby thread, which is the thread that called evalLong, so the
 * JNIEnv stored there is valid here. */
static JNIEnv *questruby_env = 0;
static jclass questruby_bitmap_bridge = 0;
static jmethodID questruby_decode_method = 0;
static questruby_value questruby_nil_value = 0;

static questruby_value questruby_decode_bitmap_rgba(
        questruby_value self, questruby_value path_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_bitmap_bridge == 0 ||
        questruby_decode_method == 0) {
        return questruby_nil_value;
    }
    volatile questruby_value path_copy = path_value;
    const char *path = rb_string_value_cstr(&path_copy);
    if (path == 0) {
        return questruby_nil_value;
    }
    jstring jpath = (*env)->NewStringUTF(env, path);
    if (jpath == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return questruby_nil_value;
    }
    jobject result = (*env)->CallStaticObjectMethod(
        env, questruby_bitmap_bridge, questruby_decode_method, jpath);
    (*env)->DeleteLocalRef(env, jpath);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return questruby_nil_value;
    }
    if (result == 0) {
        return questruby_nil_value;
    }
    jintArray array = (jintArray) result;
    jsize length = (*env)->GetArrayLength(env, array);
    jint *values = 0;
    if (length >= 2) {
        values = (jint *) malloc(sizeof(jint) * (size_t) length);
    }
    if (values == 0) {
        (*env)->DeleteLocalRef(env, result);
        return questruby_nil_value;
    }
    (*env)->GetIntArrayRegion(env, array, 0, length, values);
    (*env)->DeleteLocalRef(env, result);
    long width = values[0];
    long height = values[1];
    if (width <= 0 || height <= 0 ||
        length != 2 + width * height * 4) {
        free(values);
        return questruby_nil_value;
    }
    questruby_value rows = rb_ary_new_capa(height);
    for (long y = 0; y < height; y++) {
        questruby_value row = rb_ary_new_capa(width);
        for (long x = 0; x < width; x++) {
            const jint *px = &values[2 + (y * width + x) * 4];
            questruby_value pixel = rb_ary_new_capa(4);
            rb_ary_push(pixel, rb_int2inum(px[0]));
            rb_ary_push(pixel, rb_int2inum(px[1]));
            rb_ary_push(pixel, rb_int2inum(px[2]));
            rb_ary_push(pixel, rb_int2inum(px[3]));
            rb_ary_push(row, pixel);
        }
        rb_ary_push(rows, row);
    }
    free(values);
    questruby_value out = rb_ary_new_capa(3);
    rb_ary_push(out, rb_int2inum(width));
    rb_ary_push(out, rb_int2inum(height));
    rb_ary_push(out, rows);
    return out;
}

/* Looks up BitmapBridge and registers decode_bitmap_rgba. Failure
 * leaves the bridge absent (shim raises unsupported-format), never
 * blocks interpreter start. */
static void questruby_install_bitmap_bridge(JNIEnv *env) {
    int nil_state = 0;
    questruby_nil_value = rb_eval_string_protect("nil", &nil_state);
    jclass local = (*env)->FindClass(
        env, "io/github/ruanhuang/questruby/BitmapBridge");
    if (local == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_bitmap_bridge = (jclass) (*env)->NewGlobalRef(env, local);
    (*env)->DeleteLocalRef(env, local);
    if (questruby_bitmap_bridge == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_decode_method = (*env)->GetStaticMethodID(
        env, questruby_bitmap_bridge, "decodeFileToRgba",
        "(Ljava/lang/String;)[I");
    if (questruby_decode_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_value module = rb_define_module("QuestRuby");
    rb_define_singleton_method(
        module, "decode_bitmap_rgba",
        (questruby_value (*)()) questruby_decode_bitmap_rgba, 1);
}


/* HostBridge wiring (docs/INPUT-BRIDGE.md, docs/GRAPHICS-FRAME-PUMP.md):
 * QuestRuby.host_input_mask / host_await_frame(rate), registered at
 * interpreter start, call HostBridge.latestInputMask/awaitFrame through
 * JNI reflection. The shim uses them only when no Ruby-side
 * input_source/frame_pump hook is installed, so host smoke (no JNI)
 * keeps idle/no-pump behaviour. Any failure degrades to idle mask /
 * immediate return; no Java exception crosses into Ruby. */
static jclass questruby_host_bridge = 0;
static jmethodID questruby_input_mask_method = 0;
static jmethodID questruby_await_frame_method = 0;
static jmethodID questruby_publish_scene_method = 0;
static jmethodID questruby_publish_bitmap_method = 0;
static jmethodID questruby_publish_audio_method = 0;
static jmethodID questruby_audio_pos_method = 0;

static questruby_value questruby_host_input_mask(questruby_value self) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_input_mask_method == 0) {
        return rb_int2inum(0);
    }
    jint mask = (*env)->CallStaticIntMethod(
        env, questruby_host_bridge, questruby_input_mask_method);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return rb_int2inum(0);
    }
    return rb_int2inum((long) mask);
}

static questruby_value questruby_host_await_frame(
        questruby_value self, questruby_value rate_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_await_frame_method == 0) {
        return rb_int2inum(0);
    }
    jint rate = (jint) rb_num2long(rate_value);
    jlong stamp = (*env)->CallStaticLongMethod(
        env, questruby_host_bridge, questruby_await_frame_method, rate);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return rb_int2inum(0);
    }
    return rb_int2inum((long) stamp);
}

/* Scene publish (docs/SCENE-SNAPSHOT.md slice C): the shim's
 * QuestRuby.publish_scene passes flattened snapshot rows as a
 * comma-joined string and receives the comma-joined bitmap ids the
 * host still needs; host_publish_bitmap then delivers one bitmap's
 * RGBA channels the same way. Text encoding is provisional: it needs
 * no CRuby array exports beyond what is already linked. Any failure
 * degrades to no publish; no Java exception crosses into Ruby. */
static questruby_value questruby_host_publish_scene(
        questruby_value self, questruby_value rows_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_publish_scene_method == 0) {
        return questruby_nil_value;
    }
    volatile questruby_value rows_copy = rows_value;
    const char *rows = rb_string_value_cstr(&rows_copy);
    if (rows == 0) {
        return questruby_nil_value;
    }
    jstring jrows = (*env)->NewStringUTF(env, rows);
    if (jrows == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return questruby_nil_value;
    }
    jobject result = (*env)->CallStaticObjectMethod(
        env, questruby_host_bridge, questruby_publish_scene_method,
        jrows);
    (*env)->DeleteLocalRef(env, jrows);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return questruby_nil_value;
    }
    if (result == 0) {
        return questruby_nil_value;
    }
    const char *need = (*env)->GetStringUTFChars(env, (jstring) result, 0);
    questruby_value out = questruby_nil_value;
    if (need != 0) {
        out = rb_str_new_cstr(need);
        (*env)->ReleaseStringUTFChars(env, (jstring) result, need);
    } else if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    (*env)->DeleteLocalRef(env, result);
    return out;
}

static questruby_value questruby_host_publish_bitmap(
        questruby_value self, questruby_value id_value,
        questruby_value version_value, questruby_value width_value,
        questruby_value height_value, questruby_value rgba_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_publish_bitmap_method == 0) {
        return questruby_nil_value;
    }
    volatile questruby_value rgba_copy = rgba_value;
    const char *rgba = rb_string_value_cstr(&rgba_copy);
    if (rgba == 0) {
        return questruby_nil_value;
    }
    jstring jrgba = (*env)->NewStringUTF(env, rgba);
    if (jrgba == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return questruby_nil_value;
    }
    jboolean ok = (*env)->CallStaticBooleanMethod(
        env, questruby_host_bridge, questruby_publish_bitmap_method,
        (jlong) rb_num2long(id_value),
        (jlong) rb_num2long(version_value),
        (jint) rb_num2long(width_value),
        (jint) rb_num2long(height_value), jrgba);
    (*env)->DeleteLocalRef(env, jrgba);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return questruby_nil_value;
    }
    return ok ? rb_int2inum(1) : questruby_nil_value;
}

/* Audio publish (docs/AUDIO-BRIDGE.md): the shim passes queued
 * Audio commands as one provisional text payload and receives
 * whether the host accepted them; rejection keeps them queued in
 * Ruby. Any failure degrades to no publish. */
static questruby_value questruby_host_publish_audio(
        questruby_value self, questruby_value payload_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_publish_audio_method == 0) {
        return questruby_nil_value;
    }
    volatile questruby_value payload_copy = payload_value;
    const char *payload = rb_string_value_cstr(&payload_copy);
    if (payload == 0) {
        return questruby_nil_value;
    }
    jstring jpayload = (*env)->NewStringUTF(env, payload);
    if (jpayload == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return questruby_nil_value;
    }
    jboolean ok = (*env)->CallStaticBooleanMethod(
        env, questruby_host_bridge, questruby_publish_audio_method,
        jpayload);
    (*env)->DeleteLocalRef(env, jpayload);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return questruby_nil_value;
    }
    return ok ? rb_int2inum(1) : questruby_nil_value;
}

/* Live audio position (docs/AUDIO-BRIDGE.md): returns the host
 * player's position for "bgm"/"bgs", or -1 when no player is
 * registered so the shim falls back to its stored start position. */
static questruby_value questruby_host_audio_pos(
        questruby_value self, questruby_value kind_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_host_bridge == 0 ||
        questruby_audio_pos_method == 0) {
        return rb_int2inum(-1);
    }
    volatile questruby_value kind_copy = kind_value;
    const char *kind = rb_string_value_cstr(&kind_copy);
    if (kind == 0) {
        return rb_int2inum(-1);
    }
    jstring jkind = (*env)->NewStringUTF(env, kind);
    if (jkind == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return rb_int2inum(-1);
    }
    jlong pos = (*env)->CallStaticLongMethod(
        env, questruby_host_bridge, questruby_audio_pos_method, jkind);
    (*env)->DeleteLocalRef(env, jkind);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return rb_int2inum(-1);
    }
    return rb_int2inum((long) pos);
}

/* Looks up HostBridge and registers both hooks independently, so a
 * missing method never blocks interpreter start or the other hook. */
static void questruby_install_host_bridge(JNIEnv *env) {
    if (questruby_nil_value == 0) {
        int nil_state = 0;
        questruby_nil_value = rb_eval_string_protect("nil", &nil_state);
    }
    jclass local = (*env)->FindClass(
        env, "io/github/ruanhuang/questruby/HostBridge");
    if (local == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_host_bridge = (jclass) (*env)->NewGlobalRef(env, local);
    (*env)->DeleteLocalRef(env, local);
    if (questruby_host_bridge == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_value module = rb_define_module("QuestRuby");
    questruby_input_mask_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "latestInputMask", "()I");
    if (questruby_input_mask_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_input_mask",
            (questruby_value (*)()) questruby_host_input_mask, 0);
    }
    questruby_await_frame_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "awaitFrame", "(I)J");
    if (questruby_await_frame_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_await_frame",
            (questruby_value (*)()) questruby_host_await_frame, 1);
    }
    questruby_publish_scene_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "publishScene",
        "(Ljava/lang/String;)Ljava/lang/String;");
    if (questruby_publish_scene_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_publish_scene",
            (questruby_value (*)()) questruby_host_publish_scene, 1);
    }
    questruby_publish_bitmap_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "publishBitmap",
        "(JJIILjava/lang/String;)Z");
    if (questruby_publish_bitmap_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_publish_bitmap",
            (questruby_value (*)()) questruby_host_publish_bitmap, 5);
    }
    questruby_publish_audio_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "publishAudio",
        "(Ljava/lang/String;)Z");
    if (questruby_publish_audio_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_publish_audio",
            (questruby_value (*)()) questruby_host_publish_audio, 1);
    }
    questruby_audio_pos_method = (*env)->GetStaticMethodID(
        env, questruby_host_bridge, "audioPositionMs",
        "(Ljava/lang/String;)J");
    if (questruby_audio_pos_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "host_audio_pos",
            (questruby_value (*)()) questruby_host_audio_pos, 1);
    }
}


/* Text bridge (docs/DRAW-TEXT.md): QuestRuby.render_text /
 * QuestRuby.measure_text call TextBridge.render/measure through JNI
 * reflection. Render returns RGBA channels comma-joined for exactly
 * the requested rect; any failure returns nil / -1 so the shim keeps
 * its no-op / estimate behaviour. No Java exception crosses into
 * Ruby. Runs only on the Ruby thread, like the other bridges. */
static jclass questruby_text_bridge = 0;
static jmethodID questruby_render_text_method = 0;
static jmethodID questruby_measure_text_method = 0;

static questruby_value questruby_render_text(
        questruby_value self, questruby_value text_value,
        questruby_value size_value, questruby_value bold_value,
        questruby_value italic_value, questruby_value argb_value,
        questruby_value width_value, questruby_value height_value,
        questruby_value align_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_text_bridge == 0 ||
        questruby_render_text_method == 0) {
        return questruby_nil_value;
    }
    volatile questruby_value text_copy = text_value;
    const char *text = rb_string_value_cstr(&text_copy);
    if (text == 0) {
        return questruby_nil_value;
    }
    jstring jtext = (*env)->NewStringUTF(env, text);
    if (jtext == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return questruby_nil_value;
    }
    jobject result = (*env)->CallStaticObjectMethod(
        env, questruby_text_bridge, questruby_render_text_method,
        jtext, (jint) rb_num2long(size_value),
        (jint) rb_num2long(bold_value),
        (jint) rb_num2long(italic_value),
        (jint) rb_num2long(argb_value),
        (jint) rb_num2long(width_value),
        (jint) rb_num2long(height_value),
        (jint) rb_num2long(align_value));
    (*env)->DeleteLocalRef(env, jtext);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return questruby_nil_value;
    }
    if (result == 0) {
        return questruby_nil_value;
    }
    const char *csv = (*env)->GetStringUTFChars(env, (jstring) result, 0);
    questruby_value out = questruby_nil_value;
    if (csv != 0) {
        out = rb_str_new_cstr(csv);
        (*env)->ReleaseStringUTFChars(env, (jstring) result, csv);
    } else if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
    }
    (*env)->DeleteLocalRef(env, result);
    return out;
}

static questruby_value questruby_measure_text(
        questruby_value self, questruby_value text_value,
        questruby_value size_value, questruby_value bold_value,
        questruby_value italic_value) {
    (void) self;
    JNIEnv *env = questruby_env;
    if (env == 0 || questruby_text_bridge == 0 ||
        questruby_measure_text_method == 0) {
        return rb_int2inum(-1);
    }
    volatile questruby_value text_copy = text_value;
    const char *text = rb_string_value_cstr(&text_copy);
    if (text == 0) {
        return rb_int2inum(-1);
    }
    jstring jtext = (*env)->NewStringUTF(env, text);
    if (jtext == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return rb_int2inum(-1);
    }
    jint width = (*env)->CallStaticIntMethod(
        env, questruby_text_bridge, questruby_measure_text_method,
        jtext, (jint) rb_num2long(size_value),
        (jint) rb_num2long(bold_value),
        (jint) rb_num2long(italic_value));
    (*env)->DeleteLocalRef(env, jtext);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return rb_int2inum(-1);
    }
    return rb_int2inum((long) width);
}

/* Looks up TextBridge and registers both hooks independently, so a
 * missing method never blocks interpreter start or the other hook. */
static void questruby_install_text_bridge(JNIEnv *env) {
    if (questruby_nil_value == 0) {
        int nil_state = 0;
        questruby_nil_value = rb_eval_string_protect("nil", &nil_state);
    }
    jclass local = (*env)->FindClass(
        env, "io/github/ruanhuang/questruby/TextBridge");
    if (local == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_text_bridge = (jclass) (*env)->NewGlobalRef(env, local);
    (*env)->DeleteLocalRef(env, local);
    if (questruby_text_bridge == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
        return;
    }
    questruby_value module = rb_define_module("QuestRuby");
    questruby_render_text_method = (*env)->GetStaticMethodID(
        env, questruby_text_bridge, "render",
        "(Ljava/lang/String;IIIIIII)Ljava/lang/String;");
    if (questruby_render_text_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "render_text",
            (questruby_value (*)()) questruby_render_text, 8);
    }
    questruby_measure_text_method = (*env)->GetStaticMethodID(
        env, questruby_text_bridge, "measure",
        "(Ljava/lang/String;III)I");
    if (questruby_measure_text_method == 0) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
        }
    } else {
        rb_define_singleton_method(
            module, "measure_text",
            (questruby_value (*)()) questruby_measure_text, 4);
    }
}

static int questruby_ruby_started = 0;
/* Last start/eval failure, for NativeSmoke.lastError() diagnostics.
 * Written on the Ruby thread (or before start); read after a failed
 * evalLong returns Long.MIN_VALUE. */
static char questruby_last_error[1024] = "";

static void questruby_record_error(const char *stage, int state) {
    questruby_value inspected = rb_inspect(rb_errinfo());
    const char *text = rb_string_value_cstr(&inspected);
    snprintf(questruby_last_error, sizeof questruby_last_error,
             "%s state=%d errinfo=%s", stage, state,
             text != 0 ? text : "(null)");
}
static pthread_t questruby_ruby_thread;
/* Packaged runtime layout (docs/ARCHITECTURE.md): the host extracts the
 * AAR assets to <runtimeRoot>/lib/ruby/3.4.0/ (stdlib .rb files) and
 * passes <runtimeRoot> via NativeSmoke.configure before the first eval.
 * Extensions are to be static-linked into libruby (next slice verifies),
 * so no extension .so loadpath/dlopen from the data dir is needed; the
 * arch dir is still added for any .rb arch files CRuby installs there. */
static char questruby_runtime_root[1024];

/* Proven init sequence (host smoke, CI run 52687510352):
 * sysinit -> ruby_init_stack -> ruby_init -> ruby_options.
 * ruby_init alone loses Marshal.load/GC.start/RUBY_DESCRIPTION;
 * ruby_options without ruby_init segfaults (no execution context).
 * Writable argv buffers: ruby_options may write into argv strings.
 * argv[0] is the plain program name, NOT the host smoke's mimicked
 * "./host-prefix/bin/ruby": on Android there is no installed prefix,
 * so stdlib/extension loadpath must be set explicitly when the
 * runtime files are packaged (later slice); this smoke only proves
 * compile/link of the sequence, not runtime execution.
 * Thread ownership: ruby_init_stack records THIS thread's stack, so
 * the interpreter is pinned to the starting thread; evalLong from
 * any other thread fails instead of corrupting GC stack scans.
 * A dedicated Ruby thread is the likely final design. */
static int questruby_start_ruby(JNIEnv *env,
                                volatile questruby_value *stack_anchor) {
    if (questruby_ruby_started) {
        if (pthread_equal(pthread_self(), questruby_ruby_thread)) {
            return 0;
        }
        snprintf(questruby_last_error, sizeof questruby_last_error,
                 "start: wrong thread");
        return -1;
    }
    static char arg0[] = "questruby";
    /* No gems in the packaged runtime: with the extracted stdlib on
     * the loadpath, RubyGems/default-gem activation made
     * ruby_executable_node fail (status=1, errinfo=nil; CI run
     * 52730894808). RGSS games need no gems, so disable them. */
    static char arg_disable_gems[] = "--disable-gems";
    static char arg_e[] = "-e";
    static char arg_empty[] = "";
    static char inc_stdlib[1200];
    static char inc_arch[1200];
#if defined(__aarch64__)
    static const char arch[] = "aarch64-linux-android";
#elif defined(__x86_64__)
    static const char arch[] = "x86_64-linux-android";
#else
    static const char arch[] = "unknown-linux-android";
#endif
    char *argv[7];
    int argc = 0;
    argv[argc++] = arg0;
    argv[argc++] = arg_disable_gems;
    if (questruby_runtime_root[0] != '\0') {
        /* -I entries put the extracted stdlib on $LOAD_PATH; writable
         * static buffers because ruby_options may write into argv. */
        snprintf(inc_stdlib, sizeof inc_stdlib, "-I%s/lib/ruby/3.4.0",
                 questruby_runtime_root);
        snprintf(inc_arch, sizeof inc_arch, "-I%s/lib/ruby/3.4.0/%s",
                 questruby_runtime_root, arch);
        argv[argc++] = inc_stdlib;
        argv[argc++] = inc_arch;
    }
    argv[argc++] = arg_e;
    argv[argc++] = arg_empty;
    argv[argc] = 0;
    char **argv_ptr = argv;
    ruby_sysinit(&argc, &argv_ptr);
    ruby_init_stack(stack_anchor);
    ruby_init();
    void *node = ruby_options(argc, argv);
    int status = 0;
    if (!ruby_executable_node(node, &status)) {
        questruby_record_error("ruby_executable_node", status);
        return -1;
    }
    /* Phase 2 compat shim slice A: install Fixnum/Bignum aliases and
     * File.exists?/Dir.exists? before any game script runs. */
    int shim_state = 0;
    rb_eval_string_protect(questruby_compat_shim, &shim_state);
    if (shim_state != 0) {
        questruby_record_error("compat_shim", shim_state);
        return -1;
    }
    questruby_install_bitmap_bridge(env);
    questruby_install_host_bridge(env);
    questruby_install_text_bridge(env);
    questruby_ruby_thread = pthread_self();
    questruby_ruby_started = 1;
    return 0;
}

/* Evaluates a Ruby expression expected to return an Integer.
 * Returns the value, or Long.MIN_VALUE on Ruby exception / start failure.
 * Intended host: io.github.ruanhuang.questruby.NativeSmoke.evalLong(String)
 */
JNIEXPORT jlong JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_evalLong(
        JNIEnv *env, jclass clazz, jstring expression) {
    (void) clazz;
    volatile questruby_value stack_anchor = 0;
    questruby_env = env;
    if (expression == 0 || questruby_start_ruby(env, &stack_anchor) != 0) {
        return (jlong) INT64_MIN;
    }
    const char *utf = (*env)->GetStringUTFChars(env, expression, 0);
    if (utf == 0) {
        return (jlong) INT64_MIN;
    }
    int state = 0;
    questruby_value result = rb_eval_string_protect(utf, &state);
    (*env)->ReleaseStringUTFChars(env, expression, utf);
    if (state != 0) {
        questruby_record_error("eval", state);
        return (jlong) INT64_MIN;
    }
    return (jlong) rb_num2long(result);
}

/* Records the extracted runtime root; must be called before the first
 * evalLong (loadpath is fixed at ruby_options time). Returns JNI_FALSE
 * if Ruby already started, the path is not absolute, or it is too long.
 * Intended host: NativeSmoke.configure(String) */
JNIEXPORT jboolean JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_configure(
        JNIEnv *env, jclass clazz, jstring runtime_root) {
    (void) clazz;
    if (questruby_ruby_started || runtime_root == 0) {
        return JNI_FALSE;
    }
    const char *utf = (*env)->GetStringUTFChars(env, runtime_root, 0);
    if (utf == 0) {
        return JNI_FALSE;
    }
    size_t len = strlen(utf);
    int ok = len > 1 && len < sizeof questruby_runtime_root && utf[0] == '/';
    if (ok) {
        memcpy(questruby_runtime_root, utf, len + 1);
    }
    (*env)->ReleaseStringUTFChars(env, runtime_root, utf);
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Returns the last recorded start/eval failure (empty if none).
 * Intended host: NativeSmoke.lastError() */
JNIEXPORT jstring JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_lastError(
        JNIEnv *env, jclass clazz) {
    (void) clazz;
    return (*env)->NewStringUTF(env, questruby_last_error);
}

/* Returns the structured last-error record the shim filled in
 * (QuestRuby.last_error: kind, script, class, message), joined with
 * unit separators; empty when none or Ruby not started. Must run on
 * the Ruby thread. Intended host: NativeSmoke.lastErrorRecord() */
JNIEXPORT jstring JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_lastErrorRecord(
        JNIEnv *env, jclass clazz) {
    (void) clazz;
    if (!questruby_ruby_started ||
        !pthread_equal(pthread_self(), questruby_ruby_thread)) {
        return (*env)->NewStringUTF(env, "");
    }
    int state = 0;
    questruby_value joined = rb_eval_string_protect(
        "(QuestRuby.last_error || []).join(\"\\x1f\")", &state);
    if (state != 0) {
        return (*env)->NewStringUTF(env, "");
    }
    const char *text = rb_string_value_cstr(&joined);
    return (*env)->NewStringUTF(env, text != 0 ? text : "");
}

/* Changes the process working directory to the game directory so the
 * shim's '.' $LOAD_PATH entry (slice C) resolves game-relative
 * requires the way RGSS-era scripts expect. Process-wide, so call it
 * on the Ruby thread before loading game scripts. Returns JNI_FALSE
 * for a null/non-absolute path or a failed chdir.
 * Intended host: NativeSmoke.chdir(String) */
JNIEXPORT jboolean JNICALL
Java_io_github_ruanhuang_questruby_NativeSmoke_chdir(
        JNIEnv *env, jclass clazz, jstring dir) {
    (void) clazz;
    if (dir == 0) {
        return JNI_FALSE;
    }
    const char *utf = (*env)->GetStringUTFChars(env, dir, 0);
    if (utf == 0) {
        return JNI_FALSE;
    }
    int ok = utf[0] == '/' && chdir(utf) == 0;
    (*env)->ReleaseStringUTFChars(env, dir, utf);
    return ok ? JNI_TRUE : JNI_FALSE;
}
