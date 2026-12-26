#pragma once
#include "win_capture.h"
#include <string>
#include <vector>

namespace sl {

struct OcrBlock {
    int left = 0;      // relative to CapturedImage
    int top = 0;
    int right = 0;
    int bottom = 0;
    int line_count = 1;
    std::string text;  // UTF-8
};

struct OcrLangInfo {
    std::string tag;
    std::string display_name;
};

std::vector<OcrLangInfo> list_installed_ocr_languages();

// Merges closely stacked single-line OcrBlocks into multi-line paragraph blocks.
void merge_ocr_lines_to_blocks(std::vector<OcrBlock>& lines,
                               std::vector<OcrBlock>& out_blocks);

// Runs Windows.Media.Ocr on the captured BGRA image using the preferred language hint
// ("en", "ja", "zh", etc.), falling back gracefully to an available OCR engine.
bool run_windows_ocr(const CapturedImage& img,
                     const std::string& lang_hint,
                     std::vector<OcrBlock>& out_blocks,
                     std::string& out_used_lang,
                     std::string& out_error);

} // namespace sl
