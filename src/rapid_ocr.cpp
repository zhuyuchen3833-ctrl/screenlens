#include "rapid_ocr.h"
#include "config.h"
#include "utf8.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <onnxruntime_c_api.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <queue>
#include <sstream>
#include <string>
#include <vector>

namespace sl {

namespace fs = std::filesystem;

struct BundledOcrPaths {
    std::wstring ort_dll;
    std::wstring det_model;
    std::wstring rec_model;
    std::wstring dict_file;
    std::string lang_tag;

    bool complete() const {
        return !ort_dll.empty() && !det_model.empty() && !rec_model.empty() && !dict_file.empty();
    }
};

static bool file_exists(const std::wstring& p) {
    DWORD attr = GetFileAttributesW(p.c_str());
    return attr != INVALID_FILE_ATTRIBUTES && !(attr & FILE_ATTRIBUTE_DIRECTORY);
}

static BundledOcrPaths resolve_bundled_paths(const std::string& lang_hint, const std::wstring& packs_dir) {
    BundledOcrPaths out;
    std::wstring exe = exe_dir();

    // 1. onnxruntime.dll
    const std::wstring dll_cands[] = {
        exe + L"\\onnxruntime.dll",
        packs_dir + L"\\ocr-common\\onnxruntime.dll",
    };
    for (const auto& c : dll_cands) {
        if (file_exists(c)) { out.ort_dll = c; break; }
    }

    // 2. Shared DBNet detector
    const std::wstring det_cands[] = {
        packs_dir + L"\\ocr-common\\det.onnx",
        packs_dir + L"\\ocr-common\\ch_PP-OCRv4_det_infer.onnx",
    };
    for (const auto& c : det_cands) {
        if (file_exists(c)) { out.det_model = c; break; }
    }

    // 3. Language-specific recognizer + dict
    auto try_pair = [&](const std::wstring& r, const std::wstring& d) -> bool {
        if (file_exists(r) && file_exists(d)) {
            out.rec_model = r;
            out.dict_file = d;
            return true;
        }
        return false;
    };

    if (lang_hint == "ja") {
        out.lang_tag = "ja-PP-OCRv4";
        if (!try_pair(packs_dir + L"\\ja-zh\\ocr_rec.onnx", packs_dir + L"\\ja-zh\\ocr_dict.txt")) {
            try_pair(packs_dir + L"\\ocr-common\\ja_rec.onnx", packs_dir + L"\\ocr-common\\ja_dict.txt");
        }
    } else if (lang_hint == "en") {
        out.lang_tag = "en-PP-OCRv4";
        if (!try_pair(packs_dir + L"\\en-zh\\ocr_rec.onnx", packs_dir + L"\\en-zh\\ocr_dict.txt")) {
            if (!try_pair(packs_dir + L"\\nllb-200\\ocr_rec.onnx", packs_dir + L"\\nllb-200\\ocr_dict.txt")) {
                try_pair(packs_dir + L"\\ocr-common\\en_rec.onnx", packs_dir + L"\\ocr-common\\en_dict.txt");
            }
        }
    } else if (lang_hint == "ko") {
        out.lang_tag = "ko-PP-OCRv4";
        if (!try_pair(packs_dir + L"\\ko-zh\\ocr_rec.onnx", packs_dir + L"\\ko-zh\\ocr_dict.txt")) {
            try_pair(packs_dir + L"\\ocr-common\\ko_rec.onnx", packs_dir + L"\\ocr-common\\ko_dict.txt");
        }
    } else if (lang_hint == "zh") {
        out.lang_tag = "zh-PP-OCRv4";
        try_pair(packs_dir + L"\\ocr-common\\zh_rec.onnx", packs_dir + L"\\ocr-common\\zh_dict.txt");
    }

    return out;
}

bool has_bundled_ocr(const std::string& lang_hint, const std::wstring& packs_dir) {
    return resolve_bundled_paths(lang_hint, packs_dir).complete();
}

std::string bundled_ocr_tag(const std::string& lang_hint, const std::wstring& packs_dir) {
    auto p = resolve_bundled_paths(lang_hint, packs_dir);
    return p.complete() ? p.lang_tag : std::string{};
}

static bool load_dict_lines(const std::wstring& path, std::vector<std::string>& out) {
    out.clear();
    std::ifstream ifs(fs::path(path), std::ios::binary);
    if (!ifs) return false;
    std::string content((std::istreambuf_iterator<char>(ifs)), std::istreambuf_iterator<char>());
    // Strip UTF-8 BOM if present
    size_t pos = 0;
    if (content.size() >= 3 &&
        static_cast<unsigned char>(content[0]) == 0xEF &&
        static_cast<unsigned char>(content[1]) == 0xBB &&
        static_cast<unsigned char>(content[2]) == 0xBF) {
        pos = 3;
    }
    while (pos < content.size()) {
        size_t nl = content.find('\n', pos);
        size_t end = (nl == std::string::npos) ? content.size() : nl;
        size_t len = end - pos;
        if (len > 0 && content[pos + len - 1] == '\r') len--;
        // Do NOT trim spaces because the dictionary ends with a space entry!
        out.emplace_back(content.data() + pos, len);
        if (nl == std::string::npos) break;
        pos = nl + 1;
    }
    return !out.empty();
}

struct OrtBox {
    int x0 = 0, y0 = 0, x1 = 0, y1 = 0;
    float score = 0.f;
};

class RapidOcrEngine {
public:
    static RapidOcrEngine& instance() {
        static RapidOcrEngine eng;
        return eng;
    }

    bool run(const CapturedImage& img,
             const BundledOcrPaths& paths,
             std::vector<OcrBlock>& out_lines,
             std::string& out_error) {
        std::lock_guard<std::mutex> lock(mu_);
        if (!ensure_ort(paths.ort_dll, out_error)) return false;
        if (!ensure_det(paths.det_model, out_error)) return false;
        if (!ensure_rec(paths.rec_model, paths.dict_file, out_error)) return false;

        std::vector<OrtBox> boxes;
        if (!detect_boxes(img, boxes, out_error)) return false;
        if (boxes.empty()) {
            out_lines.clear();
            return true;
        }

        // Merge closely spaced horizontal fragments on the same baseline so sentences stay intact
        boxes = merge_same_line_boxes(boxes, img.width, img.height);

        // Sort top-to-bottom, left-to-right
        std::sort(boxes.begin(), boxes.end(), [](const OrtBox& a, const OrtBox& b) {
            int acy = (a.y0 + a.y1) / 2;
            int bcy = (b.y0 + b.y1) / 2;
            int ah = (std::max)(1, a.y1 - a.y0);
            int bh = (std::max)(1, b.y1 - b.y0);
            if (std::abs(acy - bcy) > (std::min)(ah, bh) * 0.6f) return acy < bcy;
            return a.x0 < b.x0;
        });

        out_lines.clear();
        for (const auto& b : boxes) {
            std::string text;
            float conf = 0.f;
            if (!recognize_box(img, b, text, conf)) continue;
            text = trim_utf8(text);
            if (text.empty() || conf < 0.40f) continue;

            OcrBlock blk;
            blk.left = b.x0;
            blk.top = b.y0;
            blk.right = b.x1;
            blk.bottom = b.y1;
            blk.line_count = 1;
            blk.text = std::move(text);
            out_lines.push_back(std::move(blk));
        }
        return true;
    }

    ~RapidOcrEngine() {
        release_rec();
        release_det();
        if (api_) {
            if (mem_info_) api_->ReleaseMemoryInfo(mem_info_);
            if (allocator_) {} // default allocator is static
            if (env_) api_->ReleaseEnv(env_);
        }
        // Keep DLL loaded until process exit to avoid Windows loader unload hazards
    }

private:
    std::mutex mu_;
    HMODULE dll_ = nullptr;
    const OrtApi* api_ = nullptr;
    OrtEnv* env_ = nullptr;
    OrtAllocator* allocator_ = nullptr;
    OrtMemoryInfo* mem_info_ = nullptr;

    std::wstring det_path_;
    OrtSession* det_sess_ = nullptr;
    std::string det_in_name_;
    std::string det_out_name_;

    std::wstring rec_path_;
    std::wstring dict_path_;
    OrtSession* rec_sess_ = nullptr;
    std::string rec_in_name_;
    std::string rec_out_name_;
    std::vector<std::string> dict_;

    bool check_status(OrtStatus* st, std::string& err) {
        if (!st) return true;
        err = api_->GetErrorMessage(st);
        api_->ReleaseStatus(st);
        return false;
    }

    void release_det() {
        if (api_ && det_sess_) { api_->ReleaseSession(det_sess_); det_sess_ = nullptr; }
        det_path_.clear();
    }

    void release_rec() {
        if (api_ && rec_sess_) { api_->ReleaseSession(rec_sess_); rec_sess_ = nullptr; }
        rec_path_.clear();
        dict_path_.clear();
        dict_.clear();
    }

    bool ensure_ort(const std::wstring& dll_path, std::string& err) {
        if (api_ && env_ && mem_info_) return true;
        // Set DLL search directory so onnxruntime_providers_shared.dll resolves if present
        std::wstring dir = fs::path(dll_path).parent_path().wstring();
        SetDllDirectoryW(dir.c_str());
        dll_ = LoadLibraryW(dll_path.c_str());
        if (!dll_) {
            err = "Failed to load onnxruntime.dll";
            return false;
        }
        using GetApiBaseFn = const OrtApiBase*(ORT_API_CALL*)();
        auto fn = reinterpret_cast<GetApiBaseFn>(GetProcAddress(dll_, "OrtGetApiBase"));
        if (!fn) {
            err = "OrtGetApiBase missing in onnxruntime.dll";
            return false;
        }
        const OrtApiBase* base = fn();
        api_ = base ? base->GetApi(ORT_API_VERSION) : nullptr;
        if (!api_) {
            err = "ONNX Runtime API version mismatch";
            return false;
        }
        if (!check_status(api_->CreateEnv(ORT_LOGGING_LEVEL_ERROR, "ScreenLensOCR", &env_), err)) return false;
        if (!check_status(api_->GetAllocatorWithDefaultOptions(&allocator_), err)) return false;
        if (!check_status(api_->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &mem_info_), err)) return false;
        return true;
    }

    bool create_session(const std::wstring& model_path, OrtSession** out_sess,
                        std::string& in_name, std::string& out_name, std::string& err) {
        OrtSessionOptions* opts = nullptr;
        if (!check_status(api_->CreateSessionOptions(&opts), err)) return false;
        (void)api_->SetIntraOpNumThreads(opts, 4);
        (void)api_->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_EXTENDED);
        OrtStatus* st = api_->CreateSession(env_, model_path.c_str(), opts, out_sess);
        api_->ReleaseSessionOptions(opts);
        if (!check_status(st, err)) return false;

        char* in_c = nullptr;
        char* out_c = nullptr;
        if (!check_status(api_->SessionGetInputName(*out_sess, 0, allocator_, &in_c), err)) return false;
        in_name = in_c;
        (void)api_->AllocatorFree(allocator_, in_c);

        if (!check_status(api_->SessionGetOutputName(*out_sess, 0, allocator_, &out_c), err)) return false;
        out_name = out_c;
        (void)api_->AllocatorFree(allocator_, out_c);
        return true;
    }

    bool ensure_det(const std::wstring& path, std::string& err) {
        if (det_sess_ && det_path_ == path) return true;
        release_det();
        if (!create_session(path, &det_sess_, det_in_name_, det_out_name_, err)) return false;
        det_path_ = path;
        return true;
    }

    bool ensure_rec(const std::wstring& model_path, const std::wstring& dict_path, std::string& err) {
        if (rec_sess_ && rec_path_ == model_path && dict_path_ == dict_path && !dict_.empty()) return true;
        release_rec();
        if (!load_dict_lines(dict_path, dict_)) {
            err = "Failed to load OCR dictionary";
            return false;
        }
        if (!create_session(model_path, &rec_sess_, rec_in_name_, rec_out_name_, err)) return false;
        rec_path_ = model_path;
        dict_path_ = dict_path;
        return true;
    }

    static std::vector<OrtBox> merge_same_line_boxes(std::vector<OrtBox> boxes, int img_w, int img_h) {
        if (boxes.size() <= 1) return boxes;
        // Sort by top then left
        std::sort(boxes.begin(), boxes.end(), [](const OrtBox& a, const OrtBox& b) {
            return (a.y0 != b.y0) ? (a.y0 < b.y0) : (a.x0 < b.x0);
        });
        std::vector<bool> used(boxes.size(), false);
        std::vector<OrtBox> merged;
        for (size_t i = 0; i < boxes.size(); ++i) {
            if (used[i]) continue;
            OrtBox cur = boxes[i];
            used[i] = true;
            bool changed = true;
            while (changed) {
                changed = false;
                for (size_t j = 0; j < boxes.size(); ++j) {
                    if (used[j]) continue;
                    const auto& o = boxes[j];
                    int ch = (std::max)(1, cur.y1 - cur.y0);
                    int oh = (std::max)(1, o.y1 - o.y0);
                    int minh = (std::min)(ch, oh);
                    int maxh = (std::max)(ch, oh);
                    if (maxh > minh * 1.6f) continue;
                    int y_ov = (std::min)(cur.y1, o.y1) - (std::max)(cur.y0, o.y0);
                    if (y_ov < static_cast<int>(minh * 0.55f)) continue;
                    int h_gap = (std::max)(o.x0 - cur.x1, cur.x0 - o.x1);
                    int max_gap = (std::max)(8, static_cast<int>(minh * 0.85f));
                    if (h_gap <= max_gap) {
                        cur.x0 = (std::max)(0, (std::min)(cur.x0, o.x0));
                        cur.y0 = (std::max)(0, (std::min)(cur.y0, o.y0));
                        cur.x1 = (std::min)(img_w, (std::max)(cur.x1, o.x1));
                        cur.y1 = (std::min)(img_h, (std::max)(cur.y1, o.y1));
                        cur.score = (std::max)(cur.score, o.score);
                        used[j] = true;
                        changed = true;
                    }
                }
            }
            merged.push_back(cur);
        }
        return merged;
    }

    bool detect_boxes(const CapturedImage& img, std::vector<OrtBox>& out_boxes, std::string& err) {
        out_boxes.clear();
        const int src_w = img.width;
        const int src_h = img.height;
        const int stride = src_w * 4;

        // Keep sharp resolution for small Japanese academic font strokes
        constexpr int kMaxSide = 1280;
        float ratio = 1.0f;
        int max_dim = (std::max)(src_w, src_h);
        if (max_dim > kMaxSide) ratio = static_cast<float>(kMaxSide) / static_cast<float>(max_dim);
        int rw = (std::max)(32, ((static_cast<int>(std::round(src_w * ratio)) + 16) / 32) * 32);
        int rh = (std::max)(32, ((static_cast<int>(std::round(src_h * ratio)) + 16) / 32) * 32);

        const size_t plane = static_cast<size_t>(rw) * rh;
        std::vector<float> input(3 * plane, 0.f);
        static constexpr float mean[3] = {0.485f, 0.456f, 0.406f};
        static constexpr float istd[3] = {1.f / 0.229f, 1.f / 0.224f, 1.f / 0.225f};

        // Bilinear resize BGRA -> normalized RGB NCHW
        const float sx = static_cast<float>(src_w) / static_cast<float>(rw);
        const float sy = static_cast<float>(src_h) / static_cast<float>(rh);
        for (int y = 0; y < rh; ++y) {
            float fy = (y + 0.5f) * sy - 0.5f;
            fy = std::clamp(fy, 0.f, static_cast<float>(src_h - 1));
            int y0 = static_cast<int>(fy);
            int y1 = (std::min)(y0 + 1, src_h - 1);
            float wy = fy - y0;
            const uint8_t* row0 = img.bgra.data() + static_cast<size_t>(y0) * stride;
            const uint8_t* row1 = img.bgra.data() + static_cast<size_t>(y1) * stride;
            for (int x = 0; x < rw; ++x) {
                float fx = (x + 0.5f) * sx - 0.5f;
                fx = std::clamp(fx, 0.f, static_cast<float>(src_w - 1));
                int x0 = static_cast<int>(fx);
                int x1 = (std::min)(x0 + 1, src_w - 1);
                float wx = fx - x0;
                const uint8_t* p00 = row0 + x0 * 4;
                const uint8_t* p01 = row0 + x1 * 4;
                const uint8_t* p10 = row1 + x0 * 4;
                const uint8_t* p11 = row1 + x1 * 4;
                auto interp = [&](int ch) -> float {
                    float top = p00[ch] * (1.f - wx) + p01[ch] * wx;
                    float bot = p10[ch] * (1.f - wx) + p11[ch] * wx;
                    return (top * (1.f - wy) + bot * wy) * (1.f / 255.f);
                };
                // RGB order
                float r = interp(2), g = interp(1), b = interp(0);
                size_t idx = static_cast<size_t>(y) * rw + x;
                input[idx] = (r - mean[0]) * istd[0];
                input[plane + idx] = (g - mean[1]) * istd[1];
                input[2 * plane + idx] = (b - mean[2]) * istd[2];
            }
        }

        int64_t dims[4] = {1, 3, rh, rw};
        OrtValue* in_tensor = nullptr;
        if (!check_status(api_->CreateTensorWithDataAsOrtValue(
                mem_info_, input.data(), input.size() * sizeof(float), dims, 4,
                ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in_tensor), err)) {
            return false;
        }

        const char* in_names[1] = {det_in_name_.c_str()};
        const char* out_names[1] = {det_out_name_.c_str()};
        OrtValue* out_tensor = nullptr;
        OrtStatus* st = api_->Run(det_sess_, nullptr, in_names, &in_tensor, 1, out_names, 1, &out_tensor);
        api_->ReleaseValue(in_tensor);
        if (!check_status(st, err)) return false;

        float* prob = nullptr;
        if (!check_status(api_->GetTensorMutableData(out_tensor, reinterpret_cast<void**>(&prob)), err)) {
            api_->ReleaseValue(out_tensor);
            return false;
        }

        // Connected components on thresholded probability map
        constexpr float kProbThresh = 0.30f;
        constexpr float kBoxThresh = 0.48f;
        std::vector<uint8_t> visited(plane, 0);
        std::vector<int> queue_buf;
        queue_buf.reserve(4096);

        for (int y = 0; y < rh; ++y) {
            for (int x = 0; x < rw; ++x) {
                size_t start = static_cast<size_t>(y) * rw + x;
                if (visited[start] || prob[start] < kProbThresh) continue;

                visited[start] = 1;
                queue_buf.clear();
                queue_buf.push_back(static_cast<int>(start));

                int min_x = x, max_x = x, min_y = y, max_y = y;
                double sum_p = 0.0;
                int area = 0;

                for (size_t qi = 0; qi < queue_buf.size(); ++qi) {
                    int cur = queue_buf[qi];
                    int cy = cur / rw;
                    int cx = cur - cy * rw;
                    sum_p += prob[cur];
                    area++;
                    if (cx < min_x) min_x = cx;
                    if (cx > max_x) max_x = cx;
                    if (cy < min_y) min_y = cy;
                    if (cy > max_y) max_y = cy;

                    auto try_push = [&](int nx, int ny) {
                        if (nx < 0 || ny < 0 || nx >= rw || ny >= rh) return;
                        size_t ni = static_cast<size_t>(ny) * rw + nx;
                        if (!visited[ni] && prob[ni] >= kProbThresh) {
                            visited[ni] = 1;
                            queue_buf.push_back(static_cast<int>(ni));
                        }
                    };
                    try_push(cx - 1, cy);
                    try_push(cx + 1, cy);
                    try_push(cx, cy - 1);
                    try_push(cx, cy + 1);
                }

                int bw = max_x - min_x + 1;
                int bh = max_y - min_y + 1;
                float mean_p = static_cast<float>(sum_p / (std::max)(1, area));
                if (bw < 4 || bh < 4 || area < 12 || mean_p < kBoxThresh) continue;

                // Axis-aligned DBNet unclip expansion
                float perim = 2.0f * (bw + bh);
                float d = static_cast<float>(area) / perim;
                float dx = std::clamp(d * 1.55f, 2.0f, 12.0f);
                float dy = std::clamp(d * 1.35f, 1.5f, 9.0f);

                float ex0 = (min_x - dx) * sx;
                float ey0 = (min_y - dy) * sy;
                float ex1 = (max_x + 1 + dx) * sx;
                float ey1 = (max_y + 1 + dy) * sy;

                OrtBox box;
                box.x0 = std::clamp(static_cast<int>(std::floor(ex0)), 0, src_w - 1);
                box.y0 = std::clamp(static_cast<int>(std::floor(ey0)), 0, src_h - 1);
                box.x1 = std::clamp(static_cast<int>(std::ceil(ex1)), box.x0 + 1, src_w);
                box.y1 = std::clamp(static_cast<int>(std::ceil(ey1)), box.y0 + 1, src_h);
                box.score = mean_p;
                if (box.x1 - box.x0 >= 8 && box.y1 - box.y0 >= 8) {
                    out_boxes.push_back(box);
                }
            }
        }

        api_->ReleaseValue(out_tensor);
        return true;
    }

    bool recognize_box(const CapturedImage& img, const OrtBox& box,
                       std::string& out_text, float& out_conf) {
        out_text.clear();
        out_conf = 0.f;
        const int cw = box.x1 - box.x0;
        const int ch = box.y1 - box.y0;
        if (cw < 4 || ch < 4) return false;

        constexpr int kTargetH = 48;
        int target_w = std::clamp(static_cast<int>(std::ceil(static_cast<float>(cw) * kTargetH / static_cast<float>(ch))), 16, 1600);
        const int pad_x = 4;
        const int total_w = target_w + pad_x * 2;
        const size_t plane = static_cast<size_t>(kTargetH) * total_w;
        std::vector<float> input(3 * plane, 0.f);

        const int stride = img.width * 4;
        const float fx_scale = static_cast<float>(cw) / static_cast<float>(target_w);
        const float fy_scale = static_cast<float>(ch) / static_cast<float>(kTargetH);

        for (int y = 0; y < kTargetH; ++y) {
            float fy = box.y0 + (y + 0.5f) * fy_scale - 0.5f;
            fy = std::clamp(fy, static_cast<float>(box.y0), static_cast<float>(box.y1 - 1));
            int y0 = static_cast<int>(fy);
            int y1 = (std::min)(y0 + 1, box.y1 - 1);
            float wy = fy - y0;
            const uint8_t* row0 = img.bgra.data() + static_cast<size_t>(y0) * stride;
            const uint8_t* row1 = img.bgra.data() + static_cast<size_t>(y1) * stride;

            for (int x = 0; x < total_w; ++x) {
                int inner_x = std::clamp(x - pad_x, 0, target_w - 1);
                float fx = box.x0 + (inner_x + 0.5f) * fx_scale - 0.5f;
                fx = std::clamp(fx, static_cast<float>(box.x0), static_cast<float>(box.x1 - 1));
                int x0 = static_cast<int>(fx);
                int x1 = (std::min)(x0 + 1, box.x1 - 1);
                float wx = fx - x0;
                const uint8_t* p00 = row0 + x0 * 4;
                const uint8_t* p01 = row0 + x1 * 4;
                const uint8_t* p10 = row1 + x0 * 4;
                const uint8_t* p11 = row1 + x1 * 4;
                auto interp = [&](int c) -> float {
                    float top = p00[c] * (1.f - wx) + p01[c] * wx;
                    float bot = p10[c] * (1.f - wx) + p11[c] * wx;
                    return ((top * (1.f - wy) + bot * wy) * (1.f / 255.f) - 0.5f) * 2.f;
                };
                // BGR order matching PaddleOCR / RapidOCR default rec preprocess
                size_t idx = static_cast<size_t>(y) * total_w + x;
                input[idx] = interp(0);
                input[plane + idx] = interp(1);
                input[2 * plane + idx] = interp(2);
            }
        }

        int64_t dims[4] = {1, 3, kTargetH, total_w};
        OrtValue* in_tensor = nullptr;
        std::string err;
        if (!check_status(api_->CreateTensorWithDataAsOrtValue(
                mem_info_, input.data(), input.size() * sizeof(float), dims, 4,
                ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in_tensor), err)) {
            return false;
        }

        const char* in_names[1] = {rec_in_name_.c_str()};
        const char* out_names[1] = {rec_out_name_.c_str()};
        OrtValue* out_tensor = nullptr;
        OrtStatus* st = api_->Run(rec_sess_, nullptr, in_names, &in_tensor, 1, out_names, 1, &out_tensor);
        api_->ReleaseValue(in_tensor);
        if (!check_status(st, err)) return false;

        OrtTensorTypeAndShapeInfo* info = nullptr;
        if (!check_status(api_->GetTensorTypeAndShape(out_tensor, &info), err)) {
            api_->ReleaseValue(out_tensor);
            return false;
        }
        size_t ndims = 0;
        (void)api_->GetDimensionsCount(info, &ndims);
        std::vector<int64_t> odims(ndims, 0);
        (void)api_->GetDimensions(info, odims.data(), ndims);
        api_->ReleaseTensorTypeAndShapeInfo(info);

        if (ndims != 3 || odims[1] <= 0 || odims[2] <= 1) {
            api_->ReleaseValue(out_tensor);
            return false;
        }
        const int64_t T = odims[1];
        const int64_t C = odims[2];

        float* logits = nullptr;
        if (!check_status(api_->GetTensorMutableData(out_tensor, reinterpret_cast<void**>(&logits)), err)) {
            api_->ReleaseValue(out_tensor);
            return false;
        }

        int64_t prev_idx = 0;
        double conf_sum = 0.0;
        int char_cnt = 0;
        for (int64_t t = 0; t < T; ++t) {
            const float* row = logits + t * C;
            int64_t best_idx = 0;
            float best_val = row[0];
            for (int64_t c = 1; c < C; ++c) {
                if (row[c] > best_val) {
                    best_val = row[c];
                    best_idx = c;
                }
            }
            if (best_idx > 0 && best_idx != prev_idx) {
                size_t di = static_cast<size_t>(best_idx - 1);
                if (di < dict_.size()) {
                    out_text += dict_[di];
                    conf_sum += best_val;
                    char_cnt++;
                } else if (di == dict_.size()) {
                    out_text.push_back(' ');
                    conf_sum += best_val;
                    char_cnt++;
                }
            }
            prev_idx = best_idx;
        }

        api_->ReleaseValue(out_tensor);
        if (char_cnt > 0) out_conf = static_cast<float>(conf_sum / char_cnt);
        return char_cnt > 0;
    }
};

bool run_bundled_ocr_lines(const CapturedImage& img,
                           const std::string& lang_hint,
                           const std::wstring& packs_dir,
                           std::vector<OcrBlock>& out_lines,
                           std::string& out_used_lang,
                           std::string& out_error) {
    out_lines.clear();
    out_used_lang.clear();
    out_error.clear();

    auto paths = resolve_bundled_paths(lang_hint, packs_dir);
    if (!paths.complete()) {
        out_error = "Bundled OCR model not installed for " + lang_hint;
        return false;
    }
    if (!RapidOcrEngine::instance().run(img, paths, out_lines, out_error)) {
        return false;
    }
    out_used_lang = paths.lang_tag;
    return true;
}

} // namespace sl
