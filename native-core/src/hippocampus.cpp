#include "forge/hippocampus.hpp"

#if defined(__aarch64__) || defined(__ARM_NEON)
#include <arm_neon.h>
#endif

namespace forge {

uint32_t NeonSimhashScanner::hamming_distance(std::span<const uint8_t> a,
                                              std::span<const uint8_t> b) noexcept {
    if (a.size() < 32 || b.size() < 32) {
        return 256u;
    }

#if defined(__aarch64__) || defined(__ARM_NEON)
    uint8x16_t va0 = vld1q_u8(a.data());
    uint8x16_t vb0 = vld1q_u8(b.data());
    uint8x16_t va1 = vld1q_u8(a.data() + 16);
    uint8x16_t vb1 = vld1q_u8(b.data() + 16);

    uint8x16_t c0 = vcntq_u8(veorq_u8(va0, vb0));
    uint8x16_t c1 = vcntq_u8(veorq_u8(va1, vb1));
    uint8x16_t sum = vaddq_u8(c0, c1);
    return static_cast<uint32_t>(vaddlvq_u8(sum));
#else
    uint32_t dist = 0;
    for (size_t i = 0; i < 32; ++i) {
        uint8_t x = static_cast<uint8_t>(a[i] ^ b[i]);
        while (x != 0) {
            dist += static_cast<uint32_t>(x & 1u);
            x = static_cast<uint8_t>(x >> 1u);
        }
    }
    return dist;
#endif
}

} // namespace forge
