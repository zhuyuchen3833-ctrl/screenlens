#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <functional>
#include <string>

namespace sl {

class FloatingBubble {
public:
    using Callback = std::function<void()>;

    FloatingBubble();
    ~FloatingBubble();

    bool create(HINSTANCE hInst, int x, int y,
                Callback on_tap,
                Callback on_right_click,
                std::function<void(int, int)> on_moved);
    void set_visible(bool visible);
    void set_active(bool active);
    void set_theme(const std::string& theme); // "mica" | "obsidian" | "paper"
    bool is_visible() const { return visible_; }
    HWND hwnd() const { return hwnd_; }

private:
    static LRESULT CALLBACK wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam);
    void render();

    HWND hwnd_ = nullptr;
    int size_px_ = 56;
    int dpi_ = 96;
    bool visible_ = false;
    bool active_ = false;
    bool hover_ = false;
    bool tracking_ = false;
    bool dragging_ = false;
    bool down_ = false;
    std::string theme_ = "mica";
    POINT down_screen_{};
    POINT start_win_{};

    Callback on_tap_;
    Callback on_right_click_;
    std::function<void(int, int)> on_moved_;

    struct Impl;
    Impl* impl_ = nullptr;
};

} // namespace sl
