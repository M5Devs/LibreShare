#include "shara_c_api.h"
#include "scheduler.h"

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

int g_failures = 0;

#define CHECK(condition)                                                        \
    do {                                                                        \
        if (!(condition)) {                                                     \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition); \
            ++g_failures;                                                       \
        }                                                                       \
    } while (false)

SharaDeviceProfile profile(uint32_t cores, uint64_t ram, bool is64, bool low, uint32_t api) {
    SharaDeviceProfile value{};
    value.cpu_cores = cores;
    value.total_ram_bytes = ram;
    value.is_64bit = is64 ? 1 : 0;
    value.is_low_ram = low ? 1 : 0;
    value.api_level = api;
    return value;
}

void testAutoTune() {
    SharaConfig config{};

    const auto low = profile(2, 1024ULL * 1024ULL * 1024ULL, false, true, 19);
    CHECK(shara_auto_tune(&low, SHARA_PRESET_AUTO, nullptr, &config) == 1);
    CHECK(config.preset == SHARA_PRESET_AUTO);
    CHECK(config.concurrency == 2);
    CHECK(config.chunk_size_bytes == 2ULL * 1024ULL * 1024ULL);
    CHECK(config.buffer_size_bytes == 64ULL * 1024ULL);
    CHECK(config.verify_checksums == 1);

    const auto mid = profile(4, 4ULL * 1024ULL * 1024ULL * 1024ULL, true, false, 29);
    CHECK(shara_auto_tune(&mid, SHARA_PRESET_AUTO, nullptr, &config) == 1);
    CHECK(config.concurrency == 4);
    CHECK(config.chunk_size_bytes == 4ULL * 1024ULL * 1024ULL);
    CHECK(config.buffer_size_bytes == 128ULL * 1024ULL);

    const auto flagship = profile(8, 8ULL * 1024ULL * 1024ULL * 1024ULL, true, false, 34);
    CHECK(shara_auto_tune(&flagship, SHARA_PRESET_AUTO, nullptr, &config) == 1);
    CHECK(config.concurrency == 8);
    CHECK(config.chunk_size_bytes == 8ULL * 1024ULL * 1024ULL);
    CHECK(config.buffer_size_bytes == 256ULL * 1024ULL);

    SharaConfig custom{};
    custom.preset = SHARA_PRESET_CUSTOM;
    custom.concurrency = 99;
    custom.chunk_size_bytes = 100ULL * 1024ULL * 1024ULL;
    custom.buffer_size_bytes = 1;
    custom.verify_checksums = 0;
    CHECK(shara_auto_tune(&flagship, SHARA_PRESET_CUSTOM, &custom, &config) == 1);
    CHECK(config.concurrency == 16);
    CHECK(config.chunk_size_bytes == 32ULL * 1024ULL * 1024ULL);
    CHECK(config.buffer_size_bytes == 16ULL * 1024ULL);
    CHECK(config.verify_checksums == 0);

    SharaConfig zeros{};
    zeros.preset = SHARA_PRESET_CUSTOM;
    CHECK(shara_auto_tune(&mid, SHARA_PRESET_CUSTOM, &zeros, &config) == 1);
    CHECK(config.concurrency == 4);
    CHECK(config.chunk_size_bytes == 4ULL * 1024ULL * 1024ULL);
    CHECK(config.buffer_size_bytes == 128ULL * 1024ULL);

    CHECK(shara_auto_tune(nullptr, SHARA_PRESET_AUTO, nullptr, &config) == 0);
    CHECK(shara_auto_tune(&mid, SHARA_PRESET_AUTO, nullptr, nullptr) == 0);
}

void testPlanning() {
    CHECK(shara_plan_segments(0, 25, nullptr, 0) == 0);
    CHECK(shara_plan_segments(100, 0, nullptr, 0) == 0);
    CHECK(shara_plan_segments(100, 25, nullptr, 0) == 4);
    CHECK(shara_plan_segments(101, 25, nullptr, 0) == 5);

    std::vector<SharaSegment> segments(5);
    CHECK(shara_plan_segments(101, 25, segments.data(), segments.size()) == 5);
    CHECK(segments[0].index == 0);
    CHECK(segments[0].start == 0);
    CHECK(segments[0].end == 24);
    CHECK(segments[4].index == 4);
    CHECK(segments[4].start == 100);
    CHECK(segments[4].end == 100);
    CHECK(segments[4].state == SHARA_SEGMENT_PENDING);

    std::vector<SharaSegment> limited(2);
    CHECK(shara_plan_segments(101, 25, limited.data(), limited.size()) == 5);
    CHECK(limited[1].start == 25);
    CHECK(limited[1].end == 49);
}

void testChecksums() {
    const char* vector = "123456789";
    CHECK(shara_crc32(reinterpret_cast<const uint8_t*>(vector), 9) == 0xCBF43926U);
    CHECK(shara_crc32(nullptr, 0) == 0);
    const uint32_t first = shara_crc32_update(0, reinterpret_cast<const uint8_t*>(vector), 4);
    const uint32_t second = shara_crc32_update(first, reinterpret_cast<const uint8_t*>(vector + 4), 5);
    CHECK(second == 0xCBF43926U);

    char hash[SHARA_SHA256_HEX_SIZE]{};
    shara_sha256_hex(nullptr, 0, hash);
    CHECK(std::string(hash) == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");

    shara_sha256_hex(reinterpret_cast<const uint8_t*>("abc"), 3, hash);
    CHECK(std::string(hash) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");

    const std::string million(1'000'000, 'a');
    shara_sha256_hex(
        reinterpret_cast<const uint8_t*>(million.data()),
        million.size(),
        hash);
    CHECK(std::string(hash) == "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0");

    SharaSha256Context* context = shara_sha256_create();
    CHECK(context != nullptr);
    shara_sha256_update(context, reinterpret_cast<const uint8_t*>("a"), 1);
    shara_sha256_update(context, reinterpret_cast<const uint8_t*>("bc"), 2);
    shara_sha256_final_hex(context, hash);
    shara_sha256_destroy(context);
    CHECK(std::string(hash) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
}

SharaConfig schedulerConfig(uint32_t concurrency, uint64_t chunk) {
    SharaConfig config{};
    config.preset = SHARA_PRESET_CUSTOM;
    config.concurrency = concurrency;
    config.chunk_size_bytes = chunk;
    config.buffer_size_bytes = 128ULL * 1024ULL;
    config.verify_checksums = 1;
    return config;
}

void testSchedulerOutOfOrder() {
    int64_t now = 0;
    const SharaConfig config = schedulerConfig(2, 30);
    shara::Scheduler scheduler(100, config, nullptr, 0, [&now] { return now; });

    SharaSegment segment{};
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 0 && segment.start == 0 && segment.end == 29);
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 1 && segment.start == 30 && segment.end == 59);
    CHECK(scheduler.nextSegment(&segment) == 0);

    CHECK(scheduler.completeSegment(1, 0x1111, true) == 1);
    CHECK(scheduler.completeSegment(0, 0x2222, true) == 1);
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 2 && segment.start == 60 && segment.end == 89);
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 3 && segment.start == 90 && segment.end == 99);
    CHECK(scheduler.completeSegment(3, 0x3333, true) == 1);
    CHECK(scheduler.completeSegment(2, 0x4444, true) == 1);

    const SharaProgress progress = scheduler.progress();
    CHECK(progress.bytes_transferred == 100);
    CHECK(progress.total_bytes == 100);
    CHECK(progress.completed_segments == 4);
    CHECK(progress.total_segments == 4);
    CHECK(progress.status == SHARA_STATUS_COMPLETED);
    CHECK(scheduler.isDone());
    CHECK(scheduler.nextSegment(&segment) == -1);
}

void testSchedulerRetryAndCorruption() {
    int64_t now = 1000;
    const SharaConfig config = schedulerConfig(1, 5);
    shara::Scheduler scheduler(5, config, nullptr, 0, [&now] { return now; });

    SharaSegment segment{};
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 0 && segment.attempts == 0);
    CHECK(scheduler.failSegment(0) == 1);
    CHECK(scheduler.nextSegment(&segment) == 0);

    now += 101;
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 0 && segment.attempts == 1);
    CHECK(scheduler.completeSegment(0, 0, false) == 0);
    CHECK(scheduler.nextSegment(&segment) == 0);

    now += 201;
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 0 && segment.attempts == 2);
    CHECK(scheduler.completeSegment(0, 0xABCD, true) == 1);
    CHECK(scheduler.isDone());
    CHECK(scheduler.progress().bytes_transferred == 5);
}

void testSchedulerResumeAndPause() {
    SharaConfig config = schedulerConfig(1, 5);
    SharaSegment completed{};
    completed.index = 0;
    completed.start = 0;
    completed.end = 4;
    completed.state = SHARA_SEGMENT_COMPLETED;
    completed.crc32 = 0x55;
    completed.attempts = 0;

    SharaSegment pending{};
    pending.index = 1;
    pending.start = 5;
    pending.end = 9;
    pending.state = SHARA_SEGMENT_PENDING;

    std::vector<SharaSegment> existing{completed, pending};
    int64_t now = 0;
    shara::Scheduler scheduler(10, config, existing.data(), existing.size(), [&now] { return now; });

    const SharaProgress initial = scheduler.progress();
    CHECK(initial.bytes_transferred == 5);
    CHECK(initial.completed_segments == 1);
    CHECK(initial.total_segments == 2);

    SharaSegment segment{};
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(segment.index == 1);
    scheduler.pause();
    CHECK(scheduler.nextSegment(&segment) == 0);
    scheduler.resume();
    CHECK(scheduler.completeSegment(1, 0x66, true) == 1);
    CHECK(scheduler.isDone());
    CHECK(scheduler.progress().bytes_transferred == 10);
}

void testSchedulerExhausted() {
    int64_t now = 0;
    const SharaConfig config = schedulerConfig(1, 5);
    shara::Scheduler scheduler(5, config, nullptr, 0, [&now] { return now; });

    SharaSegment segment{};
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(scheduler.failSegment(0) == 1);
    now += 101;
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(scheduler.failSegment(0) == 1);
    now += 201;
    CHECK(scheduler.nextSegment(&segment) == 1);
    CHECK(scheduler.failSegment(0) == 0);
    CHECK(scheduler.isDone());
    CHECK(scheduler.progress().status == SHARA_STATUS_FAILED);
}

void testCApiScheduler() {
    SharaConfig config = schedulerConfig(2, 4);
    SharaScheduler* scheduler = shara_scheduler_create(8, &config, nullptr, 0);
    CHECK(scheduler != nullptr);
    CHECK(shara_scheduler_segment_count(scheduler) == 2);

    SharaSegment segment{};
    CHECK(shara_scheduler_next_segment(scheduler, &segment) == 1);
    CHECK(shara_scheduler_complete_segment(scheduler, segment.index, 0x1234, 1) == 1);
    CHECK(shara_scheduler_next_segment(scheduler, &segment) == 1);
    CHECK(shara_scheduler_complete_segment(scheduler, segment.index, 0x5678, 1) == 1);
    CHECK(shara_scheduler_is_done(scheduler) == 1);

    shara_scheduler_set_sha256(scheduler, "deadbeef");
    const SharaProgress progress = shara_scheduler_progress(scheduler);
    CHECK(progress.bytes_transferred == 8);
    CHECK(progress.completed_segments == 2);
    CHECK(std::string(progress.sha256_hex) == "deadbeef");
    shara_scheduler_destroy(scheduler);
}

}

int main() {
    testAutoTune();
    testPlanning();
    testChecksums();
    testSchedulerOutOfOrder();
    testSchedulerRetryAndCorruption();
    testSchedulerResumeAndPause();
    testSchedulerExhausted();
    testCApiScheduler();

    if (g_failures == 0) {
        std::printf("shara_core_tests: all checks passed\n");
        return 0;
    }
    std::fprintf(stderr, "shara_core_tests: %d failure(s)\n", g_failures);
    return 1;
}
