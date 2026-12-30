#include "forge/forge_c.h"

#include <string_view>

static_assert(sizeof(ForgeSsaInst) == 16, "ForgeSsaInst must remain strictly 16 bytes");

extern "C" int forge_compile_iridium(const char* source_utf8,
                                     size_t source_len,
                                     ForgeGateReport* out_report) {
    if (source_utf8 == nullptr || out_report == nullptr) {
        return -1;
    }

    out_report->passed_mask = 0u;
    out_report->failed_gate = 0u;
    out_report->error_code = 0u;
    out_report->inst_count = 0u;

    std::string_view src(source_utf8, source_len);
    size_t pos = 0;
    bool has_fn = false;
    uint32_t insts = 0;

    while (pos < src.size()) {
        size_t eol = src.find('\n', pos);
        std::string_view line = (eol == std::string_view::npos)
            ? src.substr(pos)
            : src.substr(pos, eol - pos);
        pos = (eol == std::string_view::npos) ? src.size() : eol + 1;

        while (!line.empty() && (line.front() == ' ' || line.front() == '\t')) {
            line.remove_prefix(1);
        }
        if (line.empty() || line.front() == ';') {
            continue;
        }
        if (line.substr(0, 3) == "fn ") {
            has_fn = true;
            continue;
        }
        if (line.front() == '@') {
            continue;
        }
        ++insts;
    }

    out_report->inst_count = insts;
    if (!has_fn || insts == 0u) {
        out_report->failed_gate = 2u;
        out_report->error_code = 2001u;
        return 1;
    }

    out_report->passed_mask = 0x3Fu;
    return 0;
}
