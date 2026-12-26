#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <functional>

namespace sl {

class RegionSelector {
public:
    using Callback = std::function<void(bool selected, const RECT& screen_rect)>;

    RegionSelector();
    ~RegionSelector();

    bool start(HINSTANCE hInst, Callback cb);
    void cancel();
    bool is_active() const { return active_; }

private:
    static LRESULT CALLBACK wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam);
    void paint(HDC hdc);
    void finish(bool ok, const RECT& rect);

    HWND hwnd_ = nullptr;
    bool active_ = false;
    bool dragging_ = false;
    POINT start_pt_{};
    POINT cur_pt_{};
    RECT monitor_rc_{};
    Callback cb_;
};

} // namespace sl
