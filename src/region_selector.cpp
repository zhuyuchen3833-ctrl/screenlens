#include "region_selector.h"
#include "win_capture.h"
#include <algorithm>
#include <cstdio>

namespace sl {

static constexpr const wchar_t* kRegionClass = L"ScreenLensV2Region";

RegionSelector::RegionSelector() = default;
RegionSelector::~RegionSelector() { cancel(); }

bool RegionSelector::start(HINSTANCE hInst, Callback cb) {
    if (active_) cancel();
    cb_ = std::move(cb);
    monitor_rc_ = active_monitor_rect();

    WNDCLASSEXW wc{};
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = wnd_proc;
    wc.hInstance = hInst;
    wc.hCursor = LoadCursorW(nullptr, IDC_CROSS);
    wc.lpszClassName = kRegionClass;
    RegisterClassExW(&wc);

    int w = monitor_rc_.right - monitor_rc_.left;
    int h = monitor_rc_.bottom - monitor_rc_.top;
    hwnd_ = CreateWindowExW(
        WS_EX_LAYERED | WS_EX_TOPMOST | WS_EX_TOOLWINDOW,
        kRegionClass,
        L"",
        WS_POPUP | WS_VISIBLE,
        monitor_rc_.left, monitor_rc_.top, w, h,
        nullptr, nullptr, hInst, this);
    if (!hwnd_) return false;
    SetLayeredWindowAttributes(hwnd_, 0, 110, LWA_ALPHA);
    SetForegroundWindow(hwnd_);
    SetFocus(hwnd_);
    active_ = true;
    dragging_ = false;
    InvalidateRect(hwnd_, nullptr, TRUE);
    return true;
}

void RegionSelector::cancel() {
    if (!active_) return;
    active_ = false;
    dragging_ = false;
    if (hwnd_) {
        DestroyWindow(hwnd_);
        hwnd_ = nullptr;
    }
}

void RegionSelector::finish(bool ok, const RECT& rect) {
    auto cb = std::move(cb_);
    cancel();
    if (cb) cb(ok, rect);
}

void RegionSelector::paint(HDC hdc) {
    RECT rc{};
    GetClientRect(hwnd_, &rc);
    HBRUSH bg = CreateSolidBrush(RGB(11, 16, 25));
    FillRect(hdc, &rc, bg);
    DeleteObject(bg);

    if (dragging_) {
        RECT sel{
            std::min(start_pt_.x, cur_pt_.x),
            std::min(start_pt_.y, cur_pt_.y),
            std::max(start_pt_.x, cur_pt_.x),
            std::max(start_pt_.y, cur_pt_.y),
        };
        HBRUSH fill = CreateSolidBrush(RGB(59, 224, 206));
        FillRect(hdc, &sel, fill);
        DeleteObject(fill);

        HPEN pen = CreatePen(PS_SOLID, 2, RGB(59, 224, 206));
        HGDIOBJ old_p = SelectObject(hdc, pen);
        HGDIOBJ old_b = SelectObject(hdc, GetStockObject(NULL_BRUSH));
        Rectangle(hdc, sel.left, sel.top, sel.right, sel.bottom);
        SelectObject(hdc, old_b);
        SelectObject(hdc, old_p);
        DeleteObject(pen);

        wchar_t label[64];
        std::swprintf(label, 64, L"%ld x %ld", sel.right - sel.left, sel.bottom - sel.top);
        SetBkMode(hdc, TRANSPARENT);
        SetTextColor(hdc, RGB(255, 255, 255));
        TextOutW(hdc, sel.left + 6, std::max<LONG>(4, sel.top - 20), label, static_cast<int>(wcslen(label)));
    } else {
        SetBkMode(hdc, TRANSPARENT);
        SetTextColor(hdc, RGB(220, 240, 245));
        const wchar_t* hint = L"\x62D6\x52A8\x6846\x9009\x8981\x7FFB\x8BD1\x7684\x533A\x57DF\xFF08" L"Esc \x6216\x53F3\x952E\x53D6\x6D88\xFF09";
        DrawTextW(hdc, hint, -1, &rc, DT_CENTER | DT_VCENTER | DT_SINGLELINE);
    }
}

LRESULT CALLBACK RegionSelector::wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    RegionSelector* self = nullptr;
    if (msg == WM_NCCREATE) {
        auto* cs = reinterpret_cast<CREATESTRUCTW*>(lParam);
        self = reinterpret_cast<RegionSelector*>(cs->lpCreateParams);
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(self));
    } else {
        self = reinterpret_cast<RegionSelector*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
    }
    if (!self) return DefWindowProcW(hwnd, msg, wParam, lParam);

    switch (msg) {
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            HDC hdc = BeginPaint(hwnd, &ps);
            self->paint(hdc);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_LBUTTONDOWN:
            self->dragging_ = true;
            self->start_pt_ = {static_cast<short>(LOWORD(lParam)), static_cast<short>(HIWORD(lParam))};
            self->cur_pt_ = self->start_pt_;
            SetCapture(hwnd);
            InvalidateRect(hwnd, nullptr, FALSE);
            return 0;
        case WM_MOUSEMOVE:
            if (self->dragging_) {
                self->cur_pt_ = {static_cast<short>(LOWORD(lParam)), static_cast<short>(HIWORD(lParam))};
                InvalidateRect(hwnd, nullptr, FALSE);
            }
            return 0;
        case WM_LBUTTONUP:
            if (self->dragging_) {
                ReleaseCapture();
                self->cur_pt_ = {static_cast<short>(LOWORD(lParam)), static_cast<short>(HIWORD(lParam))};
                RECT sel{
                    self->monitor_rc_.left + std::min(self->start_pt_.x, self->cur_pt_.x),
                    self->monitor_rc_.top + std::min(self->start_pt_.y, self->cur_pt_.y),
                    self->monitor_rc_.left + std::max(self->start_pt_.x, self->cur_pt_.x),
                    self->monitor_rc_.top + std::max(self->start_pt_.y, self->cur_pt_.y),
                };
                bool ok = (sel.right - sel.left >= 24 && sel.bottom - sel.top >= 16);
                self->finish(ok, sel);
            }
            return 0;
        case WM_RBUTTONDOWN:
            self->finish(false, {});
            return 0;
        case WM_KEYDOWN:
            if (wParam == VK_ESCAPE) self->finish(false, {});
            return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

} // namespace sl
