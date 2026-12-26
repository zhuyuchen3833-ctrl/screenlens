#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <cstdint>
#include <string>
#include <vector>

namespace sl {

struct OverlayPatch {
    float left = 0.f;    // relative to overlay window (screen pixels)
    float top = 0.f;
    float right = 0.f;
    float bottom = 0.f;
    std::wstring text;
    uint32_t bg_rgb = 0x131A26;
    float max_text_px = 28.f;
    int line_count = 1;
};

class OverlayWindow {
public:
    OverlayWindow();
    ~OverlayWindow();

    bool create(HINSTANCE hInst);
    void show_patches(const RECT& screen_rect, const std::vector<OverlayPatch>& patches, int glass_alpha);
    void clear();
    bool is_visible() const { return visible_; }
    HWND hwnd() const { return hwnd_; }

private:
    bool ensure_resources();
    void render_layered(int width, int height, const std::vector<OverlayPatch>& patches, int glass_alpha);

    HWND hwnd_ = nullptr;
    bool visible_ = false;
    struct Impl;
    Impl* impl_ = nullptr;
};

} // namespace sl
