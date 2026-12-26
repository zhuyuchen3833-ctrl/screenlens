#pragma once
#include "cache.h"
#include "config.h"
#include "ct2_engine.h"
#include "overlay_window.h"
#include "win_capture.h"
#include <atomic>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace sl {

constexpr UINT WM_SL_RENDER_PATCHES = WM_APP + 10;
constexpr UINT WM_SL_STATUS_UPDATE = WM_APP + 11;

struct RenderPayload {
    uint64_t generation = 0;
    uint64_t epoch = 0;
    RECT screen_rect{};
    std::vector<OverlayPatch> patches;
    int glass_alpha = 0xEC;
    bool is_final = false;
};

struct StatusPayload {
    std::string summary;
    bool is_error = false;
};

class TranslatorService {
public:
    TranslatorService();
    ~TranslatorService();

    void attach_notify_window(HWND hwnd);
    void set_config(const AppConfig& cfg);
    AppConfig config() const;

    std::vector<InstalledPack> installed_packs() const;
    size_t cache_size() const { return cache_.size(); }
    void clear_cache();

    void trigger_translate(const RECT& screen_rect);
    void notify_cleared();
    uint64_t generation() const { return generation_.load(); }
    uint64_t clear_epoch() const { return clear_epoch_.load(); }

private:
    struct Job {
        uint64_t gen = 0;
        uint64_t epoch = 0;
        RECT screen_rect{};
        AppConfig cfg;
    };

    void worker_loop();
    void run_pipeline(const Job& job);
    void post_render(std::unique_ptr<RenderPayload> payload);
    void post_status(const std::string& msg, bool is_error = false);

    HWND notify_hwnd_ = nullptr;
    mutable std::mutex cfg_mu_;
    AppConfig cfg_;
    TranslationCache cache_;
    Ct2EngineManager ct2_;
    std::atomic<uint64_t> generation_{0};
    std::atomic<uint64_t> clear_epoch_{0};

    std::mutex job_mu_;
    std::condition_variable job_cv_;
    bool has_job_ = false;
    bool stop_ = false;
    Job pending_job_{};
    std::thread worker_;
};

} // namespace sl
