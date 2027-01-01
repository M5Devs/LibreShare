#include "shara_c_api.h"

#include "crc32.h"
#include "scheduler.h"
#include "sha256.h"

#include <algorithm>
#include <cstring>
#include <new>

namespace {

uint32_t clampConcurrency(uint32_t value) {
    return std::max<uint32_t>(SHARA_MIN_CONCURRENCY,
                              std::min<uint32_t>(value, SHARA_MAX_CONCURRENCY));
}

uint64_t clampChunk(uint64_t value) {
    if (value == 0) return 4ULL * 1024ULL * 1024ULL;
    return std::max<uint64_t>(SHARA_MIN_CHUNK_BYTES,
                              std::min<uint64_t>(value, SHARA_MAX_CHUNK_BYTES));
}

uint64_t clampBuffer(uint64_t value) {
    if (value == 0) return 128ULL * 1024ULL;
    return std::max<uint64_t>(SHARA_MIN_BUFFER_BYTES,
                              std::min<uint64_t>(value, SHARA_MAX_BUFFER_BYTES));
}

SharaConfig resolve(const SharaDeviceProfile& profile,
                    SharaPreset preset,
                    const SharaConfig* custom) {
    SharaConfig result = shara_default_config();
    result.preset = preset;
    result.verify_checksums = custom != nullptr ? custom->verify_checksums : 1;

    const uint32_t cores = std::max<uint32_t>(1, profile.cpu_cores);
    const bool low_end = profile.is_low_ram != 0 ||
                         profile.is_64bit == 0 ||
                         cores <= 2 ||
                         profile.total_ram_bytes < (1536ULL * 1024ULL * 1024ULL) ||
                         (profile.api_level > 0 && profile.api_level < 24);

    switch (preset) {
        case SHARA_PRESET_ECO:
            result.concurrency = std::min<uint32_t>(2, std::max<uint32_t>(1, cores / 2));
            result.chunk_size_bytes = 1ULL * 1024ULL * 1024ULL;
            result.buffer_size_bytes = 64ULL * 1024ULL;
            break;
        case SHARA_PRESET_BALANCED:
            result.concurrency = std::min<uint32_t>(6, std::max<uint32_t>(2, cores));
            result.chunk_size_bytes = 4ULL * 1024ULL * 1024ULL;
            result.buffer_size_bytes = 128ULL * 1024ULL;
            break;
        case SHARA_PRESET_TURBO:
            result.concurrency = std::min<uint32_t>(16, std::max<uint32_t>(4, cores * 2));
            result.chunk_size_bytes = 16ULL * 1024ULL * 1024ULL;
            result.buffer_size_bytes = 512ULL * 1024ULL;
            break;
        case SHARA_PRESET_CUSTOM:
            result.concurrency = clampConcurrency(
                custom != nullptr && custom->concurrency != 0 ? custom->concurrency : 4
            );
            result.chunk_size_bytes = clampChunk(custom != nullptr ? custom->chunk_size_bytes : 0);
            result.buffer_size_bytes = clampBuffer(custom != nullptr ? custom->buffer_size_bytes : 0);
            break;
        case SHARA_PRESET_AUTO:
        default:
            if (low_end) {
                result.concurrency = std::min<uint32_t>(2, cores);
                result.chunk_size_bytes = 2ULL * 1024ULL * 1024ULL;
                result.buffer_size_bytes = 64ULL * 1024ULL;
            } else if (cores <= 4 || profile.total_ram_bytes < (6ULL * 1024ULL * 1024ULL * 1024ULL)) {
                result.concurrency = std::min<uint32_t>(4, cores);
                result.chunk_size_bytes = 4ULL * 1024ULL * 1024ULL;
                result.buffer_size_bytes = 128ULL * 1024ULL;
            } else {
                result.concurrency = std::min<uint32_t>(8, std::max<uint32_t>(4, cores));
                result.chunk_size_bytes = 8ULL * 1024ULL * 1024ULL;
                result.buffer_size_bytes = 256ULL * 1024ULL;
            }
            break;
    }

    result.concurrency = clampConcurrency(result.concurrency);
    result.chunk_size_bytes = clampChunk(result.chunk_size_bytes);
    result.buffer_size_bytes = clampBuffer(result.buffer_size_bytes);
    return result;
}

}

extern "C" {

const char* shara_version_string(void) {
    return "Shara 1.0.0 portable core";
}

SharaConfig shara_default_config(void) {
    SharaConfig config{};
    config.preset = SHARA_PRESET_AUTO;
    config.concurrency = 4;
    config.chunk_size_bytes = 4ULL * 1024ULL * 1024ULL;
    config.buffer_size_bytes = 128ULL * 1024ULL;
    config.verify_checksums = 1;
    return config;
}

int shara_auto_tune(const SharaDeviceProfile* profile,
                    SharaPreset preset,
                    const SharaConfig* custom,
                    SharaConfig* out_config) {
    if (profile == nullptr || out_config == nullptr) return 0;
    *out_config = resolve(*profile, preset, custom);
    return 1;
}

size_t shara_plan_segments(uint64_t total_bytes,
                           uint64_t chunk_size_bytes,
                           SharaSegment* out_segments,
                           size_t capacity) {
    if (total_bytes == 0 || chunk_size_bytes == 0) return 0;
    const uint64_t count64 = total_bytes / chunk_size_bytes +
                             (total_bytes % chunk_size_bytes == 0 ? 0 : 1);
    if (count64 > static_cast<uint64_t>(SIZE_MAX)) return 0;
    const size_t count = static_cast<size_t>(count64);
    if (out_segments == nullptr || capacity == 0) return count;

    const size_t writable = std::min(count, capacity);
    uint64_t start = 0;
    for (size_t i = 0; i < writable; ++i) {
        const uint64_t remaining = total_bytes - start;
        const uint64_t length = std::min(chunk_size_bytes, remaining);
        out_segments[i].index = static_cast<uint32_t>(i);
        out_segments[i].start = start;
        out_segments[i].end = start + length - 1;
        out_segments[i].state = SHARA_SEGMENT_PENDING;
        out_segments[i].crc32 = 0;
        out_segments[i].attempts = 0;
        start += length;
    }
    return count;
}

uint32_t shara_crc32(const uint8_t* data, size_t length) {
    if (data == nullptr || length == 0) return 0;
    return shara::crc32(data, length);
}

uint32_t shara_crc32_update(uint32_t crc, const uint8_t* data, size_t length) {
    if (data == nullptr || length == 0) return crc;
    return shara::crc32Update(crc, data, length);
}

void shara_sha256_hex(const uint8_t* data, size_t length, char out_hex[SHARA_SHA256_HEX_SIZE]) {
    if (out_hex == nullptr) return;
    const std::string value = shara::Sha256::hex(data, length);
    std::strncpy(out_hex, value.c_str(), SHARA_SHA256_HEX_SIZE - 1);
    out_hex[SHARA_SHA256_HEX_SIZE - 1] = '\0';
}

SharaSha256Context* shara_sha256_create(void) {
    return reinterpret_cast<SharaSha256Context*>(new (std::nothrow) shara::Sha256());
}

void shara_sha256_update(SharaSha256Context* context, const uint8_t* data, size_t length) {
    if (context == nullptr || data == nullptr || length == 0) return;
    reinterpret_cast<shara::Sha256*>(context)->update(data, length);
}

void shara_sha256_final_hex(SharaSha256Context* context, char out_hex[SHARA_SHA256_HEX_SIZE]) {
    if (context == nullptr || out_hex == nullptr) return;
    const std::string value = reinterpret_cast<shara::Sha256*>(context)->finalHex();
    std::strncpy(out_hex, value.c_str(), SHARA_SHA256_HEX_SIZE - 1);
    out_hex[SHARA_SHA256_HEX_SIZE - 1] = '\0';
}

void shara_sha256_destroy(SharaSha256Context* context) {
    delete reinterpret_cast<shara::Sha256*>(context);
}

SharaScheduler* shara_scheduler_create(uint64_t total_bytes,
                                       const SharaConfig* config,
                                       const SharaSegment* existing_segments,
                                       size_t existing_count) {
    const SharaConfig effective = config != nullptr ? *config : shara_default_config();
    auto* scheduler = new (std::nothrow) shara::Scheduler(
        total_bytes,
        effective,
        existing_segments,
        existing_count
    );
    return reinterpret_cast<SharaScheduler*>(scheduler);
}

void shara_scheduler_destroy(SharaScheduler* scheduler) {
    delete reinterpret_cast<shara::Scheduler*>(scheduler);
}

size_t shara_scheduler_segment_count(const SharaScheduler* scheduler) {
    if (scheduler == nullptr) return 0;
    return reinterpret_cast<const shara::Scheduler*>(scheduler)->segmentCount();
}

int shara_scheduler_get_segment(const SharaScheduler* scheduler,
                                size_t index,
                                SharaSegment* out_segment) {
    if (scheduler == nullptr) return 0;
    return reinterpret_cast<const shara::Scheduler*>(scheduler)->getSegment(index, out_segment);
}

int shara_scheduler_next_segment(SharaScheduler* scheduler, SharaSegment* out_segment) {
    if (scheduler == nullptr) return -1;
    return reinterpret_cast<shara::Scheduler*>(scheduler)->nextSegment(out_segment);
}

int shara_scheduler_complete_segment(SharaScheduler* scheduler,
                                     uint32_t index,
                                     uint32_t crc32,
                                     uint8_t checksum_valid) {
    if (scheduler == nullptr) return 0;
    return reinterpret_cast<shara::Scheduler*>(scheduler)->completeSegment(
        index, crc32, checksum_valid != 0
    );
}

int shara_scheduler_fail_segment(SharaScheduler* scheduler, uint32_t index) {
    if (scheduler == nullptr) return 0;
    return reinterpret_cast<shara::Scheduler*>(scheduler)->failSegment(index);
}

void shara_scheduler_pause(SharaScheduler* scheduler) {
    if (scheduler == nullptr) return;
    reinterpret_cast<shara::Scheduler*>(scheduler)->pause();
}

void shara_scheduler_resume(SharaScheduler* scheduler) {
    if (scheduler == nullptr) return;
    reinterpret_cast<shara::Scheduler*>(scheduler)->resume();
}

void shara_scheduler_cancel(SharaScheduler* scheduler) {
    if (scheduler == nullptr) return;
    reinterpret_cast<shara::Scheduler*>(scheduler)->cancel();
}

int shara_scheduler_is_done(const SharaScheduler* scheduler) {
    if (scheduler == nullptr) return 1;
    return reinterpret_cast<const shara::Scheduler*>(scheduler)->isDone() ? 1 : 0;
}

SharaProgress shara_scheduler_progress(const SharaScheduler* scheduler) {
    if (scheduler == nullptr) {
        SharaProgress empty{};
        empty.status = SHARA_STATUS_FAILED;
        return empty;
    }
    return reinterpret_cast<const shara::Scheduler*>(scheduler)->progress();
}

void shara_scheduler_set_sha256(SharaScheduler* scheduler, const char* sha256_hex) {
    if (scheduler == nullptr) return;
    reinterpret_cast<shara::Scheduler*>(scheduler)->setSha256(
        sha256_hex != nullptr ? sha256_hex : ""
    );
}

}
