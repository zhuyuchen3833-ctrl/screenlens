#include "translator_service.h"
#include "language_router.h"
#include "online_client.h"
#include "rapid_ocr.h"
#include "utf8.h"
#include "win_ocr.h"

#include <winrt/base.h>
#include <algorithm>
#include <chrono>
#include <cstdio>

namespace sl {

static void trace_log(const char* fmt, ...) {
    wchar_t path[MAX_PATH]{};
    DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", path, MAX_PATH);
    std::wstring logp = (n > 0 ? std::wstring(path, n) : L".") + L"\\ScreenLens\\run.log";
    FILE* f = nullptr;
    if (_wfopen_s(&f, logp.c_str(), L"a") != 0 || !f) return;
    SYSTEMTIME st{};
    GetLocalTime(&st);
    std::fprintf(f, "[%02d:%02d:%02d.%03d] ", st.wHour, st.wMinute, st.wSecond, st.wMilliseconds);
    va_list ap;
    va_start(ap, fmt);
    std::vfprintf(f, fmt, ap);
    va_end(ap);
    std::fputc('\n', f);
    std::fclose(f);
}

TranslatorService::TranslatorService() : cfg_(load_config()), cache_(2500) {
    cache_.load_from_disk();
    worker_ = std::thread([this]() { worker_loop(); });
}

TranslatorService::~TranslatorService() {
    generation_.fetch_add(1);
    {
        std::lock_guard<std::mutex> lock(job_mu_);
        stop_ = true;
        has_job_ = false;
    }
    job_cv_.notify_all();
    if (worker_.joinable()) worker_.join();
    cache_.save_to_disk();
}

void TranslatorService::attach_notify_window(HWND hwnd) {
    notify_hwnd_ = hwnd;
}

void TranslatorService::set_config(const AppConfig& cfg) {
    {
        std::lock_guard<std::mutex> lock(cfg_mu_);
        cfg_ = cfg;
    }
    save_config(cfg);
}

AppConfig TranslatorService::config() const {
    std::lock_guard<std::mutex> lock(cfg_mu_);
    return cfg_;
}

std::vector<InstalledPack> TranslatorService::installed_packs() const {
    std::wstring dir = default_packs_dir();
    auto cfg = config();
    if (!cfg.packs_dir.empty()) dir = utf8_to_wide(cfg.packs_dir);
    return ct2_.scan_packs(dir);
}

void TranslatorService::clear_cache() {
    cache_.clear();
}

void TranslatorService::notify_cleared() {
    clear_epoch_.fetch_add(1);
}

void TranslatorService::post_render(std::unique_ptr<RenderPayload> payload) {
    if (!notify_hwnd_ || !IsWindow(notify_hwnd_)) return;
    auto* raw = payload.release();
    if (!PostMessageW(notify_hwnd_, WM_SL_RENDER_PATCHES, 0, reinterpret_cast<LPARAM>(raw))) {
        delete raw;
    }
}

void TranslatorService::post_status(const std::string& msg, bool is_error) {
    if (!notify_hwnd_ || !IsWindow(notify_hwnd_)) return;
    auto* raw = new StatusPayload{msg, is_error};
    if (!PostMessageW(notify_hwnd_, WM_SL_STATUS_UPDATE, 0, reinterpret_cast<LPARAM>(raw))) {
        delete raw;
    }
}

void TranslatorService::trigger_translate(const RECT& screen_rect) {
    uint64_t gen = generation_.fetch_add(1) + 1;
    uint64_t epoch = clear_epoch_.load();
    AppConfig cfg = config();
    trace_log("trigger gen=%llu epoch=%llu rect=(%ld,%ld,%ld,%ld) mode=%d dir=%s",
              gen, epoch, screen_rect.left, screen_rect.top, screen_rect.right, screen_rect.bottom,
              static_cast<int>(cfg.engine), cfg.offline_direction.c_str());

    {
        std::lock_guard<std::mutex> lock(job_mu_);
        pending_job_ = Job{gen, epoch, screen_rect, std::move(cfg)};
        has_job_ = true;
    }
    job_cv_.notify_one();
}

void TranslatorService::worker_loop() {
    // CRITICAL: Initialize WinRT apartment on the dedicated background worker thread!
    // Without this, Windows.Media.Ocr fails or causes undefined behavior / 0xC0000005 crashes.
    winrt::init_apartment(winrt::apartment_type::multi_threaded);
    trace_log("worker_loop started (WinRT MTA initialized)");

    while (true) {
        Job job;
        {
            std::unique_lock<std::mutex> lock(job_mu_);
            job_cv_.wait(lock, [this]() { return stop_ || has_job_; });
            if (stop_) break;
            job = std::move(pending_job_);
            has_job_ = false;
        }
        try {
            run_pipeline(job);
        } catch (const winrt::hresult_error& e) {
            std::string msg = "WinRT error: " + wide_to_utf8(e.message().c_str());
            trace_log("pipeline hresult_error: %s", msg.c_str());
            post_status(msg, true);
        } catch (const std::exception& e) {
            trace_log("pipeline std::exception: %s", e.what());
            post_status(std::string("Error: ") + e.what(), true);
        } catch (...) {
            trace_log("pipeline unknown exception");
            post_status("Unknown translation error", true);
        }
    }

    trace_log("worker_loop exiting");
    winrt::uninit_apartment();
}

void TranslatorService::run_pipeline(const Job& job) {
    using clk = std::chrono::steady_clock;
    auto t0 = clk::now();
    const uint64_t gen = job.gen;
    const uint64_t epoch = job.epoch;
    const RECT screen_rect = job.screen_rect;
    const AppConfig& cfg = job.cfg;

    auto cancelled = [&]() {
        return stop_ || generation_.load() != gen || clear_epoch_.load() != epoch;
    };

    if (cancelled()) return;

    // 1. Capture screen rectangle
    CapturedImage img;
    if (!capture_screen_rect(screen_rect, img)) {
        trace_log("capture_screen_rect failed");
        post_status("\xE6\x88\xAA\xE5\xB1\x8F\xE5\xA4\xB1\xE8\xB4\xA5", true);
        return;
    }
    auto t_cap = clk::now();
    trace_log("capture ok %dx%d %lldms", img.width, img.height,
              std::chrono::duration_cast<std::chrono::milliseconds>(t_cap - t0).count());
    if (cancelled()) return;

    // 2. Determine source/target language
    std::string src_lang, dst_lang;
    if (cfg.engine == EngineMode::Offline) {
        if (cfg.offline_direction == "ja->zh") { src_lang = "ja"; dst_lang = "zh"; }
        else { src_lang = "en"; dst_lang = "zh"; }
    } else {
        src_lang = cfg.online_source.empty() ? "auto" : cfg.online_source;
        dst_lang = (cfg.online_target.empty() || cfg.online_target == "auto") ? "zh" : cfg.online_target;
    }

    // 3. Dual-track OCR: prefer bundled PP-OCRv4 (zero system pack dependency),
    //    otherwise fall back to Windows.Media.Ocr with explicit missing-pack guard.
    std::vector<OcrBlock> blocks;
    std::string used_ocr_lang, ocr_err;
    const std::string ocr_hint = (src_lang == "auto") ? "en" : src_lang;
    const std::wstring packs_dir = cfg.packs_dir.empty() ? default_packs_dir() : utf8_to_wide(cfg.packs_dir);
    bool ocr_ok = false;
    bool used_bundled = false;

    if (has_bundled_ocr(ocr_hint, packs_dir)) {
        std::vector<OcrBlock> raw_lines;
        if (run_bundled_ocr_lines(img, ocr_hint, packs_dir, raw_lines, used_ocr_lang, ocr_err)) {
            merge_ocr_lines_to_blocks(raw_lines, blocks);
            ocr_ok = true;
            used_bundled = true;
        } else {
            trace_log("bundled ocr failed (%s), falling back to Windows OCR", ocr_err.c_str());
            ocr_err.clear();
        }
    }

    if (!ocr_ok) {
        if (!run_windows_ocr(img, ocr_hint, blocks, used_ocr_lang, ocr_err)) {
            trace_log("ocr failed: %s", ocr_err.c_str());
            post_status("OCR \xE5\xA4\xB1\xE8\xB4\xA5: " + ocr_err, true);
            return;
        }
        // Guard against silent wrong-script fallback (e.g., ja -> zh-Hans-CN drops all kana!)
        if ((ocr_hint == "ja" && used_ocr_lang.rfind("ja", 0) != 0) ||
            (ocr_hint == "ko" && used_ocr_lang.rfind("ko", 0) != 0)) {
            trace_log("ocr lang mismatch: want=%s got=%s (blocking silent garbage fallback)",
                      ocr_hint.c_str(), used_ocr_lang.c_str());
            if (ocr_hint == "ja") {
                post_status("\xE7\xBC\xBA\xE5\xB0\x91\xE6\x97\xA5\xE8\xAF\xAD OCR\xEF\xBC\x9A\xE8\xAF\xB7\xE8\xA1\xA5\xE9\xBD\x90 packs/ja-zh \xE5\x86\x85\xE7\xBD\xAE OCR \xE6\x88\x96\xE5\xAE\x89\xE8\xA3\x85\xE7\xB3\xBB\xE7\xBB\x9F\xE6\x97\xA5\xE8\xAF\xAD OCR", true);
            } else {
                post_status("\xE7\xBC\xBA\xE5\xB0\x91\xE9\x9F\xA9\xE8\xAF\xAD OCR\xEF\xBC\x9A\xE8\xAF\xB7\xE5\xAE\x89\xE8\xA3\x85\xE5\x86\x85\xE7\xBD\xAE\xE6\x88\x96\xE7\xB3\xBB\xE7\xBB\x9F\xE9\x9F\xA9\xE8\xAF\xAD OCR", true);
            }
            return;
        }
    }

    auto t_ocr = clk::now();
    trace_log("ocr ok [%s] lang=%s blocks=%zu %lldms",
              used_bundled ? "bundled" : "winocr",
              used_ocr_lang.c_str(), blocks.size(),
              std::chrono::duration_cast<std::chrono::milliseconds>(t_ocr - t_cap).count());
    for (size_t i = 0; i < blocks.size() && i < 2; ++i) {
        std::string sample = blocks[i].text.substr(0, (std::min<size_t>)(96, blocks[i].text.size()));
        trace_log("ocr sample[%zu]: %s", i, sample.c_str());
    }
    if (cancelled()) return;

    if (blocks.empty()) {
        post_status("\xE6\x9C\xAA\xE8\xAF\x86\xE5\x88\xAB\xE5\x88\xB0\xE6\x96\x87\xE5\xAD\x97", false);
        return;
    }
    if (blocks.size() > 80) blocks.resize(80);

    // Pre-sample patch backgrounds once
    std::vector<uint32_t> bgs(blocks.size(), 0x131A26);
    for (size_t i = 0; i < blocks.size(); ++i) {
        bgs[i] = sample_patch_bg(img, blocks[i].left, blocks[i].top, blocks[i].right, blocks[i].bottom);
    }

    auto emit_patches = [&](const std::vector<std::string>& merged, bool is_final) {
        if (cancelled()) return;
        auto payload = std::make_unique<RenderPayload>();
        payload->generation = gen;
        payload->epoch = epoch;
        payload->screen_rect = screen_rect;
        payload->glass_alpha = cfg.glass_alpha;
        payload->is_final = is_final;
        for (size_t i = 0; i < blocks.size(); ++i) {
            if (i >= merged.size() || merged[i].empty()) continue;
            const auto& b = blocks[i];
            float w = static_cast<float>(b.right - b.left);
            float h = static_cast<float>(b.bottom - b.top);
            float px = (std::max)(8.f, (b.line_count <= 1 ? h * 0.45f : w * 0.04f));
            float py = (std::max)(5.f, h * (b.line_count <= 1 ? 0.28f : 0.10f));
            OverlayPatch p;
            p.left = (std::max)(0.f, b.left - px);
            p.top = (std::max)(0.f, b.top - py);
            p.right = (std::min)(static_cast<float>(img.width), b.right + px);
            p.bottom = (std::min)(static_cast<float>(img.height), b.bottom + py);
            p.text = utf8_to_wide(merged[i]);
            p.bg_rgb = bgs[i];
            p.max_text_px = (h / (std::max)(1, b.line_count)) * (b.line_count >= 3 ? 0.95f : 0.90f);
            p.line_count = b.line_count;
            payload->patches.push_back(std::move(p));
        }
        if (!payload->patches.empty()) post_render(std::move(payload));
    };

    // 4. Selective block filtering + cache lookup
    std::string cache_engine = (cfg.engine == EngineMode::Offline)
        ? ("ct2v2:" + src_lang + "-" + dst_lang)
        : "online";

    std::vector<std::string> merged(blocks.size());
    std::vector<size_t> pending_idx;
    std::vector<std::string> pending_text;
    std::vector<std::string> pending_key;
    int cache_hits = 0;

    for (size_t i = 0; i < blocks.size(); ++i) {
        if (!needs_translation(blocks[i].text, src_lang, dst_lang)) continue;
        std::string key = TranslationCache::make_key(blocks[i].text, src_lang, dst_lang, cache_engine);
        auto hit = cache_.get(key);
        if (hit.has_value()) {
            merged[i] = *hit;
            cache_hits++;
        } else {
            pending_idx.push_back(i);
            pending_text.push_back(blocks[i].text);
            pending_key.push_back(std::move(key));
        }
    }

    trace_log("filtered pending=%zu cache_hits=%d", pending_idx.size(), cache_hits);
    if (cancelled()) return;
    if (cache_hits > 0) emit_patches(merged, pending_idx.empty());

    if (!pending_idx.empty()) {
        if (cfg.engine == EngineMode::Offline) {
            auto packs = installed_packs();
            InstalledPack target{};
            bool found = false;
            if (src_lang == "ja") {
                for (const auto& pk : packs) if (!pk.is_nllb && pk.src == "ja" && pk.dst == dst_lang) { target = pk; found = true; break; }
                if (!found) for (const auto& pk : packs) if (pk.is_nllb) { target = pk; found = true; break; }
            } else {
                for (const auto& pk : packs) if (pk.is_nllb) { target = pk; found = true; break; }
                if (!found) for (const auto& pk : packs) if (!pk.is_nllb && pk.src == src_lang && pk.dst == dst_lang) { target = pk; found = true; break; }
            }
            if (!found) {
                post_status("\xE6\x9C\xAA\xE6\x89\xBE\xE5\x88\xB0\xE7\xA6\xBB\xE7\xBA\xBF\xE5\x8C\x85 " + src_lang + "-" + dst_lang, true);
                return;
            }
            trace_log("using pack=%s nllb=%d", target.id.c_str(), target.is_nllb ? 1 : 0);
            for (size_t pos = 0; pos < pending_idx.size(); ++pos) {
                if (cancelled()) {
                    trace_log("cancelled at pos=%zu/%zu", pos, pending_idx.size());
                    break;
                }
                std::string translated, err;
                if (!ct2_.translate_one(target, src_lang, dst_lang, pending_text[pos], translated, err)) {
                    trace_log("translate_one failed: %s", err.c_str());
                    post_status("\xE7\xA6\xBB\xE7\xBA\xBF\xE7\xBF\xBB\xE8\xAF\x91\xE5\xA4\xB1\xE8\xB4\xA5: " + err, true);
                    return;
                }
                if (!translated.empty()) {
                    merged[pending_idx[pos]] = translated;
                    cache_.put(pending_key[pos], translated);
                    emit_patches(merged, pos + 1 == pending_idx.size());
                    if (pos == 0) trace_log("first block emitted gen=%llu", gen);
                }
            }
        } else {
            std::vector<std::string> outs;
            std::string err;
            bool ok = translate_online_streaming(
                cfg, pending_text, src_lang, dst_lang,
                [&](int pos, const std::string& val) {
                    if (!cancelled() && pos >= 0 && static_cast<size_t>(pos) < pending_idx.size()) {
                        merged[pending_idx[pos]] = val;
                        cache_.put(pending_key[pos], val);
                        emit_patches(merged, false);
                    }
                },
                cancelled, outs, err);
            if (cancelled()) return;
            if (!ok) {
                trace_log("online translate failed: %s", err.c_str());
                post_status(err, true);
                return;
            }
            for (size_t pos = 0; pos < pending_idx.size(); ++pos) {
                if (pos < outs.size() && !outs[pos].empty()) {
                    merged[pending_idx[pos]] = outs[pos];
                    cache_.put(pending_key[pos], outs[pos]);
                }
            }
            emit_patches(merged, true);
        }
        cache_.save_to_disk();
    }

    if (cancelled()) return;
    auto t_end = clk::now();
    auto ms = [](auto a, auto b) {
        return std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count();
    };
    int shown = 0;
    for (const auto& s : merged) if (!s.empty()) ++shown;

    char summary[256];
    std::snprintf(summary, sizeof(summary),
                  "%d \xE5\x9D\x97 \xC2\xB7 \xE6\x88\xAA\xE5\xB1\x8F %lldms \xC2\xB7 OCR(%s) %lldms \xC2\xB7 \xE6\x80\xBB\xE8\xAE\xA1 %lldms \xC2\xB7 \xE7\xBC\x93\xE5\xAD\x98\xE5\x91\xBD\xE4\xB8\xAD %d",
                  shown, ms(t0, t_cap), used_ocr_lang.c_str(), ms(t_cap, t_ocr), ms(t0, t_end), cache_hits);
    trace_log("done: %s", summary);
    post_status(summary, false);
}

} // namespace sl
