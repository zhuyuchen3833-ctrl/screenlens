#include "overlay_window.h"
#include <d2d1.h>
#include <dwrite.h>
#include <algorithm>
#include <cmath>

#pragma comment(lib, "d2d1.lib")
#pragma comment(lib, "dwrite.lib")

namespace sl {

static constexpr const wchar_t* kOverlayClass = L"ScreenLensV2Overlay";

struct OverlayWindow::Impl {
    ID2D1Factory* d2d = nullptr;
    IDWriteFactory* dwrite = nullptr;
    ID2D1DCRenderTarget* rt = nullptr;
    ID2D1SolidColorBrush* brush = nullptr;

    void release_rt() {
        if (brush) { brush->Release(); brush = nullptr; }
        if (rt) { rt->Release(); rt = nullptr; }
    }
    ~Impl() {
        release_rt();
        if (dwrite) { dwrite->Release(); dwrite = nullptr; }
        if (d2d) { d2d->Release(); d2d = nullptr; }
    }
};

static LRESULT CALLBACK overlay_wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_NCHITTEST) return HTTRANSPARENT;
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

OverlayWindow::OverlayWindow() : impl_(new Impl()) {}

OverlayWindow::~OverlayWindow() {
    if (hwnd_) {
        DestroyWindow(hwnd_);
        hwnd_ = nullptr;
    }
    delete impl_;
    impl_ = nullptr;
}

bool OverlayWindow::create(HINSTANCE hInst) {
    WNDCLASSEXW wc{};
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = overlay_wnd_proc;
    wc.hInstance = hInst;
    wc.lpszClassName = kOverlayClass;
    RegisterClassExW(&wc);

    hwnd_ = CreateWindowExW(
        WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
        kOverlayClass,
        L"",
        WS_POPUP,
        0, 0, 10, 10,
        nullptr, nullptr, hInst, this);
    return hwnd_ != nullptr && ensure_resources();
}

bool OverlayWindow::ensure_resources() {
    if (!impl_->d2d) {
        if (FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &impl_->d2d))) return false;
    }
    if (!impl_->dwrite) {
        if (FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                                       reinterpret_cast<IUnknown**>(&impl_->dwrite)))) return false;
    }
    if (!impl_->rt) {
        D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
            D2D1_RENDER_TARGET_TYPE_DEFAULT,
            D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED),
            96.f, 96.f,
            D2D1_RENDER_TARGET_USAGE_NONE,
            D2D1_FEATURE_LEVEL_DEFAULT);
        if (FAILED(impl_->d2d->CreateDCRenderTarget(&props, &impl_->rt))) return false;
        impl_->rt->SetTextAntialiasMode(D2D1_TEXT_ANTIALIAS_MODE_GRAYSCALE);
        impl_->rt->CreateSolidColorBrush(D2D1::ColorF(1, 1, 1, 1), &impl_->brush);
    }
    return impl_->rt && impl_->brush;
}

static bool is_dark_rgb(uint32_t rgb) {
    int r = (rgb >> 16) & 0xFF;
    int g = (rgb >> 8) & 0xFF;
    int b = rgb & 0xFF;
    int luma = (r * 299 + g * 587 + b * 114) / 1000;
    return luma < 140;
}

static IDWriteTextLayout* fit_layout(IDWriteFactory* dw,
                                     const std::wstring& text,
                                     float max_w,
                                     float max_h,
                                     float max_px,
                                     int line_count,
                                     float& out_size) {
    bool single_line = (line_count <= 1);
    float low = single_line ? 10.f : 11.f;
    float high = std::clamp(max_px, low, 72.f);
    IDWriteTextLayout* best = nullptr;
    float best_size = low;

    auto try_size = [&](float sz, bool& fits) -> IDWriteTextLayout* {
        IDWriteTextFormat* fmt = nullptr;
        if (FAILED(dw->CreateTextFormat(L"Microsoft YaHei UI", nullptr,
                                        DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_NORMAL,
                                        DWRITE_FONT_STRETCH_NORMAL, sz, L"zh-cn", &fmt))) {
            return nullptr;
        }
        fmt->SetWordWrapping(single_line ? DWRITE_WORD_WRAPPING_NO_WRAP : DWRITE_WORD_WRAPPING_WRAP);
        fmt->SetTextAlignment(DWRITE_TEXT_ALIGNMENT_LEADING);
        fmt->SetParagraphAlignment(line_count >= 3 ? DWRITE_PARAGRAPH_ALIGNMENT_NEAR : DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
        IDWriteTextLayout* layout = nullptr;
        dw->CreateTextLayout(text.c_str(), static_cast<UINT32>(text.size()), fmt, max_w, max_h, &layout);
        fmt->Release();
        if (!layout) return nullptr;
        DWRITE_TEXT_METRICS tm{};
        layout->GetMetrics(&tm);
        fits = (tm.height <= max_h + 1.5f && tm.widthIncludingTrailingWhitespace <= max_w + 1.5f);
        return layout;
    };

    while (high - low > 0.75f) {
        float mid = (low + high) * 0.5f;
        bool fits = false;
        auto* cand = try_size(mid, fits);
        if (cand && fits) {
            if (best) best->Release();
            best = cand;
            best_size = mid;
            low = mid;
        } else {
            if (cand) cand->Release();
            high = mid;
        }
    }
    if (!best) {
        bool dummy = false;
        best = try_size(low, dummy);
        best_size = low;
    }
    out_size = best_size;
    return best;
}

void OverlayWindow::show_patches(const RECT& screen_rect,
                                 const std::vector<OverlayPatch>& patches,
                                 int glass_alpha) {
    if (!hwnd_ || patches.empty()) {
        clear();
        return;
    }
    int w = screen_rect.right - screen_rect.left;
    int h = screen_rect.bottom - screen_rect.top;
    if (w <= 0 || h <= 0) { clear(); return; }

    if (!ensure_resources()) return;
    SetWindowPos(hwnd_, HWND_TOPMOST, screen_rect.left, screen_rect.top, w, h,
                 SWP_NOACTIVATE | SWP_SHOWWINDOW);
    render_layered(w, h, patches, glass_alpha);
    visible_ = true;
}

void OverlayWindow::render_layered(int width, int height,
                                   const std::vector<OverlayPatch>& patches,
                                   int glass_alpha) {
    HDC hdcScreen = GetDC(nullptr);
    HDC hdcMem = CreateCompatibleDC(hdcScreen);

    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = width;
    bmi.bmiHeader.biHeight = -height;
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
    memset(bits, 0, static_cast<size_t>(width) * height * 4);

    RECT bind_rc{0, 0, width, height};
    if (SUCCEEDED(impl_->rt->BindDC(hdcMem, &bind_rc))) {
        impl_->rt->BeginDraw();
        impl_->rt->Clear(D2D1::ColorF(0, 0, 0, 0));

        float a = std::clamp(glass_alpha, 100, 255) / 255.f;
        for (const auto& p : patches) {
            if (p.text.empty() || p.right - p.left < 8.f || p.bottom - p.top < 8.f) continue;
            bool dark = is_dark_rgb(p.bg_rgb);
            float r = ((p.bg_rgb >> 16) & 0xFF) / 255.f;
            float g = ((p.bg_rgb >> 8) & 0xFF) / 255.f;
            float b = (p.bg_rgb & 0xFF) / 255.f;

            // Subtle frosted-glass fill + hairline border matching ScreenLens v2
            D2D1_ROUNDED_RECT rr = D2D1::RoundedRect(
                D2D1::RectF(p.left, p.top, p.right, p.bottom), 6.f, 6.f);

            impl_->brush->SetColor(D2D1::ColorF(r, g, b, a));
            impl_->rt->FillRoundedRectangle(rr, impl_->brush);

            impl_->brush->SetColor(dark ? D2D1::ColorF(1.f, 1.f, 1.f, 0.27f)
                                        : D2D1::ColorF(0.f, 0.f, 0.f, 0.14f));
            impl_->rt->DrawRoundedRectangle(rr, impl_->brush, 1.0f);

            float pad_x = 8.f;
            float usable_w = (std::max)(12.f, (p.right - p.left) - pad_x * 2.f);
            float usable_h = (std::max)(10.f, (p.bottom - p.top) - 4.f);
            float fitted_sz = 12.f;
            auto* layout = fit_layout(impl_->dwrite, p.text, usable_w, usable_h, p.max_text_px, p.line_count, fitted_sz);
            if (layout) {
                impl_->brush->SetColor(dark ? D2D1::ColorF(1.f, 1.f, 1.f, 0.99f)
                                            : D2D1::ColorF(0.06f, 0.09f, 0.16f, 0.99f));
                impl_->rt->DrawTextLayout(D2D1::Point2F(p.left + pad_x, p.top + 2.f),
                                          layout, impl_->brush, D2D1_DRAW_TEXT_OPTIONS_CLIP);
                layout->Release();
            }
        }
        HRESULT hr = impl_->rt->EndDraw();
        if (hr == D2DERR_RECREATE_TARGET) {
            impl_->release_rt();
        }
    }

    RECT wr{};
    GetWindowRect(hwnd_, &wr);
    POINT dst{wr.left, wr.top};
    SIZE sz{width, height};
    POINT src{0, 0};
    BLENDFUNCTION bf{};
    bf.BlendOp = AC_SRC_OVER;
    bf.SourceConstantAlpha = 255;
    bf.AlphaFormat = AC_SRC_ALPHA;
    UpdateLayeredWindow(hwnd_, hdcScreen, &dst, &sz, hdcMem, &src, 0, &bf, ULW_ALPHA);

    SelectObject(hdcMem, old);
    DeleteObject(hbm);
    DeleteDC(hdcMem);
    ReleaseDC(nullptr, hdcScreen);
}

void OverlayWindow::clear() {
    if (!hwnd_ || !visible_) return;
    visible_ = false;
    ShowWindow(hwnd_, SW_HIDE);
}

} // namespace sl
