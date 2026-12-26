#include "hooks.h"

namespace sl {

GlobalHooks* GlobalHooks::s_instance_ = nullptr;

GlobalHooks::~GlobalHooks() {
    uninstall();
}

bool GlobalHooks::install(HINSTANCE hInst, HWND ignore_hwnd, DismissCallback cb) {
    uninstall();
    s_instance_ = this;
    ignore_hwnd_ = ignore_hwnd;
    on_dismiss_ = std::move(cb);

    mouse_hook_ = SetWindowsHookExW(WH_MOUSE_LL, mouse_proc, hInst, 0);
    key_hook_ = SetWindowsHookExW(WH_KEYBOARD_LL, key_proc, hInst, 0);
    win_hook_ = SetWinEventHook(EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND,
                                nullptr, winevent_proc, 0, 0, WINEVENT_OUTOFCONTEXT | WINEVENT_SKIPOWNPROCESS);
    return mouse_hook_ != nullptr;
}

void GlobalHooks::uninstall() {
    if (mouse_hook_) { UnhookWindowsHookEx(mouse_hook_); mouse_hook_ = nullptr; }
    if (key_hook_) { UnhookWindowsHookEx(key_hook_); key_hook_ = nullptr; }
    if (win_hook_) { UnhookWinEvent(win_hook_); win_hook_ = nullptr; }
    if (s_instance_ == this) s_instance_ = nullptr;
}

void GlobalHooks::set_enabled(bool wheel, bool click, bool win_switch) {
    wheel_ = wheel;
    click_ = click;
    win_switch_ = win_switch;
}

void GlobalHooks::set_active_check(std::function<bool()> is_overlay_active) {
    is_active_ = std::move(is_overlay_active);
}

LRESULT CALLBACK GlobalHooks::mouse_proc(int code, WPARAM wParam, LPARAM lParam) {
    auto* self = s_instance_;
    if (code == HC_ACTION && self && self->is_active_ && self->is_active_()) {
        if ((wParam == WM_MOUSEWHEEL || wParam == WM_MOUSEHWHEEL) && self->wheel_) {
            if (self->on_dismiss_) self->on_dismiss_("wheel");
        } else if ((wParam == WM_LBUTTONDOWN || wParam == WM_RBUTTONDOWN || wParam == WM_MBUTTONDOWN) && self->click_) {
            auto* ms = reinterpret_cast<MSLLHOOKSTRUCT*>(lParam);
            HWND hit = WindowFromPoint(ms->pt);
            HWND root = GetAncestor(hit, GA_ROOT);
            bool ignored = (self->ignore_hwnd_ && (hit == self->ignore_hwnd_ || root == self->ignore_hwnd_)) ||
                           (self->ignore_hwnd_2_ && (hit == self->ignore_hwnd_2_ || root == self->ignore_hwnd_2_));
            if (!ignored) {
                if (self->on_dismiss_) self->on_dismiss_("click");
            }
        }
    }
    return CallNextHookEx(nullptr, code, wParam, lParam);
}

LRESULT CALLBACK GlobalHooks::key_proc(int code, WPARAM wParam, LPARAM lParam) {
    auto* self = s_instance_;
    if (code == HC_ACTION && self && self->is_active_ && self->is_active_()) {
        if (wParam == WM_KEYDOWN || wParam == WM_SYSKEYDOWN) {
            auto* kb = reinterpret_cast<KBDLLHOOKSTRUCT*>(lParam);
            if (kb->vkCode == VK_ESCAPE) {
                if (self->on_dismiss_) self->on_dismiss_("esc");
            }
        }
    }
    return CallNextHookEx(nullptr, code, wParam, lParam);
}

void CALLBACK GlobalHooks::winevent_proc(HWINEVENTHOOK, DWORD event, HWND hwnd, LONG idObject, LONG, DWORD, DWORD) {
    auto* self = s_instance_;
    if (!self || event != EVENT_SYSTEM_FOREGROUND || idObject != OBJID_WINDOW || !self->win_switch_) return;
    if (self->ignore_hwnd_ && (hwnd == self->ignore_hwnd_ || GetAncestor(hwnd, GA_ROOT) == self->ignore_hwnd_)) return;
    if (self->is_active_ && self->is_active_() && self->on_dismiss_) {
        self->on_dismiss_("window_switch");
    }
}

} // namespace sl
