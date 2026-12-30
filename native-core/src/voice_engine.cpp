#include "forge/voice_engine.hpp"

namespace forge {

int KokoroVoiceEngine::select_voice(std::string_view voice_name) noexcept {
    if (voice_name == "af_bella") {
        active_ = VoiceId::AfBella;
        return 0;
    }
    if (voice_name == "af_nicole") {
        active_ = VoiceId::AfNicole;
        return 0;
    }
    if (voice_name == "af_nova") {
        active_ = VoiceId::AfNova;
        return 0;
    }
    if (voice_name == "af_sarah") {
        active_ = VoiceId::AfSarah;
        return 0;
    }
    return -1;
}

} // namespace forge
