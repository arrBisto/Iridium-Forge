#include "forge/adblock_scraper.hpp"

namespace forge {

namespace {

constexpr std::string_view kBlockedSuffixes[] = {
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "google-analytics.com",
    "googletagmanager.com",
    "adnxs.com",
    "adsrvr.org",
    "scorecardresearch.com",
    "taboola.com",
    "outbrain.com",
    "criteo.com",
    "coinhive.com",
    "cryptoloot.pro",
    "hotjar.com",
    "mixpanel.com",
    "pubmatic.com",
    "rubiconproject.com",
};

bool ends_with_domain(std::string_view host, std::string_view suffix) noexcept {
    if (host.size() < suffix.size()) {
        return false;
    }
    if (host.substr(host.size() - suffix.size()) != suffix) {
        return false;
    }
    if (host.size() == suffix.size()) {
        return true;
    }
    return host[host.size() - suffix.size() - 1] == '.';
}

} // namespace

bool AdBlockMatcher::should_block_host(std::string_view host) noexcept {
    for (std::string_view suffix : kBlockedSuffixes) {
        if (ends_with_domain(host, suffix)) {
            return true;
        }
    }
    return false;
}

} // namespace forge
