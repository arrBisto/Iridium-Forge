#ifndef IRIDIUM_FORGE_VOICE_ENGINE_HPP
#define IRIDIUM_FORGE_VOICE_ENGINE_HPP

#include <string_view>

namespace forge {

class KokoroVoiceEngine final {
public:
    enum class VoiceId {
        AfBella = 0,
        AfNicole = 1,
        AfNova = 2,
        AfSarah = 3,
    };

    KokoroVoiceEngine() noexcept : active_(VoiceId::AfNova) {}
    int select_voice(std::string_view voice_name) noexcept;
    VoiceId active_voice() const noexcept { return active_; }

private:
    VoiceId active_;
};

} // namespace forge

#endif
