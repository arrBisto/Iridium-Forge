#ifndef IRIDIUM_FORGE_HIPPOCAMPUS_HPP
#define IRIDIUM_FORGE_HIPPOCAMPUS_HPP

#include <stddef.h>
#include <stdint.h>
#include <span>

namespace forge {

struct SimHash256 {
    uint8_t bytes[32];
};

class NeonSimhashScanner final {
public:
    static uint32_t hamming_distance(std::span<const uint8_t> a,
                                     std::span<const uint8_t> b) noexcept;
};

} // namespace forge

#endif
