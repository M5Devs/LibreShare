#include <jni.h>

#include "shara_c_api.h"

#include <cstdint>
#include <fstream>
#include <string>
#include <vector>

namespace {


jlongArray newLongArray(JNIEnv* env, const std::vector<jlong>& values) {
    jlongArray array = env->NewLongArray(static_cast<jsize>(values.size()));
    if (array != nullptr && !values.empty()) {
        env->SetLongArrayRegion(array, 0, static_cast<jsize>(values.size()), values.data());
    }
    return array;
}

std::string fromJavaString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

SharaScheduler* schedulerFrom(jlong handle) {
    return reinterpret_cast<SharaScheduler*>(static_cast<intptr_t>(handle));
}


}

extern "C" {

JNIEXPORT jlongArray JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeAutoTune(
    JNIEnv* env,
    jobject,
    jint cpuCores,
    jlong totalRamBytes,
    jboolean is64Bit,
    jboolean isLowRam,
    jint apiLevel,
    jint preset,
    jint customConcurrency,
    jlong customChunkBytes,
    jlong customBufferBytes,
    jboolean customVerify) {
    SharaDeviceProfile profile{};
    profile.cpu_cores = static_cast<uint32_t>(cpuCores < 0 ? 0 : cpuCores);
    profile.total_ram_bytes = static_cast<uint64_t>(totalRamBytes < 0 ? 0 : totalRamBytes);
    profile.is_64bit = is64Bit ? 1 : 0;
    profile.is_low_ram = isLowRam ? 1 : 0;
    profile.api_level = static_cast<uint32_t>(apiLevel < 0 ? 0 : apiLevel);

    SharaConfig custom{};
    custom.preset = SHARA_PRESET_CUSTOM;
    custom.concurrency = static_cast<uint32_t>(customConcurrency < 0 ? 0 : customConcurrency);
    custom.chunk_size_bytes = static_cast<uint64_t>(customChunkBytes < 0 ? 0 : customChunkBytes);
    custom.buffer_size_bytes = static_cast<uint64_t>(customBufferBytes < 0 ? 0 : customBufferBytes);
    custom.verify_checksums = customVerify ? 1 : 0;

    SharaConfig output{};
    if (!shara_auto_tune(
            &profile,
            static_cast<SharaPreset>(preset),
            &custom,
            &output)) {
        return newLongArray(env, {});
    }
    return newLongArray(env, {
        static_cast<jlong>(output.concurrency),
        static_cast<jlong>(output.chunk_size_bytes),
        static_cast<jlong>(output.buffer_size_bytes),
        static_cast<jlong>(output.verify_checksums),
    });
}

JNIEXPORT jlongArray JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativePlanSegments(
    JNIEnv* env,
    jobject,
    jlong totalBytes,
    jlong chunkBytes) {
    if (totalBytes <= 0 || chunkBytes <= 0) return newLongArray(env, {});
    const size_t count = shara_plan_segments(
        static_cast<uint64_t>(totalBytes),
        static_cast<uint64_t>(chunkBytes),
        nullptr,
        0);
    std::vector<SharaSegment> segments(count);
    if (count == 0) return newLongArray(env, {});
    shara_plan_segments(
        static_cast<uint64_t>(totalBytes),
        static_cast<uint64_t>(chunkBytes),
        segments.data(),
        segments.size());
    std::vector<jlong> values;
    values.reserve(count * 3);
    for (const SharaSegment& segment : segments) {
        values.push_back(static_cast<jlong>(segment.index));
        values.push_back(static_cast<jlong>(segment.start));
        values.push_back(static_cast<jlong>(segment.end));
    }
    return newLongArray(env, values);
}

JNIEXPORT jlong JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeCrc32(
    JNIEnv* env,
    jobject,
    jbyteArray data) {
    if (data == nullptr) return 0;
    const jsize length = env->GetArrayLength(data);
    if (length == 0) return 0;
    jbyte* bytes = env->GetByteArrayElements(data, nullptr);
    if (bytes == nullptr) return 0;
    const uint32_t value = shara_crc32(
        reinterpret_cast<const uint8_t*>(bytes),
        static_cast<size_t>(length));
    env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
    return static_cast<jlong>(value);
}

JNIEXPORT jstring JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSha256Hex(
    JNIEnv* env,
    jobject,
    jbyteArray data) {
    char hash[SHARA_SHA256_HEX_SIZE]{};
    if (data != nullptr) {
        const jsize length = env->GetArrayLength(data);
        jbyte* bytes = length > 0 ? env->GetByteArrayElements(data, nullptr) : nullptr;
        shara_sha256_hex(
            reinterpret_cast<const uint8_t*>(bytes),
            static_cast<size_t>(length),
            hash);
        if (bytes != nullptr) env->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
    } else {
        shara_sha256_hex(nullptr, 0, hash);
    }
    return env->NewStringUTF(hash);
}

JNIEXPORT jstring JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSha256File(
    JNIEnv* env,
    jobject,
    jstring path) {
    const std::string filePath = fromJavaString(env, path);
    if (filePath.empty()) return nullptr;
    std::ifstream input(filePath, std::ios::binary);
    if (!input.is_open()) return nullptr;

    SharaSha256Context* context = shara_sha256_create();
    if (context == nullptr) return nullptr;
    std::vector<uint8_t> buffer(64 * 1024);
    while (input.good()) {
        input.read(reinterpret_cast<char*>(buffer.data()), static_cast<std::streamsize>(buffer.size()));
        const std::streamsize count = input.gcount();
        if (count > 0) {
            shara_sha256_update(context, buffer.data(), static_cast<size_t>(count));
        }
    }
    char hash[SHARA_SHA256_HEX_SIZE]{};
    shara_sha256_final_hex(context, hash);
    shara_sha256_destroy(context);
    return env->NewStringUTF(hash);
}

JNIEXPORT jlong JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerCreate(
    JNIEnv* env,
    jobject,
    jlong totalBytes,
    jint concurrency,
    jlong chunkBytes,
    jlong bufferBytes,
    jboolean verifyChecksums,
    jlongArray completedSegments) {
    SharaConfig config{};
    config.preset = SHARA_PRESET_CUSTOM;
    config.concurrency = static_cast<uint32_t>(concurrency < 0 ? 0 : concurrency);
    config.chunk_size_bytes = static_cast<uint64_t>(chunkBytes < 0 ? 0 : chunkBytes);
    config.buffer_size_bytes = static_cast<uint64_t>(bufferBytes < 0 ? 0 : bufferBytes);
    config.verify_checksums = verifyChecksums ? 1 : 0;

    std::vector<SharaSegment> existing;
    if (completedSegments != nullptr) {
        const jsize length = env->GetArrayLength(completedSegments);
        jlong* values = env->GetLongArrayElements(completedSegments, nullptr);
        if (values != nullptr) {
            for (jsize i = 0; i + 3 < length; i += 4) {
                SharaSegment segment{};
                segment.index = static_cast<uint32_t>(values[i]);
                segment.start = static_cast<uint64_t>(values[i + 1]);
                segment.end = static_cast<uint64_t>(values[i + 2]);
                segment.state = SHARA_SEGMENT_COMPLETED;
                segment.crc32 = static_cast<uint32_t>(values[i + 3]);
                segment.attempts = 0;
                existing.push_back(segment);
            }
            env->ReleaseLongArrayElements(completedSegments, values, JNI_ABORT);
        }
    }

    SharaScheduler* scheduler = shara_scheduler_create(
        static_cast<uint64_t>(totalBytes < 0 ? 0 : totalBytes),
        &config,
        existing.empty() ? nullptr : existing.data(),
        existing.size());
    return static_cast<jlong>(reinterpret_cast<intptr_t>(scheduler));
}

JNIEXPORT jlongArray JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerNext(
    JNIEnv* env,
    jobject,
    jlong handle) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return newLongArray(env, {-1});
    SharaSegment segment{};
    const int result = shara_scheduler_next_segment(scheduler, &segment);
    if (result == 1) {
        return newLongArray(env, {
            1,
            static_cast<jlong>(segment.index),
            static_cast<jlong>(segment.start),
            static_cast<jlong>(segment.end),
            static_cast<jlong>(segment.attempts),
        });
    }
    return newLongArray(env, {static_cast<jlong>(result)});
}

JNIEXPORT jboolean JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerComplete(
    JNIEnv*,
    jobject,
    jlong handle,
    jint index,
    jlong crc32,
    jboolean checksumValid) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return JNI_FALSE;
    return shara_scheduler_complete_segment(
        scheduler,
        static_cast<uint32_t>(index),
        static_cast<uint32_t>(crc32),
        checksumValid ? 1 : 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerFail(
    JNIEnv*,
    jobject,
    jlong handle,
    jint index) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return JNI_FALSE;
    return shara_scheduler_fail_segment(
        scheduler,
        static_cast<uint32_t>(index)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerPause(
    JNIEnv*,
    jobject,
    jlong handle) {
    shara_scheduler_pause(schedulerFrom(handle));
}

JNIEXPORT void JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerResume(
    JNIEnv*,
    jobject,
    jlong handle) {
    shara_scheduler_resume(schedulerFrom(handle));
}

JNIEXPORT void JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerCancel(
    JNIEnv*,
    jobject,
    jlong handle) {
    shara_scheduler_cancel(schedulerFrom(handle));
}

JNIEXPORT void JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerDestroy(
    JNIEnv*,
    jobject,
    jlong handle) {
    shara_scheduler_destroy(schedulerFrom(handle));
}

JNIEXPORT jboolean JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerIsDone(
    JNIEnv*,
    jobject,
    jlong handle) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return JNI_TRUE;
    return shara_scheduler_is_done(scheduler) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlongArray JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerProgress(
    JNIEnv* env,
    jobject,
    jlong handle) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return newLongArray(env, {});
    const SharaProgress progress = shara_scheduler_progress(scheduler);
    return newLongArray(env, {
        static_cast<jlong>(progress.bytes_transferred),
        static_cast<jlong>(progress.total_bytes),
        static_cast<jlong>(progress.speed_bytes_per_sec),
        static_cast<jlong>(progress.eta_seconds),
        static_cast<jlong>(progress.active_streams),
        static_cast<jlong>(progress.completed_segments),
        static_cast<jlong>(progress.total_segments),
        static_cast<jlong>(progress.status),
    });
}

JNIEXPORT jstring JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerSha256(
    JNIEnv* env,
    jobject,
    jlong handle) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return env->NewStringUTF("");
    const SharaProgress progress = shara_scheduler_progress(scheduler);
    return env->NewStringUTF(progress.sha256_hex);
}

JNIEXPORT void JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerSetSha256(
    JNIEnv* env,
    jobject,
    jlong handle,
    jstring sha256Hex) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return;
    const std::string value = fromJavaString(env, sha256Hex);
    shara_scheduler_set_sha256(scheduler, value.c_str());
}

JNIEXPORT jint JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerSegmentCount(
    JNIEnv*,
    jobject,
    jlong handle) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return 0;
    return static_cast<jint>(shara_scheduler_segment_count(scheduler));
}

JNIEXPORT jlongArray JNICALL
Java_com_m5devs_libreshare_shara_SharaNative_nativeSchedulerGetSegment(
    JNIEnv* env,
    jobject,
    jlong handle,
    jint index) {
    SharaScheduler* scheduler = schedulerFrom(handle);
    if (scheduler == nullptr) return newLongArray(env, {});
    SharaSegment segment{};
    if (!shara_scheduler_get_segment(
            scheduler,
            static_cast<size_t>(index < 0 ? 0 : index),
            &segment)) {
        return newLongArray(env, {});
    }
    return newLongArray(env, {
        static_cast<jlong>(segment.index),
        static_cast<jlong>(segment.start),
        static_cast<jlong>(segment.end),
        static_cast<jlong>(segment.state),
        static_cast<jlong>(segment.crc32),
        static_cast<jlong>(segment.attempts),
    });
}

}
