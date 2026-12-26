#pragma once
#include "win_capture.h"
#include "win_ocr.h"
#include <string>
#include <vector>

namespace sl {

// Returns true if the bundled ONNX Runtime DLL, shared detector model, and
// language-specific recognition model + dictionary exist for lang_hint (e.g. "ja").
bool has_bundled_ocr(const std::string& lang_hint, const std::wstring& packs_dir);

// Returns a short tag describing the bundled OCR model found (e.g. "PP-OCRv4(ja)"),
// or empty string if none is available.
std::string bundled_ocr_tag(const std::string& lang_hint, const std::wstring& packs_dir);

// Runs bundled PP-OCRv4 (DBNet detector + CRNN CTC recognizer) via dynamically loaded
// onnxruntime.dll on the captured BGRA image, returning raw single-line OcrBlocks.
// Returns false if DLL/models are missing or inference fails.
bool run_bundled_ocr_lines(const CapturedImage& img,
                           const std::string& lang_hint,
                           const std::wstring& packs_dir,
                           std::vector<OcrBlock>& out_lines,
                           std::string& out_used_lang,
                           std::string& out_error);

} // namespace sl
