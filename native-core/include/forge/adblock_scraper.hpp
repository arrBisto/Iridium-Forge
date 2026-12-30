#ifndef IRIDIUM_FORGE_ADBLOCK_SCRAPER_HPP
#define IRIDIUM_FORGE_ADBLOCK_SCRAPER_HPP

#include <stddef.h>
#include <stdint.h>
#include <string_view>

namespace forge {

class AdBlockMatcher final {
public:
    static bool should_block_host(std::string_view host) noexcept;
};

} // namespace forge

#endif
