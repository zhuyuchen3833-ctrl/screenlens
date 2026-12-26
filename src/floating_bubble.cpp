#include "floating_bubble.h"
#include <d2d1.h>
#include <algorithm>
#include <cmath>

#pragma comment(lib, "d2d1.lib")

namespace sl {

static constexpr const wchar_t* kBubbleClass = L"ScreenLensV2Bubble";

static inline D2D1_COLOR_F bcol(uint32_t rgb, float a = 1.f) {
    return D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f,
                        ((rgb >> 8) & 0xFF) / 255.f,
                        (rgb & 0xFF) / 255.f, a);
}

struct FloatingBubble::Impl {
    ID2D1Factory* d2d = nullptr;
    ID2D1DCRenderTarget* rt = nullptr;
    ID2D1SolidColorBrush* br = nullptr;

    void release_rt() {
        if (br) { br->Release(); br = nullptr; }
        if (rt) { rt->Release(); rt = nullptr; }
    }
    ~Impl() {
        release_rt();
        if (d2d) { d2d->Release(); d2d = nullptr; }
    }
    bool ensure() {
        if (!d2d && FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &d2d))) return false;
        if (!rt) {
            D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
                D2D1_RENDER_TARGET_TYPE_DEFAULT,
                D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED),
                96.f, 96.f);
            if (FAILED(d2d->CreateDCRenderTarget(&props, &rt))) return false;
            rt->SetAntialiasMode(D2D1_ANTIALIAS_MODE_PER_PRIMITIVE);
            rt->CreateSolidColorBrush(D2D1::ColorF(1, 1, 1), &br);
        }
        return rt && br;
    }
};

FloatingBubble::FloatingBubble() : impl_(new Impl()) {}

FloatingBubble::~FloatingBubble() {
    if (hwnd_) {
        DestroyWindow(hwnd_);
        hwnd_ = nullptr;
    }
    delete impl_;
    impl_ = nullptr;
}

bool FloatingBubble::create(HINSTANCE hInst, int x, int y,
                            Callback on_tap,
                            Callback on_right_click,
                            std::function<void(int, int)> on_moved) {
    on_tap_ = std::move(on_tap);
    on_right_click_ = std::move(on_right_click);
    on_moved_ = std::move(on_moved);

    WNDCLASSEXW wc{};
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = wnd_proc;
    wc.hInstance = hInst;
    wc.hCursor = LoadCursorW(nullptr, IDC_HAND);
    wc.lpszClassName = kBubbleClass;
    RegisterClassExW(&wc);

    UINT dpi = GetDpiForSystem();
    dpi_ = (dpi >= 72) ? static_cast<int>(dpi) : 96;
    size_px_ = MulDiv(62, dpi_, 96);

    int sw = GetSystemMetrics(SM_CXSCREEN);
    int sh = GetSystemMetrics(SM_CYSCREEN);
    if (x < 0 || y < 0 || x > sw - size_px_ / 2 || y > sh - size_px_ / 2) {
        x = sw - size_px_ - MulDiv(20, dpi_, 96);
        y = static_cast<int>(sh * 0.45f);
    }

    hwnd_ = CreateWindowExW(
        WS_EX_LAYERED | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
        kBubbleClass,
        L"",
        WS_POPUP,
        x, y, size_px_, size_px_,
        nullptr, nullptr, hInst, this);
    if (!hwnd_) return false;

    render();
    return true;
}

void FloatingBubble::set_visible(bool visible) {
    if (!hwnd_) return;
    visible_ = visible;
    ShowWindow(hwnd_, visible ? SW_SHOWNOACTIVATE : SW_HIDE);
    if (visible) {
        SetWindowPos(hwnd_, HWND_TOPMOST, 0, 0, 0, 0,
                     SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW);
        render();
    }
}

void FloatingBubble::set_active(bool active) {
    if (active_ == active) return;
    active_ = active;
    if (visible_) render();
}

void FloatingBubble::set_theme(const std::string& theme) {
    std::string next = (theme == "obsidian" || theme == "paper") ? theme : "mica";
    if (theme_ == next) return;
    theme_ = next;
    if (hwnd_) render();
}

void FloatingBubble::render() {
    if (!hwnd_ || !impl_->ensure()) return;
    int s = size_px_;

    HDC hdcScreen = GetDC(nullptr);
    HDC hdcMem = CreateCompatibleDC(hdcScreen);
    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = s;
    bmi.bmiHeader.biHeight = -s;
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;

    void* bits = nullptr;
    HBITMAP hbm = CreateDIBSection(hdcMem, &bmi, DIB_RGB_COLORS, &bits, nullptr, 0);
    if (!hbm || !bits) {
        if (hbm) DeleteObject(hbm);
        DeleteDC(hdcMem);
        ReleaseDC(nullptr, hdcScreen);
        return;
    }
    HGDIOBJ old = SelectObject(hdcMem, hbm);
    memset(bits, 0, static_cast<size_t>(s) * s * 4);

    // Match the 3 signature material themes from the redesigned desktop panel
    uint32_t body_hex = 0xFFFFFF;
    uint32_t ink_hex = 0x12151A;
    uint32_t idle_ring = 0x0F766E;
    uint32_t act_ring = 0x4F46E5;
    float body_alpha = (hover_ || down_) ? 0.96f : 0.88f;
    float spec_alpha = 0.65f;

    if (theme_ == "obsidian") {
        body_hex = 0x14171D;
        ink_hex = 0xF3F4F6;
        idle_ring = 0x2DD4BF;
        act_ring = 0xA5B4FC;
        body_alpha = (hover_ || down_) ? 0.96f : 0.88f;
        spec_alpha = 0.24f;
    } else if (theme_ == "paper") {
        body_hex = 0xFFFDF8;
        ink_hex = 0x1F1B17;
        idle_ring = 0x1D5C55;
        act_ring = 0xA35A1D;
        body_alpha = (hover_ || down_) ? 0.98f : 0.92f;
        spec_alpha = 0.72f;
    }

    RECT bind_rc{0, 0, s, s};
    if (SUCCEEDED(impl_->rt->BindDC(hdcMem, &bind_rc))) {
        impl_->rt->BeginDraw();
        impl_->rt->Clear(D2D1::ColorF(0, 0, 0, 0));

        float cx = s * 0.5f;
        float cy = s * 0.5f;
        float u = s / 62.f;
        float r = 22.f * u;

        // Soft multi-layer ambient shadow
        impl_->br->SetColor(bcol(0x000000, 0.14f));
        impl_->rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy + 3.2f * u), r + 4.5f * u, r + 4.5f * u), impl_->br);
        impl_->br->SetColor(bcol(0x000000, 0.20f));
        impl_->rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy + 2.0f * u), r + 2.0f * u, r + 2.0f * u), impl_->br);

        // Soft outer halo ring (always delicate, stronger on hover/active)
        uint32_t ring_hex = active_ ? act_ring : idle_ring;
        float halo_a = active_ ? 0.22f : ((hover_ || down_) ? 0.18f : 0.10f);
        impl_->br->SetColor(bcol(ring_hex, halo_a));
        impl_->rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), r + 4.2f * u, r + 4.2f * u), impl_->br);

        // Main sculpted frosted disc
        impl_->br->SetColor(bcol(body_hex, body_alpha));
        impl_->rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), r, r), impl_->br);

        // Specular top-edge inner sheen
        impl_->br->SetColor(bcol(0xFFFFFF, spec_alpha));
        impl_->rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy + 0.6f * u), r - 1.2f * u, r - 1.2f * u), impl_->br, 0.9f * u);

        // Crisp precision outer ring
        impl_->br->SetColor(bcol(ring_hex, active_ ? 0.98f : 0.90f));
        impl_->rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), r, r), impl_->br, (active_ ? 2.0f : 1.6f) * u);

        // Center ScreenLens lens glyph (calm high-contrast ink + accent dashes)
        float lr = 4.6f * u;
        impl_->br->SetColor(bcol(ink_hex, 0.95f));
        impl_->rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), lr, lr), impl_->br, 2.0f * u);

        impl_->br->SetColor(bcol(ring_hex, 1.f));
        float gap = lr + 3.0f * u;
        float out_x = 12.6f * u;
        ID2D1StrokeStyle* cap = nullptr;
        D2D1_STROKE_STYLE_PROPERTIES sp = D2D1::StrokeStyleProperties(D2D1_CAP_STYLE_ROUND, D2D1_CAP_STYLE_ROUND);
        impl_->d2d->CreateStrokeStyle(sp, nullptr, 0, &cap);
        impl_->rt->DrawLine(D2D1::Point2F(cx - out_x, cy), D2D1::Point2F(cx - gap, cy), impl_->br, 2.2f * u, cap);
        impl_->rt->DrawLine(D2D1::Point2F(cx + gap, cy), D2D1::Point2F(cx + out_x, cy), impl_->br, 2.2f * u, cap);
        if (cap) cap->Release();

        if (impl_->rt->EndDraw() == D2DERR_RECREATE_TARGET) impl_->release_rt();
    }

    RECT wr{};
    GetWindowRect(hwnd_, &wr);
    POINT dst{wr.left, wr.top};
    SIZE sz{s, s};
    POINT src{0, 0};
    BLENDFUNCTION bf{AC_SRC_OVER, 0, 255, AC_SRC_ALPHA};
    UpdateLayeredWindow(hwnd_, hdcScreen, &dst, &sz, hdcMem, &src, 0, &bf, ULW_ALPHA);

    SelectObject(hdcMem, old);
    DeleteObject(hbm);
    DeleteDC(hdcMem);
    ReleaseDC(nullptr, hdcScreen);
}

LRESULT CALLBACK FloatingBubble::wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    FloatingBubble* self = nullptr;
    if (msg == WM_NCCREATE) {
        auto* cs = reinterpret_cast<CREATESTRUCTW*>(lParam);
        self = reinterpret_cast<FloatingBubble*>(cs->lpCreateParams);
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(self));
    } else {
        self = reinterpret_cast<FloatingBubble*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
    }
    if (!self) return DefWindowProcW(hwnd, msg, wParam, lParam);

    switch (msg) {
        case WM_MOUSEMOVE: {
            if (!self->tracking_) {
                TRACKMOUSEEVENT tme{sizeof(tme), TME_LEAVE, hwnd, 0};
                TrackMouseEvent(&tme);
                self->tracking_ = true;
                self->hover_ = true;
                self->render();
            }
            if (self->down_) {
                POINT pt{};
                GetCursorPos(&pt);
                int dx = pt.x - self->down_screen_.x;
                int dy = pt.y - self->down_screen_.y;
                if (!self->dragging_ && std::hypot(dx, dy) > 5.0) {
                    self->dragging_ = true;
                }
                if (self->dragging_) {
                    int vw = GetSystemMetrics(SM_CXVIRTUALSCREEN);
                    int vh = GetSystemMetrics(SM_CYVIRTUALSCREEN);
                    int vx = GetSystemMetrics(SM_XVIRTUALSCREEN);
                    int vy = GetSystemMetrics(SM_YVIRTUALSCREEN);
                    int nx = std::clamp(static_cast<int>(self->start_win_.x) + dx, vx, vx + vw - self->size_px_);
                    int ny = std::clamp(static_cast<int>(self->start_win_.y) + dy, vy, vy + vh - self->size_px_);
                    SetWindowPos(hwnd, HWND_TOPMOST, nx, ny, 0, 0, SWP_NOSIZE | SWP_NOACTIVATE);
                }
            }
            return 0;
        }
        case WM_MOUSELEAVE:
            self->tracking_ = false;
            self->hover_ = false;
            self->render();
            return 0;
        case WM_LBUTTONDOWN: {
            self->down_ = true;
            self->dragging_ = false;
            GetCursorPos(&self->down_screen_);
            RECT wr{};
            GetWindowRect(hwnd, &wr);
            self->start_win_ = {wr.left, wr.top};
            SetCapture(hwnd);
            self->render();
            return 0;
        }
        case WM_LBUTTONUP: {
            if (self->down_) {
                ReleaseCapture();
                bool was_drag = self->dragging_;
                self->down_ = false;
                self->dragging_ = false;
                self->render();
                if (was_drag) {
                    RECT wr{};
                    GetWindowRect(hwnd, &wr);
                    if (self->on_moved_) self->on_moved_(wr.left, wr.top);
                } else if (self->on_tap_) {
                    self->on_tap_();
                }
            }
            return 0;
        }
        case WM_RBUTTONUP:
            if (self->on_right_click_) self->on_right_click_();
            return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

} // namespace sl
