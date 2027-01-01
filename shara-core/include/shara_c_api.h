#ifndef SHARA_C_API_H
#define SHARA_C_API_H

#include "shara_types.h"

#ifdef __cplusplus
extern "C" {
#endif

const char* shara_version_string(void);
SharaConfig shara_default_config(void);

/* Resolves AUTO/ECO/BALANCED/TURBO or clamps CUSTOM values. Returns 1 on success. */
int shara_auto_tune(const SharaDeviceProfile* profile,
                    SharaPreset preset,
                    const SharaConfig* custom,
                    SharaConfig* out_config);

/* Returns the number of segments. With out=NULL or insufficient capacity the
 * required count is returned without writing past capacity. */
size_t shara_plan_segments(uint64_t total_bytes,
                           uint64_t chunk_size_bytes,
                           SharaSegment* out_segments,
                           size_t capacity);

uint32_t shara_crc32(const uint8_t* data, size_t length);
uint32_t shara_crc32_update(uint32_t crc, const uint8_t* data, size_t length);
void shara_sha256_hex(const uint8_t* data, size_t length, char out_hex[SHARA_SHA256_HEX_SIZE]);

typedef struct SharaSha256Context SharaSha256Context;
SharaSha256Context* shara_sha256_create(void);
void shara_sha256_update(SharaSha256Context* context, const uint8_t* data, size_t length);
void shara_sha256_final_hex(SharaSha256Context* context, char out_hex[SHARA_SHA256_HEX_SIZE]);
void shara_sha256_destroy(SharaSha256Context* context);

typedef struct SharaScheduler SharaScheduler;

SharaScheduler* shara_scheduler_create(uint64_t total_bytes,
                                       const SharaConfig* config,
                                       const SharaSegment* existing_segments,
                                       size_t existing_count);
void shara_scheduler_destroy(SharaScheduler* scheduler);

size_t shara_scheduler_segment_count(const SharaScheduler* scheduler);
int shara_scheduler_get_segment(const SharaScheduler* scheduler,
                                size_t index,
                                SharaSegment* out_segment);

/* Returns 1 when a segment was assigned, 0 when work exists but none is ready
 * (active streams or retry backoff), and -1 when the transfer is finished. */
int shara_scheduler_next_segment(SharaScheduler* scheduler, SharaSegment* out_segment);

/* A false checksum_valid schedules a retry instead of completing the segment. */
int shara_scheduler_complete_segment(SharaScheduler* scheduler,
                                     uint32_t index,
                                     uint32_t crc32,
                                     uint8_t checksum_valid);

/* Returns 1 when a retry was scheduled, 0 when the segment is permanently failed. */
int shara_scheduler_fail_segment(SharaScheduler* scheduler, uint32_t index);

void shara_scheduler_pause(SharaScheduler* scheduler);
void shara_scheduler_resume(SharaScheduler* scheduler);
void shara_scheduler_cancel(SharaScheduler* scheduler);
int shara_scheduler_is_done(const SharaScheduler* scheduler);
SharaProgress shara_scheduler_progress(const SharaScheduler* scheduler);
void shara_scheduler_set_sha256(SharaScheduler* scheduler, const char* sha256_hex);

#ifdef __cplusplus
}
#endif

#endif
