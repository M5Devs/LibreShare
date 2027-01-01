#include "scheduler.h"

#include <algorithm>
#include <chrono>
#include <cstring>

namespace shara {
namespace {

uint64_t clampChunk(uint64_t chunk) {
    if (chunk == 0) return SHARA_MIN_CHUNK_BYTES;
    return std::min<uint64_t>(chunk, static_cast<uint64_t>(SHARA_MAX_CHUNK_BYTES));
}

}

Scheduler::Scheduler(uint64_t total_bytes,
                     const SharaConfig& config,
                     const SharaSegment* existing_segments,
                     size_t existing_count,
                     Clock clock)
    : total_bytes_(total_bytes), config_(config), clock_(std::move(clock)) {
    config_.concurrency = std::max<uint32_t>(
        SHARA_MIN_CONCURRENCY,
        std::min<uint32_t>(config_.concurrency, SHARA_MAX_CONCURRENCY)
    );
    config_.chunk_size_bytes = clampChunk(config_.chunk_size_bytes);

    const uint64_t chunk = config_.chunk_size_bytes;
    if (total_bytes_ > 0 && chunk > 0) {
        uint64_t start = 0;
        uint32_t index = 0;
        while (start < total_bytes_) {
            const uint64_t remaining = total_bytes_ - start;
            const uint64_t length = std::min(chunk, remaining);
            InternalSegment segment;
            segment.public_segment.index = index++;
            segment.public_segment.start = start;
            segment.public_segment.end = start + length - 1;
            segment.public_segment.state = SHARA_SEGMENT_PENDING;
            segment.public_segment.crc32 = 0;
            segment.public_segment.attempts = 0;
            segments_.push_back(segment);
            start += length;
        }
    }

    if (existing_segments != nullptr) {
        for (size_t i = 0; i < existing_count; ++i) {
            const SharaSegment& source = existing_segments[i];
            if (source.index >= segments_.size()) continue;
            InternalSegment& target = segments_[source.index];
            target.public_segment.crc32 = source.crc32;
            target.public_segment.attempts = source.attempts;
            switch (source.state) {
                case SHARA_SEGMENT_COMPLETED:
                    target.public_segment.state = SHARA_SEGMENT_COMPLETED;
                    bytes_transferred_ += lengthOf(target.public_segment);
                    ++completed_segments_;
                    break;
                case SHARA_SEGMENT_FAILED:
                    target.public_segment.state =
                        source.attempts >= SHARA_MAX_ATTEMPTS
                            ? SHARA_SEGMENT_FAILED
                            : SHARA_SEGMENT_PENDING;
                    break;
                case SHARA_SEGMENT_ACTIVE:
                case SHARA_SEGMENT_PENDING:
                default:
                    target.public_segment.state = SHARA_SEGMENT_PENDING;
                    break;
            }
        }
    }

    if (segments_.empty() || allCompletedLocked()) {
        status_ = SHARA_STATUS_COMPLETED;
        finished_at_ms_ = clock_();
    } else {
        status_ = SHARA_STATUS_IDLE;
    }
}

int64_t Scheduler::defaultClock() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()
    ).count();
}

uint64_t Scheduler::lengthOf(const SharaSegment& segment) {
    return segment.end >= segment.start ? segment.end - segment.start + 1 : 0;
}

uint32_t Scheduler::retryDelayMs(uint32_t attempts) {
    const uint32_t shift = attempts > 0 ? std::min<uint32_t>(attempts - 1, 4) : 0;
    return 100U << shift;
}

bool Scheduler::allCompletedLocked() const {
    return std::all_of(segments_.begin(), segments_.end(), [](const InternalSegment& segment) {
        return segment.public_segment.state == SHARA_SEGMENT_COMPLETED;
    });
}

void Scheduler::refreshTerminalStateLocked() {
    if (status_ == SHARA_STATUS_CANCELLED) return;
    if (allCompletedLocked()) {
        status_ = SHARA_STATUS_COMPLETED;
        if (finished_at_ms_ < 0) finished_at_ms_ = clock_();
        return;
    }
    if (active_streams_ == 0) {
        const bool has_pending = std::any_of(
            segments_.begin(), segments_.end(),
            [](const InternalSegment& segment) {
                return segment.public_segment.state == SHARA_SEGMENT_PENDING;
            }
        );
        if (!has_pending) {
            status_ = SHARA_STATUS_FAILED;
            if (finished_at_ms_ < 0) finished_at_ms_ = clock_();
        }
    }
}

int Scheduler::nextSegment(SharaSegment* out_segment) {
    if (out_segment == nullptr) return -1;
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_CANCELLED ||
        status_ == SHARA_STATUS_COMPLETED ||
        status_ == SHARA_STATUS_FAILED) {
        return -1;
    }
    if (status_ == SHARA_STATUS_PAUSED) return 0;
    if (active_streams_ >= config_.concurrency) return 0;

    const int64_t now = clock_();
    for (InternalSegment& segment : segments_) {
        if (segment.public_segment.state != SHARA_SEGMENT_PENDING) continue;
        if (segment.retry_at_ms > now) continue;
        segment.public_segment.state = SHARA_SEGMENT_ACTIVE;
        ++active_streams_;
        if (started_at_ms_ < 0) started_at_ms_ = now;
        status_ = SHARA_STATUS_RUNNING;
        *out_segment = segment.public_segment;
        return 1;
    }

    if (active_streams_ == 0) {
        refreshTerminalStateLocked();
        return status_ == SHARA_STATUS_RUNNING || status_ == SHARA_STATUS_IDLE ? 0 : -1;
    }
    return 0;
}

int Scheduler::completeSegment(uint32_t index, uint32_t crc32, bool checksum_valid) {
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_CANCELLED) return 0;
    if (index >= segments_.size()) return 0;
    InternalSegment& segment = segments_[index];
    if (segment.public_segment.state != SHARA_SEGMENT_ACTIVE) return 0;

    if (!checksum_valid) {
        --active_streams_;
        ++segment.public_segment.attempts;
        if (segment.public_segment.attempts >= SHARA_MAX_ATTEMPTS) {
            segment.public_segment.state = SHARA_SEGMENT_FAILED;
            refreshTerminalStateLocked();
            return 0;
        }
        segment.public_segment.state = SHARA_SEGMENT_PENDING;
        segment.retry_at_ms = clock_() + retryDelayMs(segment.public_segment.attempts);
        status_ = SHARA_STATUS_RUNNING;
        return 0;
    }

    segment.public_segment.state = SHARA_SEGMENT_COMPLETED;
    segment.public_segment.crc32 = crc32;
    --active_streams_;
    bytes_transferred_ += lengthOf(segment.public_segment);
    ++completed_segments_;
    refreshTerminalStateLocked();
    if (status_ == SHARA_STATUS_IDLE) status_ = SHARA_STATUS_RUNNING;
    return 1;
}

int Scheduler::failSegment(uint32_t index) {
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_CANCELLED) return 0;
    if (index >= segments_.size()) return 0;
    InternalSegment& segment = segments_[index];
    if (segment.public_segment.state != SHARA_SEGMENT_ACTIVE) return 0;

    --active_streams_;
    ++segment.public_segment.attempts;
    if (segment.public_segment.attempts >= SHARA_MAX_ATTEMPTS) {
        segment.public_segment.state = SHARA_SEGMENT_FAILED;
        refreshTerminalStateLocked();
        return 0;
    }
    segment.public_segment.state = SHARA_SEGMENT_PENDING;
    segment.retry_at_ms = clock_() + retryDelayMs(segment.public_segment.attempts);
    status_ = SHARA_STATUS_RUNNING;
    return 1;
}

void Scheduler::pause() {
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_RUNNING || status_ == SHARA_STATUS_IDLE) {
        status_ = SHARA_STATUS_PAUSED;
    }
}

void Scheduler::resume() {
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_PAUSED) status_ = SHARA_STATUS_RUNNING;
}

void Scheduler::cancel() {
    std::lock_guard<std::mutex> guard(mutex_);
    status_ = SHARA_STATUS_CANCELLED;
    finished_at_ms_ = clock_();
}

void Scheduler::setSha256(const std::string& hex) {
    std::lock_guard<std::mutex> guard(mutex_);
    sha256_hex_ = hex.substr(0, SHARA_SHA256_HEX_SIZE - 1);
}

bool Scheduler::isDone() const {
    std::lock_guard<std::mutex> guard(mutex_);
    if (status_ == SHARA_STATUS_CANCELLED ||
        status_ == SHARA_STATUS_COMPLETED ||
        status_ == SHARA_STATUS_FAILED) {
        return true;
    }
    if (segments_.empty()) return true;
    if (allCompletedLocked()) return true;
    if (active_streams_ == 0) {
        return std::none_of(
            segments_.begin(), segments_.end(),
            [](const InternalSegment& segment) {
                return segment.public_segment.state == SHARA_SEGMENT_PENDING;
            }
        );
    }
    return false;
}

SharaProgress Scheduler::progress() const {
    std::lock_guard<std::mutex> guard(mutex_);
    SharaProgress result{};
    result.bytes_transferred = bytes_transferred_;
    result.total_bytes = total_bytes_;
    result.active_streams = active_streams_;
    result.completed_segments = completed_segments_;
    result.total_segments = static_cast<uint32_t>(segments_.size());
    result.status = status_;
    std::strncpy(result.sha256_hex, sha256_hex_.c_str(), sizeof(result.sha256_hex) - 1);
    result.sha256_hex[sizeof(result.sha256_hex) - 1] = '\0';

    if (started_at_ms_ >= 0) {
        const int64_t end = finished_at_ms_ >= 0 ? finished_at_ms_ : clock_();
        const uint64_t elapsed_ms = static_cast<uint64_t>(std::max<int64_t>(end - started_at_ms_, 1));
        const double elapsed_seconds = static_cast<double>(elapsed_ms) / 1000.0;
        result.speed_bytes_per_sec = static_cast<uint64_t>(
            static_cast<double>(bytes_transferred_) / elapsed_seconds
        );
        if (bytes_transferred_ < total_bytes_ && result.speed_bytes_per_sec > 0) {
            const uint64_t remaining = total_bytes_ - bytes_transferred_;
            result.eta_seconds = remaining / result.speed_bytes_per_sec;
        }
    }
    return result;
}

size_t Scheduler::segmentCount() const {
    std::lock_guard<std::mutex> guard(mutex_);
    return segments_.size();
}

int Scheduler::getSegment(size_t index, SharaSegment* out_segment) const {
    if (out_segment == nullptr) return 0;
    std::lock_guard<std::mutex> guard(mutex_);
    if (index >= segments_.size()) return 0;
    *out_segment = segments_[index].public_segment;
    return 1;
}

}
