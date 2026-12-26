#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <functional>

namespace sl {

// Global low-level mouse/keyboard/foreground hooks for <1 ms instant overlay dismiss.
class GlobalHooks {
public:
    using DismissCallback = std::function<void(const char* reason)>;

    GlobalHooks() = default;
    ~GlobalHooks();

    bool install(HINSTANCE hInst, HWND ignore_hwnd, DismissCallback cb);
    void set_ignore_hwnd_2(HWND h) { ignore_hwnd_2_ = h; }
    void uninstall();
    void set_enabled(bool wheel, bool click, bool win_switch);
    void set_active_check(std::function<bool()> is_overlay_active);

private:
    static LRESULT CALLBACK mouse_proc(int code, WPARAM wParam, LPARAM lParam);
    static LRESULT CALLBACK key_proc(int code, WPARAM wParam, LPARAM lParam);
    static void CALLBACK winevent_proc(HWINEVENTHOOK, DWORD event, HWND hwnd, LONG idObject, LONG, DWORD, DWORD);

    static GlobalHooks* s_instance_;
    HHOOK mouse_hook_ = nullptr;
    HHOOK key_hook_ = nullptr;
    HWINEVENTHOOK win_hook_ = nullptr;
    HWND ignore_hwnd_ = nullptr;
    HWND ignore_hwnd_2_ = nullptr;
    bool wheel_ = true;
    bool click_ = true;
    bool win_switch_ = true;
    DismissCallback on_dismiss_;
    std::function<bool()> is_active_;
};

} // namespace sl
