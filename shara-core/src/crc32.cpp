#include "crc32.h"

#include <array>

namespace shara {
namespace {

constexpr std::array<uint32_t, 256> makeTable() {
    std::array<uint32_t, 256> table{};
    for (uint32_t i = 0; i < 256; ++i) {
        uint32_t value = i;
        for (int bit = 0; bit < 8; ++bit) {
            value = (value & 1U) ? (0xEDB88320U ^ (value >> 1U)) : (value >> 1U);
        }
        table[i] = value;
    }
    return table;
}

constexpr auto kTable = makeTable();

}

uint32_t crc32Update(uint32_t crc, const uint8_t* data, size_t length) {
    uint32_t value = crc ^ 0xFFFFFFFFU;
    for (size_t i = 0; i < length; ++i) {
        value = kTable[(value ^ data[i]) & 0xFFU] ^ (value >> 8U);
    }
    return value ^ 0xFFFFFFFFU;
}

uint32_t crc32(const uint8_t* data, size_t length) {
    return crc32Update(0U, data, length);
}

}
