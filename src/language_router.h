#pragma once
#include <string>
#include <string_view>

namespace sl {

struct ScriptCounts {
    int han = 0;
    int kana = 0;
    int hangul = 0;
    int latin = 0;
    int cyrillic = 0;
    int total() const { return han + kana + hangul + latin + cyrillic; }
};

ScriptCounts count_scripts(std::string_view utf8);
bool needs_translation(std::string_view utf8, std::string_view source_lang, std::string_view target_lang);
bool looks_like(std::string_view utf8, std::string_view lang_code);

} // namespace sl
