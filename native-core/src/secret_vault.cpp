#include "forge/secret_vault.hpp"

#include <cstring>

namespace forge {

bool BlindSecretVault::is_blind_handle(std::string_view token) noexcept {
    constexpr std::string_view kPrefix = "@sec:";
    return token.size() > kPrefix.size() && token.substr(0, kPrefix.size()) == kPrefix;
}

void BlindSecretVault::zeroize_buffer(uint8_t* ptr, size_t len) noexcept {
    if (ptr == nullptr || len == 0) {
        return;
    }
    volatile uint8_t* vptr = ptr;
    while (len-- > 0) {
        *vptr++ = 0;
    }
}

} // namespace forge
