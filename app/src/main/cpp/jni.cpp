// SPDX-License-Identifier: GPL-3.0-or-later
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>
#include <malloc.h>

#include <exception>
#include <memory>
#include <new>
#include <stdexcept>
#include <string>

#include "ocr.h"

namespace {

struct AssetCloser {
    void operator()(AAsset* asset) const { AAsset_close(asset); }
};
using Asset = std::unique_ptr<AAsset, AssetCloser>;

Asset openAsset(AAssetManager* assets, const char* path) {
    Asset asset(AAssetManager_open(assets, path, AASSET_MODE_BUFFER));
    // Null when missing, but also when there is no memory left to unpack it.
    if (!asset || !AAsset_getBuffer(asset.get())) throw std::bad_alloc();
    return asset;
}

std::string text(const Asset& asset) {
    return {static_cast<const char*>(AAsset_getBuffer(asset.get())), static_cast<size_t>(AAsset_getLength64(asset.get()))};
}

ocr::Model openModel(AAssetManager* assets, const char* param, const char* weights) {
    std::shared_ptr<AAsset> asset = openAsset(assets, weights);
    return {text(openAsset(assets, param)), {asset, static_cast<const uint8_t*>(AAsset_getBuffer(asset.get()))}};
}

class PixelLock {
public:
    PixelLock(JNIEnv* env, jobject bitmap) : env(env), bitmap(bitmap) {
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) pixels = nullptr;
    }
    ~PixelLock() {
        if (!pixels) return;
        // JNI must not be used while a Java exception is on its way, so it has to wait.
        jthrowable pending = env->ExceptionOccurred();
        if (pending) env->ExceptionClear();
        AndroidBitmap_unlockPixels(env, bitmap);
        if (pending) env->Throw(pending);
    }
    PixelLock(const PixelLock&) = delete;
    PixelLock& operator=(const PixelLock&) = delete;

    void* pixels = nullptr;

private:
    JNIEnv* env;
    jobject bitmap;
};

jobjectArray toJava(JNIEnv* env, const std::vector<ocr::Line>& lines) {
    jclass type = env->FindClass("io/github/wszystkoinic/sharetotext/OcrLine");
    if (!type) return nullptr;
    jmethodID create = env->GetMethodID(type, "<init>", "(Ljava/lang/String;[F[F)V");
    if (!create) return nullptr;
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(lines.size()), type, nullptr);
    if (!result) return nullptr;
    for (size_t i = 0; i < lines.size(); i++) {
        // The charset has no characters outside the BMP, so UTF-8 equals the modified UTF-8 that JNI expects.
        jstring string = env->NewStringUTF(lines[i].text.c_str());
        jfloatArray corners = string ? env->NewFloatArray(8) : nullptr;
        // One per char of the string, see above.
        const std::vector<float>& middles = lines[i].positions;
        jfloatArray positions = corners ? env->NewFloatArray(static_cast<jsize>(middles.size())) : nullptr;
        if (!positions) return nullptr;
        env->SetFloatArrayRegion(positions, 0, static_cast<jsize>(middles.size()), middles.data());
        float xy[8];
        for (int k = 0; k < 4; k++) {
            xy[2 * k] = lines[i].quad.p[k].x;
            xy[2 * k + 1] = lines[i].quad.p[k].y;
        }
        env->SetFloatArrayRegion(corners, 0, 8, xy);
        jobject line = env->NewObject(type, create, string, corners, positions);
        if (!line) return nullptr;
        env->SetObjectArrayElement(result, static_cast<jsize>(i), line);
        env->DeleteLocalRef(line);
        env->DeleteLocalRef(positions);
        env->DeleteLocalRef(corners);
        env->DeleteLocalRef(string);
    }
    return result;
}

// Passes the places on to FoundListener.onFound() as one array, 8 numbers for each.
void tellFound(JNIEnv* env, jobject listener, const std::vector<ocr::Quad>& places) {
    std::vector<float> corners;
    for (const ocr::Quad& quad : places) {
        for (ocr::Point p : quad.p) corners.insert(corners.end(), {p.x, p.y});
    }
    jclass type = env->GetObjectClass(listener);
    jmethodID onFound = env->GetMethodID(type, "onFound", "([F)V");
    jfloatArray array = onFound ? env->NewFloatArray(static_cast<jsize>(corners.size())) : nullptr;
    if (array) {
        env->SetFloatArrayRegion(array, 0, static_cast<jsize>(corners.size()), corners.data());
        env->CallVoidMethod(listener, onFound, array);
    }
    // JNI must not be used any further then. The Java exception stays and reaches the caller.
    if (env->ExceptionCheck()) throw std::runtime_error("onFound");
    env->DeleteLocalRef(array);
    env->DeleteLocalRef(type);
}

void throwJava(JNIEnv* env, const char* type, const char* message) {
    if (env->ExceptionCheck()) return;
    if (jclass c = env->FindClass(type)) env->ThrowNew(c, message);
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_wszystkoinic_sharetotext_NativeOcr_needsWhite(JNIEnv* env, jobject, jobject bitmap) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return JNI_FALSE;
    }
    PixelLock lock(env, bitmap);
    return lock.pixels && ocr::pickBackdrop({static_cast<const uint8_t*>(lock.pixels), static_cast<int>(info.width),
                                             static_cast<int>(info.height), info.stride}) == 1;
}

// Returns 0 when there is no memory, or no thread, left for it. The asset manager has to outlive the engine.
extern "C" JNIEXPORT jlong JNICALL
Java_io_github_wszystkoinic_sharetotext_NativeOcr_start(JNIEnv* env, jobject, jobject assetManager, jint width, jint height,
                                                        jint findThreads, jint tilesAtOnce, jint readThreads,
                                                        jboolean saveMemory) {
    try {
        AAssetManager* assets = AAssetManager_fromJava(env, assetManager);
        ocr::Options options;
        options.findThreads = findThreads;
        options.tilesAtOnce = tilesAtOnce;
        options.readThreads = readThreads;
        options.saveMemory = saveMemory;
        return reinterpret_cast<jlong>(new ocr::Engine(
            [=] { return openModel(assets, "ocr/det.param", "ocr/det.bin"); },
            [=] { return openModel(assets, "ocr/rec.param", "ocr/rec.bin"); },
            text(openAsset(assets, "ocr/charset.txt")), width, height, options));
    } catch (const std::exception&) {
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL Java_io_github_wszystkoinic_sharetotext_NativeOcr_stop(JNIEnv*, jobject, jlong engine) {
    delete reinterpret_cast<ocr::Engine*>(engine);
}

// Returns null when cancelled.
extern "C" JNIEXPORT jobjectArray JNICALL
Java_io_github_wszystkoinic_sharetotext_NativeOcr_recognize(JNIEnv* env, jobject, jlong engine, jobject bitmap,
                                                            jboolean onWhite, jobject cancelFlag, jobject listener) {
    try {
        if (!engine) throw std::bad_alloc();
        AndroidBitmapInfo info;
        auto* cancelled = static_cast<const uint8_t*>(env->GetDirectBufferAddress(cancelFlag));
        if (!cancelled || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
            throwJava(env, "java/lang/IllegalArgumentException", "unsupported bitmap");
            return nullptr;
        }
        std::vector<ocr::Line> lines;
        ocr::Timings timings;
        ocr::Status status;
        {
            PixelLock lock(env, bitmap);
            if (!lock.pixels) throw std::bad_alloc();
            ocr::Image image{static_cast<const uint8_t*>(lock.pixels), static_cast<int>(info.width),
                             static_cast<int>(info.height), info.stride, onWhite ? 1.f : 0.f};
            status = reinterpret_cast<ocr::Engine*>(engine)->recognize(
                image, [&] { return __atomic_load_n(cancelled, __ATOMIC_RELAXED) != 0; },
                [&](const std::vector<ocr::Quad>& places) { tellFound(env, listener, places); }, lines, timings);
        }
        if (status == ocr::Status::Cancelled) return nullptr;
        if (status == ocr::Status::Failed) {
            throwJava(env, "java/lang/IllegalStateException", "text recognition failed");
            return nullptr;
        }
        // Sizes and times only, never the text.
        __android_log_print(ANDROID_LOG_INFO, "ShareToText", "%ux%u: detect %.0f ms, recognize %.0f ms, %d boxes",
                            info.width, info.height, timings.detectMs, timings.recognizeMs, timings.lines);
        return toJava(env, lines);
    } catch (const std::bad_alloc&) {
        throwJava(env, "java/lang/OutOfMemoryError", "text recognition");
    } catch (const std::exception&) {
        throwJava(env, "java/lang/IllegalStateException", "text recognition failed");
    }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL Java_io_github_wszystkoinic_sharetotext_NativeOcr_freeMemory(JNIEnv*, jobject) {
    mallopt(M_PURGE, 0);
}
