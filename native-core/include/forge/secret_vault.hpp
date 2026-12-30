#ifndef IRIDIUM_FORGE_SECRET_VAULT_HPP
#define IRIDIUM_FORGE_SECRET_VAULT_HPP

#include <stddef.h>
#include <stdint.h>
#include <string_view>

namespace forge {

class BlindSecretVault final {
public:
    static bool is_blind_handle(std::string_view token) noexcept;
    static void zeroize_buffer(uint8_t* ptr, size_t len) noexcept;
};

} // namespace forge

#endif
