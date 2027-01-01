#ifndef SHARA_SCHEDULER_H
#define SHARA_SCHEDULER_H

#include "shara_types.h"

#include <cstdint>
#include <functional>
#include <mutex>
#include <string>
#include <vector>

namespace shara {

class Scheduler {
public:
    using Clock = std::function<int64_t()>;

    Scheduler(uint64_t total_bytes,
              const SharaConfig& config,
              const SharaSegment* existing_segments = nullptr,
              size_t existing_count = 0,
              Clock clock = defaultClock);

    int nextSegment(SharaSegment* out_segment);
    int completeSegment(uint32_t index, uint32_t crc32, bool checksum_valid);
    int failSegment(uint32_t index);

    void pause();
    void resume();
    void cancel();
    void setSha256(const std::string& hex);

    bool isDone() const;
    SharaProgress progress() const;
    size_t segmentCount() const;
    int getSegment(size_t index, SharaSegment* out_segment) const;

private:
    struct InternalSegment {
        SharaSegment public_segment{};
        int64_t retry_at_ms = 0;
    };

    static int64_t defaultClock();
    static uint64_t lengthOf(const SharaSegment& segment);
    static uint32_t retryDelayMs(uint32_t attempts);
    void refreshTerminalStateLocked();
    bool allCompletedLocked() const;

    mutable std::mutex mutex_;
    uint64_t total_bytes_ = 0;
    SharaConfig config_{};
    std::vector<InternalSegment> segments_;
    uint64_t bytes_transferred_ = 0;
    uint32_t active_streams_ = 0;
    uint32_t completed_segments_ = 0;
    SharaTransferStatus status_ = SHARA_STATUS_IDLE;
    int64_t started_at_ms_ = -1;
    int64_t finished_at_ms_ = -1;
    std::string sha256_hex_;
    Clock clock_;
};

}

#endif
