#include "language_router.h"
#include "utf8.h"
#include <unordered_set>

namespace sl {

static const std::unordered_set<char32_t>& simplified_only_chars() {
    static const std::unordered_set<char32_t> kSet = [] {
        std::string s =
            "\xE8\xBF\x99\xE4\xBB\xAC\xE6\x97\xB6\xE8\xAF\xB4\xE8\xA7\x81\xE4\xB8\x9C\xE8\xBD\xA6"
            "\xE9\x97\xA8\xE7\xA5\xA8\xE4\xB9\xA6\xE4\xB9\xB0\xE5\x8D\x96\xE8\xAF\xBB\xE8\xAF\xAD"
            "\xE6\xB1\x89\xE9\x87\x8C\xE4\xB8\xBA\xE5\xAF\xB9\xE5\x8F\x91\xE9\x99\x85\xE6\xA0\xB7"
            "\xE7\x82\xB9\xE5\x84\xBF\xE5\xA4\xB4\xE9\x95\xBF\xE9\x97\xAE\xE7\xBD\x91\xE8\xBD\xAF"
            "\xE6\x9D\x83\xE5\xBA\x94\xE8\xAF\xA5\xE8\xAE\xA9\xE4\xBB\x8E\xE7\x88\xB1\xE8\xAE\xA4"
            "\xE8\xAF\x86\xE8\xAE\xB0\xE8\xAF\x95\xE8\xB0\x81\xE4\xB9\x88\xE4\xBB\x80\xE6\xB2\xA1"
            "\xE8\xBF\x98\xE8\xBF\x9B\xE8\xBF\x9C\xE8\xBF\x9E\xE8\xBF\x90\xE8\xBE\xBE\xE8\xBE\xB9"
            "\xE5\x8F\x98\xE5\x8D\x95\xE5\x85\xB3\xE7\x94\xB5\xE4\xBA\xBF\xE8\x90\xA5\xE5\x85\xBB"
            "\xE7\xBA\xA7\xE8\xB4\xA8\xE5\x8A\xA8\xE5\x91\x98\xE5\x8A\xA1\xE5\xA4\x84\xE5\xA4\x87"
            "\xE8\xAE\xBE\xE5\xBC\x80";
        std::unordered_set<char32_t> set;
        size_t pos = 0;
        while (pos < s.size()) set.insert(next_utf8_cp(s, pos));
        return set;
    }();
    return kSet;
}

static bool is_latin_lang(std::string_view lang) {
    return lang == "en" || lang == "fr" || lang == "de" || lang == "es" ||
           lang == "pt" || lang == "it" || lang == "nl";
}

ScriptCounts count_scripts(std::string_view utf8) {
    ScriptCounts c;
    size_t pos = 0;
    while (pos < utf8.size()) {
        char32_t cp = next_utf8_cp(utf8, pos);
        if ((cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0x3400 && cp <= 0x4DBF)) c.han++;
        else if (cp >= 0x3040 && cp <= 0x30FF) c.kana++;
        else if ((cp >= 0xAC00 && cp <= 0xD7AF) || (cp >= 0x1100 && cp <= 0x11FF)) c.hangul++;
        else if ((cp >= 0x41 && cp <= 0x5A) || (cp >= 0x61 && cp <= 0x7A) || (cp >= 0xC0 && cp <= 0x024F)) c.latin++;
        else if (cp >= 0x0400 && cp <= 0x04FF) c.cyrillic++;
    }
    return c;
}

bool looks_like(std::string_view utf8, std::string_view lang) {
    auto c = count_scripts(utf8);
    int total = c.total();
    if (total == 0) return false;
    if (lang == "ja") return c.kana >= 1;
    if (lang == "ko") return c.hangul >= 1;
    if (lang == "ru") return c.cyrillic >= 2;
    if (lang == "zh") return c.kana == 0 && c.hangul == 0 && c.cyrillic == 0 && c.han > 0 && c.han * 2 >= c.latin;
    if (is_latin_lang(lang)) return c.han == 0 && c.kana == 0 && c.hangul == 0 && c.cyrillic == 0 && c.latin >= total / 2;
    return false;
}

bool needs_translation(std::string_view utf8, std::string_view src, std::string_view dst) {
    if (trim_utf8(utf8).empty()) return false;
    auto c = count_scripts(utf8);
    if (c.total() == 0) return false;

    if (src != "auto" && src != dst && is_latin_lang(src) && is_latin_lang(dst)) {
        return c.latin >= 2;
    }

    if (src == "ja" && dst == "zh") {
        if (c.kana == 0 && c.han == 0) return false;
        if (c.kana >= 1) return true;
        const auto& simp = simplified_only_chars();
        size_t pos = 0;
        while (pos < utf8.size()) {
            if (simp.count(next_utf8_cp(utf8, pos))) return false;
        }
        return true;
    }
    if (src == "zh" && dst == "ja") {
        return c.han >= 1 && c.kana == 0;
    }

    if (dst == "zh") {
        if (c.kana >= 1 || c.hangul >= 1 || c.cyrillic >= 2) return true;
        if (c.latin < 2) return false;
        if (c.han > 0 && c.latin <= c.han * 2) return false;
        return true;
    }
    if (dst == "en") return c.han >= 1 || c.kana >= 1 || c.hangul >= 1 || c.cyrillic >= 2;
    if (dst == "ja") return c.kana == 0 && (c.han >= 1 || c.hangul >= 1 || c.latin >= 2 || c.cyrillic >= 2);
    if (dst == "ko") return c.hangul == 0 && (c.han >= 1 || c.kana >= 1 || c.latin >= 2 || c.cyrillic >= 2);
    if (dst == "ru") return c.cyrillic == 0 && (c.han >= 1 || c.kana >= 1 || c.hangul >= 1 || c.latin >= 2);
    return !looks_like(utf8, dst);
}

} // namespace sl
