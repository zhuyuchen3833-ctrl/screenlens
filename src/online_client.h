#pragma once
#include "config.h"
#include <functional>
#include <string>
#include <vector>

namespace sl {

// Calls OpenAI-compatible /chat/completions with SSE streaming via native WinHTTP (zero OpenSSL).
// Invokes on_element(index, translated_text) immediately as each JSON array item finishes streaming.
bool translate_online_streaming(
    const AppConfig& cfg,
    const std::vector<std::string>& blocks,
    const std::string& source_lang,
    const std::string& target_lang,
    std::function<void(int index, const std::string& translated)> on_element,
    std::function<bool()> is_cancelled,
    std::vector<std::string>& out_results,
    std::string& out_error);

} // namespace sl
