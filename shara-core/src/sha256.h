#ifndef SHARA_SHA256_H
#define SHARA_SHA256_H

#include <stddef.h>
#include <stdint.h>

#include <array>
#include <string>

namespace shara {

class Sha256 {
public:
    Sha256();
    void update(const uint8_t* data, size_t length);
    void update(const void* data, size_t length);
    std::string finalHex();
    static std::string hex(const uint8_t* data, size_t length);

private:
    void transform(const uint8_t block[64]);
    void finish();

    std::array<uint32_t, 8> state_{};
    std::array<uint8_t, 64> buffer_{};
    size_t buffer_length_ = 0;
    uint64_t bit_length_ = 0;
    bool finished_ = false;
};

}

#endif
