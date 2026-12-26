#include "win_ocr.h"
#include "utf8.h"

#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Globalization.h>
#include <winrt/Windows.Graphics.Imaging.h>
#include <winrt/Windows.Media.Ocr.h>
#include <winrt/Windows.Storage.Streams.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace sl {

using winrt::Windows::Globalization::Language;
using winrt::Windows::Graphics::Imaging::BitmapAlphaMode;
using winrt::Windows::Graphics::Imaging::BitmapPixelFormat;
using winrt::Windows::Graphics::Imaging::SoftwareBitmap;
using winrt::Windows::Media::Ocr::OcrEngine;
using winrt::Windows::Storage::Streams::DataWriter;

std::vector<OcrLangInfo> list_installed_ocr_languages() {
    std::vector<OcrLangInfo> out;
    try {
        for (const auto& lang : OcrEngine::AvailableRecognizerLanguages()) {
            out.push_back({wide_to_utf8(lang.LanguageTag().c_str()),
                           wide_to_utf8(lang.DisplayName().c_str())});
        }
    } catch (...) {
    }
    return out;
}

static OcrEngine pick_engine(const std::string& hint, std::string& used_lang) {
    std::vector<std::wstring> candidates;
    if (hint == "ja") {
        candidates = {L"ja-JP", L"ja"};
    } else if (hint == "zh") {
        candidates = {L"zh-Hans-CN", L"zh-CN", L"zh-Hant-TW", L"zh"};
    } else if (hint == "ko") {
        candidates = {L"ko-KR", L"ko"};
    } else if (hint == "en") {
        candidates = {L"en-US", L"en-GB", L"en"};
    }

    for (const auto& tag : candidates) {
        try {
            Language lang(tag);
            if (OcrEngine::IsLanguageSupported(lang)) {
                auto eng = OcrEngine::TryCreateFromLanguage(lang);
                if (eng) {
                    used_lang = wide_to_utf8(eng.RecognizerLanguage().LanguageTag().c_str());
                    return eng;
                }
            }
        } catch (...) {
        }
    }
    auto fallback = OcrEngine::TryCreateFromUserProfileLanguages();
    if (fallback) {
        used_lang = wide_to_utf8(fallback.RecognizerLanguage().LanguageTag().c_str());
        return fallback;
    }
    auto langs = OcrEngine::AvailableRecognizerLanguages();
    if (langs.Size() > 0) {
        auto eng = OcrEngine::TryCreateFromLanguage(langs.GetAt(0));
        if (eng) {
            used_lang = wide_to_utf8(eng.RecognizerLanguage().LanguageTag().c_str());
            return eng;
        }
    }
    return nullptr;
}

static bool is_cjk_line(const std::string& utf8) {
    size_t pos = 0;
    while (pos < utf8.size()) {
        char32_t cp = next_utf8_cp(utf8, pos);
        if ((cp >= 0x3040 && cp <= 0x30FF) || (cp >= 0x4E00 && cp <= 0x9FFF) ||
            (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0xAC00 && cp <= 0xD7AF)) {
            return true;
        }
    }
    return false;
}

static std::string join_ocr_words(const winrt::Windows::Media::Ocr::OcrLine& line, bool cjk_space_free) {
    std::string out;
    auto words = line.Words();
    for (uint32_t i = 0; i < words.Size(); ++i) {
        std::string w = wide_to_utf8(words.GetAt(i).Text().c_str());
        if (w.empty()) continue;
        if (!out.empty() && !cjk_space_free) {
            out.push_back(' ');
        }
        out += w;
    }
    return out;
}

void merge_ocr_lines_to_blocks(std::vector<OcrBlock>& lines,
                               std::vector<OcrBlock>& out_blocks) {
    out_blocks.clear();
    std::sort(lines.begin(), lines.end(), [](const OcrBlock& a, const OcrBlock& b) {
        return (a.top != b.top) ? (a.top < b.top) : (a.left < b.left);
    });

    for (auto& line : lines) {
        bool merged = false;
        int lh = line.bottom - line.top;
        for (auto& blk : out_blocks) {
            int avg_lh = (blk.bottom - blk.top) / std::max(1, blk.line_count);
            int vgap = line.top - blk.bottom;
            int left_diff = std::abs(line.left - blk.left);
            bool overlap_x = std::min(line.right, blk.right) - std::max(line.left, blk.left) >
                             std::min(line.right - line.left, blk.right - blk.left) / 2;
            if (vgap >= -2 && vgap <= std::max(6, static_cast<int>(avg_lh * 0.45f)) &&
                left_diff <= std::max(14, avg_lh) &&
                overlap_x &&
                lh <= avg_lh * 1.45f && avg_lh <= lh * 1.45f &&
                blk.line_count < 6) {
                blk.left = std::min(blk.left, line.left);
                blk.top = std::min(blk.top, line.top);
                blk.right = std::max(blk.right, line.right);
                blk.bottom = std::max(blk.bottom, line.bottom);
                blk.line_count += 1;
                blk.text += (is_cjk_line(blk.text) || is_cjk_line(line.text)) ? line.text : (" " + line.text);
                merged = true;
                break;
            }
        }
        if (!merged) out_blocks.push_back(std::move(line));
    }
}

bool run_windows_ocr(const CapturedImage& img,
                     const std::string& lang_hint,
                     std::vector<OcrBlock>& out_blocks,
                     std::string& out_used_lang,
                     std::string& out_error) {
    out_blocks.clear();
    out_error.clear();
    out_used_lang.clear();

    if (img.width <= 0 || img.height <= 0 || img.bgra.empty()) {
        out_error = "Empty capture image";
        return false;
    }

    try {
        OcrEngine engine = pick_engine(lang_hint, out_used_lang);
        if (!engine) {
            out_error = "No Windows OCR language pack installed";
            return false;
        }

        // Convert BGRA bytes into SoftwareBitmap (Bgra8 Premultiplied)
        DataWriter writer;
        winrt::array_view<const uint8_t> view(img.bgra.data(), img.bgra.data() + img.bgra.size());
        writer.WriteBytes(view);
        auto buffer = writer.DetachBuffer();

        SoftwareBitmap bmp(BitmapPixelFormat::Bgra8, img.width, img.height, BitmapAlphaMode::Premultiplied);
        bmp.CopyFromBuffer(buffer);

        auto result = engine.RecognizeAsync(bmp).get();
        bool cjk = (out_used_lang.rfind("ja", 0) == 0 || out_used_lang.rfind("zh", 0) == 0);

        // Extract lines with bounding rects
        std::vector<OcrBlock> lines;
        for (const auto& line : result.Lines()) {
            auto words = line.Words();
            if (words.Size() == 0) continue;
            float min_x = 1e9f, min_y = 1e9f, max_x = -1e9f, max_y = -1e9f;
            for (const auto& w : words) {
                auto r = w.BoundingRect();
                min_x = std::min(min_x, r.X);
                min_y = std::min(min_y, r.Y);
                max_x = std::max(max_x, r.X + r.Width);
                max_y = std::max(max_y, r.Y + r.Height);
            }
            std::string raw_text = cjk ? join_ocr_words(line, true) : wide_to_utf8(line.Text().c_str());
            if (trim_utf8(raw_text).empty()) continue;

            // If engine is English but text still contains CJK glyphs, strip spaces between CJK glyphs cleanly
            OcrBlock b;
            b.left = std::max(0, static_cast<int>(std::floor(min_x)));
            b.top = std::max(0, static_cast<int>(std::floor(min_y)));
            b.right = std::min(img.width, static_cast<int>(std::ceil(max_x)));
            b.bottom = std::min(img.height, static_cast<int>(std::ceil(max_y)));
            b.line_count = 1;
            b.text = trim_utf8(raw_text);
            if (b.right - b.left >= 10 && b.bottom - b.top >= 8) {
                lines.push_back(std::move(b));
            }
        }

        merge_ocr_lines_to_blocks(lines, out_blocks);
        return true;
    } catch (const winrt::hresult_error& e) {
        out_error = wide_to_utf8(e.message().c_str());
        return false;
    } catch (const std::exception& e) {
        out_error = e.what();
        return false;
    }
}

} // namespace sl
