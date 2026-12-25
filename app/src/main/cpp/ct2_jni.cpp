#include <jni.h>
#include <android/log.h>

#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "ctranslate2/translator.h"

#define LOG_TAG "ScreenLensCT2"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct TranslatorHandle {
    std::unique_ptr<ctranslate2::Translator> translator;
    std::mutex mutex;
};

std::string jstringToStd(JNIEnv* env, jstring value) {
    if (!value) return {};
    jclass stringClass = env->FindClass("java/lang/String");
    static jmethodID getBytes = nullptr;
    if (!getBytes) {
        getBytes = env->GetMethodID(stringClass, "getBytes", "(Ljava/lang/String;)[B");
    }
    jstring utf8 = env->NewStringUTF("UTF-8");
    auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(value, getBytes, utf8));
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(stringClass);
    if (!bytes) return {};
    const jsize len = env->GetArrayLength(bytes);
    std::string result(static_cast<size_t>(len), '\0');
    if (len > 0) {
        env->GetByteArrayRegion(bytes, 0, len, reinterpret_cast<jbyte*>(result.data()));
    }
    env->DeleteLocalRef(bytes);
    return result;
}

jstring stdToJstring(JNIEnv* env, const std::string& value) {
    jclass stringClass = env->FindClass("java/lang/String");
    static jmethodID ctor = nullptr;
    if (!ctor) {
        ctor = env->GetMethodID(stringClass, "<init>", "([BLjava/lang/String;)V");
    }
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(value.size()));
    if (!value.empty()) {
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(value.size()),
                                reinterpret_cast<const jbyte*>(value.data()));
    }
    jstring utf8 = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(stringClass, ctor, bytes, utf8));
    env->DeleteLocalRef(utf8);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(stringClass);
    return result;
}

void throwRuntime(JNIEnv* env, const char* message) {
    jclass cls = env->FindClass("java/lang/RuntimeException");
    if (cls) {
        env->ThrowNew(cls, message);
    }
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_screenlens_v2_translate_Ct2Native_nativeLoad(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelDir,
    jint numThreads) {
    try {
        const std::string path = jstringToStd(env, modelDir);
        if (path.empty()) {
            throwRuntime(env, "Model directory path is empty");
            return 0;
        }
        ctranslate2::ReplicaPoolConfig config;
        config.num_threads_per_replica = numThreads > 0 ? static_cast<size_t>(numThreads) : 2;
        auto handle = std::make_unique<TranslatorHandle>();
        handle->translator = std::make_unique<ctranslate2::Translator>(
            path,
            ctranslate2::Device::CPU,
            ctranslate2::ComputeType::DEFAULT,
            std::vector<int>{0},
            false,
            config);
        return reinterpret_cast<jlong>(handle.release());
    } catch (const std::exception& e) {
        LOGE("nativeLoad failed: %s", e.what());
        throwRuntime(env, e.what());
        return 0;
    } catch (...) {
        LOGE("nativeLoad failed with unknown exception");
        throwRuntime(env, "Unknown native error during CTranslate2 model load");
        return 0;
    }
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_screenlens_v2_translate_Ct2Native_nativeTranslateBatch(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handlePtr,
    jobjectArray sources,
    jint beamSize,
    jfloat repetitionPenalty,
    jint maxDecodingLength) {
    if (handlePtr == 0 || !sources) {
        return nullptr;
    }
    auto* handle = reinterpret_cast<TranslatorHandle*>(handlePtr);

    try {
        const jsize batchSize = env->GetArrayLength(sources);
        std::vector<std::vector<std::string>> batch;
        batch.reserve(static_cast<size_t>(batchSize));

        for (jsize i = 0; i < batchSize; ++i) {
            auto row = static_cast<jobjectArray>(env->GetObjectArrayElement(sources, i));
            std::vector<std::string> tokens;
            if (row) {
                const jsize len = env->GetArrayLength(row);
                tokens.reserve(static_cast<size_t>(len));
                for (jsize j = 0; j < len; ++j) {
                    auto jtok = static_cast<jstring>(env->GetObjectArrayElement(row, j));
                    tokens.emplace_back(jstringToStd(env, jtok));
                    if (jtok) env->DeleteLocalRef(jtok);
                }
                env->DeleteLocalRef(row);
            }
            batch.emplace_back(std::move(tokens));
        }

        ctranslate2::TranslationOptions options;
        options.beam_size = beamSize > 0 ? static_cast<size_t>(beamSize) : 1;
        options.repetition_penalty = repetitionPenalty > 0.f ? repetitionPenalty : 1.0f;
        options.no_repeat_ngram_size = 3;
        options.max_decoding_length = maxDecodingLength > 0 ? static_cast<size_t>(maxDecodingLength) : 128;
        options.return_alternatives = false;

        std::vector<ctranslate2::TranslationResult> results;
        {
            std::lock_guard<std::mutex> lock(handle->mutex);
            results = handle->translator->translate_batch(batch, options);
        }

        jclass stringClass = env->FindClass("java/lang/String");
        jclass stringArrayClass = env->FindClass("[Ljava/lang/String;");
        jobjectArray output = env->NewObjectArray(batchSize, stringArrayClass, nullptr);

        for (jsize i = 0; i < batchSize; ++i) {
            const auto& outTokens = (static_cast<size_t>(i) < results.size() && !results[i].hypotheses.empty())
                ? results[i].hypotheses[0]
                : std::vector<std::string>{};
            jobjectArray outRow = env->NewObjectArray(static_cast<jsize>(outTokens.size()), stringClass, nullptr);
            for (jsize j = 0; j < static_cast<jsize>(outTokens.size()); ++j) {
                jstring tok = stdToJstring(env, outTokens[j]);
                env->SetObjectArrayElement(outRow, j, tok);
                env->DeleteLocalRef(tok);
            }
            env->SetObjectArrayElement(output, i, outRow);
            env->DeleteLocalRef(outRow);
        }
        return output;
    } catch (const std::exception& e) {
        LOGE("nativeTranslateBatch failed: %s", e.what());
        throwRuntime(env, e.what());
        return nullptr;
    } catch (...) {
        LOGE("nativeTranslateBatch failed with unknown exception");
        throwRuntime(env, "Unknown native error during CTranslate2 batch translation");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_screenlens_v2_translate_Ct2Native_nativeClose(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handlePtr) {
    if (handlePtr == 0) return;
    auto* handle = reinterpret_cast<TranslatorHandle*>(handlePtr);
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        handle->translator.reset();
    }
    delete handle;
}
