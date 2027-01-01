#ifndef SHARA_TYPES_H
#define SHARA_TYPES_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define SHARA_SHA256_HEX_SIZE 65
#define SHARA_MAX_CONCURRENCY 16
#define SHARA_MIN_CONCURRENCY 1
#define SHARA_MIN_CHUNK_BYTES (1ULL * 1024ULL * 1024ULL)
#define SHARA_MAX_CHUNK_BYTES (32ULL * 1024ULL * 1024ULL)
#define SHARA_MIN_BUFFER_BYTES (16ULL * 1024ULL)
#define SHARA_MAX_BUFFER_BYTES (4ULL * 1024ULL * 1024ULL)
#define SHARA_MAX_ATTEMPTS 3

typedef enum SharaPreset {
    SHARA_PRESET_AUTO = 0,
    SHARA_PRESET_ECO = 1,
    SHARA_PRESET_BALANCED = 2,
    SHARA_PRESET_TURBO = 3,
    SHARA_PRESET_CUSTOM = 4
} SharaPreset;

typedef enum SharaSegmentState {
    SHARA_SEGMENT_PENDING = 0,
    SHARA_SEGMENT_ACTIVE = 1,
    SHARA_SEGMENT_COMPLETED = 2,
    SHARA_SEGMENT_FAILED = 3
} SharaSegmentState;

typedef enum SharaTransferStatus {
    SHARA_STATUS_IDLE = 0,
    SHARA_STATUS_RUNNING = 1,
    SHARA_STATUS_PAUSED = 2,
    SHARA_STATUS_COMPLETED = 3,
    SHARA_STATUS_FAILED = 4,
    SHARA_STATUS_CANCELLED = 5
} SharaTransferStatus;

typedef struct SharaDeviceProfile {
    uint32_t cpu_cores;
    uint64_t total_ram_bytes;
    uint8_t is_64bit;
    uint8_t is_low_ram;
    uint32_t api_level;
} SharaDeviceProfile;

typedef struct SharaConfig {
    SharaPreset preset;
    uint32_t concurrency;
    uint64_t chunk_size_bytes;
    uint64_t buffer_size_bytes;
    uint8_t verify_checksums;
} SharaConfig;

typedef struct SharaSegment {
    uint32_t index;
    uint64_t start;
    uint64_t end;
    SharaSegmentState state;
    uint32_t crc32;
    uint32_t attempts;
} SharaSegment;

typedef struct SharaProgress {
    uint64_t bytes_transferred;
    uint64_t total_bytes;
    uint64_t speed_bytes_per_sec;
    uint64_t eta_seconds;
    uint32_t active_streams;
    uint32_t completed_segments;
    uint32_t total_segments;
    SharaTransferStatus status;
    char sha256_hex[SHARA_SHA256_HEX_SIZE];
} SharaProgress;

#ifdef __cplusplus
}
#endif

#endif
