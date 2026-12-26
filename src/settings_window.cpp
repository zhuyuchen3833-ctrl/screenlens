#include "settings_window.h"
#include "rapid_ocr.h"
#include "utf8.h"
#include "win_ocr.h"

#include <commctrl.h>
#include <d2d1.h>
#include <dwrite.h>
#include <dwmapi.h>
#include <shellapi.h>
#include <algorithm>
#include <cmath>

#pragma comment(lib, "d2d1.lib")
#pragma comment(lib, "dwrite.lib")
#pragma comment(lib, "dwmapi.lib")
#pragma comment(lib, "comctl32.lib")

namespace sl {

static constexpr const wchar_t* kSettingsClass = L"ScreenLensV2Settings";
static constexpr UINT WM_TRAY = WM_APP + 20;
static constexpr UINT IDI_SCREENLENS = 101;
static constexpr int HK_FULL = 1;
static constexpr int HK_REGION = 2;

static constexpr int WIN_LOGICAL_W = 660;
static constexpr int WIN_LOGICAL_H = 446;
static constexpr float RAIL_W = 172.f;

enum MenuId : UINT {
    ID_TRAY_SHOW = 301,
    ID_TRAY_FULL,
    ID_TRAY_REGION,
    ID_TRAY_CLEAR,
    ID_TRAY_BUBBLE,
    ID_TRAY_EXIT,
    ID_LANG_BASE = 400,
    ID_OFFLINE_EN = 450,
    ID_OFFLINE_JA = 451,
};

struct ThemePalette {
    bool is_dark;
    uint32_t bg;
    uint32_t rail;
    uint32_t card;
    uint32_t card_hi;
    uint32_t track;
    uint32_t hover;
    uint32_t rim;
    uint32_t rim_hi;
    uint32_t specular;
    float specular_a;
    uint32_t text;
    uint32_t text_2;
    uint32_t muted;
    uint32_t accent;
    uint32_t accent_top;
    uint32_t accent_bot;
    uint32_t accent_soft;
    float accent_soft_a;
    uint32_t accent_fg;
    uint32_t active;
    uint32_t active_soft;
    float active_soft_a;
    uint32_t danger;
    uint32_t toggle_off;
};

static ThemePalette get_palette(const std::string& theme) {
    if (theme == "obsidian") {
        return {
            true,
            0x111318, // bg
            0x0D0F13, // rail
            0x191C23, // card
            0x21252E, // card_hi
            0x0B0D11, // track
            0x252A35, // hover
            0x272C36, // rim
            0x363D4B, // rim_hi
            0xFFFFFF, 0.08f, // specular
            0xF3F4F6, // text
            0xC9CED8, // text_2
            0x848C9C, // muted
            0x2DD4BF, // accent
            0x43E0CC, // accent_top
            0x1FB8A6, // accent_bot
            0x2DD4BF, 0.14f, // accent_soft
            0x05201E, // accent_fg
            0xA5B4FC, // active
            0x818CF8, 0.18f, // active_soft
            0xF87171, // danger
            0x2E3440, // toggle_off
        };
    }
    if (theme == "paper") {
        return {
            false,
            0xEFEBE2, // bg
            0xE6E0D4, // rail
            0xFCFBF7, // card
            0xFFFFFF, // card_hi
            0xE3DDD0, // track
            0xEAE4D8, // hover
            0xD9D2C4, // rim
            0xC4BBA9, // rim_hi
            0xFFFFFF, 0.90f, // specular
            0x1F1B17, // text
            0x4A433B, // text_2
            0x786E62, // muted
            0x1D5C55, // accent
            0x256E66, // accent_top
            0x1A524C, // accent_bot
            0x1D5C55, 0.11f, // accent_soft
            0xFDFCF8, // accent_fg
            0xA35A1D, // active
            0xB46622, 0.14f, // active_soft
            0xB91C1C, // danger
            0xC9C1B2, // toggle_off
        };
    }
    // Default: "mica" (Light Mica frosted silver)
    return {
        false,
        0xECEFF3, // bg
        0xE4E8EE, // rail
        0xFFFFFF, // card
        0xFFFFFF, // card_hi
        0xDFE4EC, // track
        0xE9EDF3, // hover
        0xD5DBE4, // rim
        0xBDC5D1, // rim_hi
        0xFFFFFF, 0.95f, // specular
        0x12151A, // text
        0x3B4252, // text_2
        0x646E7E, // muted
        0x0F766E, // accent
        0x158B81, // accent_top
        0x0D6F67, // accent_bot
        0x0F766E, 0.10f, // accent_soft
        0xFFFFFF, // accent_fg
        0x4F46E5, // active
        0x4F46E5, 0.12f, // active_soft
        0xDC2626, // danger
        0xC7CDD7, // toggle_off
    };
}

static inline D2D1_COLOR_F col(uint32_t rgb, float a = 1.f) {
    return D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f,
                        ((rgb >> 8) & 0xFF) / 255.f,
                        (rgb & 0xFF) / 255.f, a);
}

static inline COLORREF to_colorref(uint32_t rgb) {
    return RGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
}

struct SettingsWindow::Impl {
    ID2D1Factory* d2d = nullptr;
    IDWriteFactory* dw = nullptr;
    ID2D1HwndRenderTarget* rt = nullptr;
    ID2D1SolidColorBrush* br = nullptr;
    ID2D1StrokeStyle* round_cap = nullptr;

    IDWriteTextFormat* f_brand = nullptr;
    IDWriteTextFormat* f_h1 = nullptr;
    IDWriteTextFormat* f_sub = nullptr;
    IDWriteTextFormat* f_nav = nullptr;
    IDWriteTextFormat* f_btn = nullptr;
    IDWriteTextFormat* f_hint = nullptr;
    IDWriteTextFormat* f_body = nullptr;
    IDWriteTextFormat* f_small = nullptr;
    IDWriteTextFormat* f_chip = nullptr;
    IDWriteTextFormat* f_ver = nullptr;

    void release_rt() {
        if (br) { br->Release(); br = nullptr; }
        if (rt) { rt->Release(); rt = nullptr; }
    }
    ~Impl() {
        release_rt();
        auto rel = [](auto*& p) { if (p) { p->Release(); p = nullptr; } };
        rel(round_cap);
        rel(f_brand); rel(f_h1); rel(f_sub); rel(f_nav); rel(f_btn);
        rel(f_hint); rel(f_body); rel(f_small); rel(f_chip); rel(f_ver);
        rel(dw); rel(d2d);
    }

    bool init_factories() {
        if (!d2d && FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &d2d))) return false;
        if (!dw && FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                                              reinterpret_cast<IUnknown**>(&dw)))) return false;
        if (!round_cap) {
            D2D1_STROKE_STYLE_PROPERTIES sp = D2D1::StrokeStyleProperties(
                D2D1_CAP_STYLE_ROUND, D2D1_CAP_STYLE_ROUND, D2D1_CAP_STYLE_ROUND, D2D1_LINE_JOIN_ROUND);
            d2d->CreateStrokeStyle(sp, nullptr, 0, &round_cap);
        }
        auto mk = [&](float sz, DWRITE_FONT_WEIGHT w, DWRITE_TEXT_ALIGNMENT ha = DWRITE_TEXT_ALIGNMENT_LEADING) -> IDWriteTextFormat* {
            IDWriteTextFormat* f = nullptr;
            dw->CreateTextFormat(L"Microsoft YaHei UI", nullptr, w, DWRITE_FONT_STYLE_NORMAL,
                                 DWRITE_FONT_STRETCH_NORMAL, sz, L"zh-cn", &f);
            if (f) {
                f->SetTextAlignment(ha);
                f->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
                f->SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP);
            }
            return f;
        };
        if (!f_brand) {
            f_brand = mk(14.5f, DWRITE_FONT_WEIGHT_SEMI_BOLD);
            f_h1 = mk(18.f, DWRITE_FONT_WEIGHT_SEMI_BOLD);
            f_sub = mk(11.8f, DWRITE_FONT_WEIGHT_NORMAL);
            f_nav = mk(12.5f, DWRITE_FONT_WEIGHT_MEDIUM);
            f_btn = mk(13.5f, DWRITE_FONT_WEIGHT_SEMI_BOLD);
            f_hint = mk(11.5f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_TRAILING);
            f_body = mk(13.f, DWRITE_FONT_WEIGHT_MEDIUM);
            f_small = mk(11.5f, DWRITE_FONT_WEIGHT_NORMAL);
            f_chip = mk(11.5f, DWRITE_FONT_WEIGHT_MEDIUM, DWRITE_TEXT_ALIGNMENT_CENTER);
            f_ver = mk(11.f, DWRITE_FONT_WEIGHT_NORMAL);
        }
        return true;
    }

    bool ensure_rt(HWND hwnd, int dpi) {
        if (!init_factories()) return false;
        if (!rt) {
            RECT rc{};
            GetClientRect(hwnd, &rc);
            D2D1_SIZE_U sz = D2D1::SizeU((std::max<LONG>)(1, rc.right), (std::max<LONG>)(1, rc.bottom));
            D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties();
            props.dpiX = static_cast<float>(dpi);
            props.dpiY = static_cast<float>(dpi);
            if (FAILED(d2d->CreateHwndRenderTarget(props, D2D1::HwndRenderTargetProperties(hwnd, sz), &rt))) {
                return false;
            }
            rt->SetAntialiasMode(D2D1_ANTIALIAS_MODE_PER_PRIMITIVE);
            rt->SetTextAntialiasMode(D2D1_TEXT_ANTIALIAS_MODE_CLEARTYPE);
            rt->CreateSolidColorBrush(col(0x000000), &br);
        }
        return rt && br;
    }

    void rrect(float x, float y, float w, float h, float r, uint32_t fill, float fa = 1.f,
               uint32_t stroke = 0, float sa = 0.f, float sw = 1.f) {
        D2D1_ROUNDED_RECT rr = D2D1::RoundedRect(D2D1::RectF(x, y, x + w, y + h), r, r);
        if (fa > 0.f) {
            br->SetColor(col(fill, fa));
            rt->FillRoundedRectangle(rr, br);
        }
        if (sa > 0.f && sw > 0.f) {
            br->SetColor(col(stroke, sa));
            rt->DrawRoundedRectangle(rr, br, sw);
        }
    }

    void plate(float x, float y, float w, float h, float r, const ThemePalette& p, bool elevated = false) {
        // Soft ambient drop shadow
        rrect(x, y + 2.f, w, h, r, 0x000000, p.is_dark ? 0.30f : 0.055f);
        rrect(x, y + 1.f, w, h, r, 0x000000, p.is_dark ? 0.18f : 0.035f);
        // Main fill + rim
        rrect(x, y, w, h, r, elevated ? p.card_hi : p.card, 1.f, p.rim, 1.f, 1.f);
        // Specular top-edge inner lip
        br->SetColor(col(p.specular, p.specular_a));
        rt->DrawLine(D2D1::Point2F(x + r, y + 1.f), D2D1::Point2F(x + w - r, y + 1.f), br, 1.f);
    }

    void grad_cta(float x, float y, float w, float h, float r, const ThemePalette& p, bool hover, bool press) {
        // Subtle colored ambient shadow
        rrect(x, y + (press ? 1.f : 4.f), w, h, r, p.accent_bot, p.is_dark ? 0.34f : 0.24f);
        D2D1_GRADIENT_STOP stops[2] = {
            {0.f, col(hover ? p.accent : p.accent_top)},
            {1.f, col(press ? p.accent_bot : (hover ? p.accent_top : p.accent_bot))},
        };
        ID2D1GradientStopCollection* gsc = nullptr;
        ID2D1LinearGradientBrush* lgb = nullptr;
        D2D1_ROUNDED_RECT rr = D2D1::RoundedRect(D2D1::RectF(x, y, x + w, y + h), r, r);
        if (SUCCEEDED(rt->CreateGradientStopCollection(stops, 2, &gsc)) &&
            SUCCEEDED(rt->CreateLinearGradientBrush(
                D2D1::LinearGradientBrushProperties(D2D1::Point2F(x, y), D2D1::Point2F(x, y + h)),
                gsc, &lgb))) {
            rt->FillRoundedRectangle(rr, lgb);
        } else {
            rrect(x, y, w, h, r, p.accent, 1.f);
        }
        if (lgb) lgb->Release();
        if (gsc) gsc->Release();
        // Top inner specular highlight
        br->SetColor(col(0xFFFFFF, p.is_dark ? 0.36f : 0.28f));
        rt->DrawLine(D2D1::Point2F(x + r, y + 1.f), D2D1::Point2F(x + w - r, y + 1.f), br, 1.f);
    }

    void text(const std::wstring& s, float x, float y, float w, float h,
              IDWriteTextFormat* f, uint32_t rgb, float a = 1.f,
              DWRITE_TEXT_ALIGNMENT align = DWRITE_TEXT_ALIGNMENT_LEADING) {
        if (!f || s.empty()) return;
        DWRITE_TEXT_ALIGNMENT old = f->GetTextAlignment();
        f->SetTextAlignment(align);
        br->SetColor(col(rgb, a));
        rt->DrawTextW(s.c_str(), static_cast<UINT32>(s.size()), f,
                      D2D1::RectF(x, y, x + w, y + h), br, D2D1_DRAW_TEXT_OPTIONS_CLIP);
        f->SetTextAlignment(old);
    }

    void draw_brand_squircle(float x, float y, float sz, const ThemePalette& p) {
        grad_cta(x, y, sz, sz, 9.5f, p, false, false);
        float s = sz / 24.f;
        br->SetColor(col(p.accent_fg));
        auto ln = [&](float x1, float y1, float x2, float y2) {
            rt->DrawLine(D2D1::Point2F(x + x1 * s, y + y1 * s),
                         D2D1::Point2F(x + x2 * s, y + y2 * s), br, 1.9f, round_cap);
        };
        ln(5.5f, 5.5f, 8.8f, 5.5f); ln(5.5f, 5.5f, 5.5f, 8.8f);
        ln(15.2f, 5.5f, 18.5f, 5.5f); ln(18.5f, 5.5f, 18.5f, 8.8f);
        ln(5.5f, 18.5f, 8.8f, 18.5f); ln(5.5f, 15.2f, 5.5f, 18.5f);
        ln(15.2f, 18.5f, 18.5f, 18.5f); ln(18.5f, 15.2f, 18.5f, 18.5f);
        rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(x + 12 * s, y + 12 * s), 3.2f * s, 3.2f * s), br, 1.9f);
    }

    void draw_nav_icon(int idx, float cx, float cy, uint32_t rgb) {
        br->SetColor(col(rgb));
        if (idx == 0) {
            // 2x2 grid icon
            for (int r = 0; r < 2; ++r)
                for (int c = 0; c < 2; ++c)
                    rt->DrawRoundedRectangle(
                        D2D1::RoundedRect(D2D1::RectF(cx - 5.5f + c * 6.5f, cy - 5.5f + r * 6.5f,
                                                      cx - 1.f + c * 6.5f, cy - 1.f + r * 6.5f), 1.f, 1.f),
                        br, 1.4f);
        } else if (idx == 1) {
            // Engine / sunburst icon
            rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), 3.2f, 3.2f), br, 1.5f);
            for (int i = 0; i < 8; ++i) {
                float a = i * 3.1415926f / 4.f;
                rt->DrawLine(D2D1::Point2F(cx + std::cos(a) * 5.0f, cy + std::sin(a) * 5.0f),
                             D2D1::Point2F(cx + std::cos(a) * 6.8f, cy + std::sin(a) * 6.8f),
                             br, 1.4f, round_cap);
            }
        } else {
            // Sliders icon
            float ys[3] = {cy - 4.2f, cy, cy + 4.2f};
            float kx[3] = {cx - 2.f, cx + 2.5f, cx - 0.5f};
            for (int i = 0; i < 3; ++i) {
                rt->DrawLine(D2D1::Point2F(cx - 6.f, ys[i]), D2D1::Point2F(cx + 6.f, ys[i]), br, 1.3f, round_cap);
                br->SetColor(col(rgb));
                rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(kx[i], ys[i]), 1.9f, 1.9f), br);
            }
        }
    }

    void draw_switch(float x, float y, bool on, bool hover, const ThemePalette& p) {
        float w = 40.f, h = 22.f;
        uint32_t track = on ? p.accent : (hover ? p.rim_hi : p.toggle_off);
        rrect(x, y, w, h, h * 0.5f, track, 1.f);
        if (!on) {
            rrect(x, y, w, h, h * 0.5f, 0, 0.f, p.rim, 0.8f, 1.f);
        }
        float kx = on ? (x + w - 11.f) : (x + 11.f);
        br->SetColor(col(0x000000, 0.18f));
        rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(kx, y + h * 0.5f + 1.f), 8.2f, 8.2f), br);
        br->SetColor(col(0xFFFFFF));
        rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(kx, y + h * 0.5f), 8.2f, 8.2f), br);
    }

    void draw_mini_bubble(float cx, float cy, const ThemePalette& p, bool active) {
        uint32_t ring = active ? p.active : p.accent;
        rrect(cx - 18, cy - 17, 36, 36, 18, 0x000000, p.is_dark ? 0.28f : 0.06f);
        br->SetColor(col(p.card_hi));
        rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), 17.f, 17.f), br);
        br->SetColor(col(ring));
        rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), 17.f, 17.f), br, 1.6f);
        br->SetColor(col(p.text));
        rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(cx, cy), 4.f, 4.f), br, 1.7f);
        br->SetColor(col(ring));
        rt->DrawLine(D2D1::Point2F(cx - 10.5f, cy), D2D1::Point2F(cx - 6.5f, cy), br, 1.8f, round_cap);
        rt->DrawLine(D2D1::Point2F(cx + 6.5f, cy), D2D1::Point2F(cx + 10.5f, cy), br, 1.8f, round_cap);
    }
};

static std::string get_edit_text(HWND h) {
    int len = GetWindowTextLengthW(h);
    if (len <= 0) return {};
    std::wstring buf(static_cast<size_t>(len + 1), L'\0');
    GetWindowTextW(h, buf.data(), len + 1);
    buf.resize(static_cast<size_t>(len));
    return wide_to_utf8(buf);
}

static void set_edit_text(HWND h, const std::string& utf8) {
    SetWindowTextW(h, utf8_to_wide(utf8).c_str());
}

SettingsWindow::SettingsWindow() : impl_(new Impl()) {
    last_status_ = "\xE5\xB0\xB1\xE7\xBB\xAA";
}

SettingsWindow::~SettingsWindow() {
    if (hwnd_) {
        UnregisterHotKey(hwnd_, HK_FULL);
        UnregisterHotKey(hwnd_, HK_REGION);
    }
    hooks_.uninstall();
    remove_tray_icon();
    if (edit_font_) DeleteObject(edit_font_);
    if (edit_bg_brush_) DeleteObject(edit_bg_brush_);
    delete impl_;
    impl_ = nullptr;
}

void SettingsWindow::apply_dwm_theme() {
    if (!hwnd_) return;
    auto cfg = service_.config();
    auto p = get_palette(cfg.ui_theme);
    BOOL dark = p.is_dark ? TRUE : FALSE;
    DwmSetWindowAttribute(hwnd_, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */, &dark, sizeof(dark));
    COLORREF cap = to_colorref(p.rail);
    DwmSetWindowAttribute(hwnd_, 35 /* DWMWA_CAPTION_COLOR */, &cap, sizeof(cap));
    COLORREF bd = to_colorref(p.rim);
    DwmSetWindowAttribute(hwnd_, 34 /* DWMWA_BORDER_COLOR */, &bd, sizeof(bd));
}

void SettingsWindow::refresh_edit_brush() {
    auto cfg = service_.config();
    auto p = get_palette(cfg.ui_theme);
    edit_text_rgb_ = to_colorref(p.text);
    edit_bg_rgb_ = to_colorref(p.track);
    if (edit_bg_brush_) DeleteObject(edit_bg_brush_);
    edit_bg_brush_ = CreateSolidBrush(edit_bg_rgb_);
    if (edit_key_) InvalidateRect(edit_key_, nullptr, TRUE);
    if (edit_url_) InvalidateRect(edit_url_, nullptr, TRUE);
    if (edit_model_) InvalidateRect(edit_model_, nullptr, TRUE);
}

bool SettingsWindow::create(HINSTANCE hInst) {
    hInst_ = hInst;
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    icon_ = LoadIconW(hInst, MAKEINTRESOURCEW(IDI_SCREENLENS));

    WNDCLASSEXW wc{};
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = wnd_proc;
    wc.hInstance = hInst;
    wc.hIcon = icon_;
    wc.hIconSm = icon_;
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.lpszClassName = kSettingsClass;
    RegisterClassExW(&wc);

    DWORD style = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX;
    hwnd_ = CreateWindowExW(0, kSettingsClass, L"ScreenLens", style,
                            CW_USEDEFAULT, CW_USEDEFAULT, WIN_LOGICAL_W, WIN_LOGICAL_H,
                            nullptr, nullptr, hInst, this);
    if (!hwnd_) return false;

    UINT dpi = GetDpiForWindow(hwnd_);
    dpi_ = (dpi >= 72) ? static_cast<int>(dpi) : 96;

    RECT wr{0, 0, MulDiv(WIN_LOGICAL_W, dpi_, 96), MulDiv(WIN_LOGICAL_H, dpi_, 96)};
    AdjustWindowRectExForDpi(&wr, style, FALSE, 0, static_cast<UINT>(dpi_));
    int ww = wr.right - wr.left;
    int wh = wr.bottom - wr.top;
    int sx = (GetSystemMetrics(SM_CXSCREEN) - ww) / 2;
    int sy = (GetSystemMetrics(SM_CYSCREEN) - wh) / 2;
    SetWindowPos(hwnd_, nullptr, sx, sy, ww, wh, SWP_NOZORDER);

    edit_font_ = CreateFontW(-MulDiv(12, dpi_, 96), 0, 0, 0, FW_NORMAL, 0, 0, 0,
                             DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");

    for (const auto& l : list_installed_ocr_languages()) {
        cached_ocr_langs_.push_back(l.tag);
        if (l.tag.rfind("ja", 0) == 0) has_ja_ocr_ = true;
    }

    auto cfg = service_.config();
    std::wstring pdir = cfg.packs_dir.empty() ? default_packs_dir() : utf8_to_wide(cfg.packs_dir);
    has_bundled_ja_ocr_ = has_bundled_ocr("ja", pdir);

    apply_dwm_theme();
    refresh_edit_brush();

    overlay_.create(hInst);
    service_.attach_notify_window(hwnd_);
    hooks_.set_active_check([this]() { return overlay_.is_visible(); });
    hooks_.set_enabled(cfg.dismiss_on_wheel, cfg.dismiss_on_click, cfg.dismiss_on_window_switch);
    hooks_.install(hInst, hwnd_, [this](const char* r) { clear_overlay(r); });

    bubble_.create(
        hInst, cfg.bubble_x, cfg.bubble_y,
        [this]() {
            if (busy_ || overlay_.is_visible()) clear_overlay("bubble_cancel");
            else trigger_fullscreen();
        },
        [this]() { show_tray_menu(); },
        [this](int bx, int by) {
            auto c = service_.config();
            c.bubble_x = bx;
            c.bubble_y = by;
            service_.set_config(c);
        });
    bubble_.set_theme(cfg.ui_theme);
    hooks_.set_ignore_hwnd_2(bubble_.hwnd());
    bubble_.set_visible(cfg.show_bubble);

    layout_hits();
    create_edits();
    sync_edits_from_config();
    update_edit_visibility();
    register_hotkeys();
    add_tray_icon();
    return true;
}

void SettingsWindow::show(bool focus) {
    ShowWindow(hwnd_, focus ? SW_SHOW : SW_SHOWNOACTIVATE);
    if (focus) SetForegroundWindow(hwnd_);
}

void SettingsWindow::layout_hits() {
    hits_.clear();
    auto add = [&](HitId id, float x, float y, float w, float h) {
        hits_.push_back({id, x, y, w, h});
    };

    // Left sidebar nav (x=14, w=144)
    add(HIT_NAV_OVERVIEW, 14, 78, 144, 36);
    add(HIT_NAV_ENGINE, 14, 120, 144, 36);
    add(HIT_NAV_PREFS, 14, 162, 144, 36);

    // Content column starts at x=200, width=432
    // TAB 0: OVERVIEW
    add(HIT_BTN_FULL, 200, 96, 250, 54);
    add(HIT_BTN_REGION, 462, 96, 170, 54);
    add(HIT_LINK_ENGINE, 480, 180, 136, 24);
    add(HIT_SRC_LANG, 216, 212, 176, 40);
    add(HIT_BTN_SWAP, 400, 212, 32, 40);
    add(HIT_DST_LANG, 440, 212, 176, 40);
    add(HIT_SW_BUBBLE_QUICK, 574, 336, 44, 30);

    // TAB 1: ENGINE
    add(HIT_SEG_ONLINE, 203, 99, 213, 34);
    add(HIT_SEG_OFFLINE, 416, 99, 213, 34);
    float px = 200.f;
    const float pws[5] = {78.f, 82.f, 82.f, 64.f, 94.f};
    for (int i = 0; i < 5; ++i) {
        add(static_cast<HitId>(HIT_PRESET_0 + i), px, 152, pws[i], 30);
        px += pws[i] + 8.f;
    }
    add(HIT_BTN_SAVE_API, 542, 224, 74, 34);
    add(HIT_TOGGLE_ADVANCED, 216, 272, 260, 26);

    // Offline pack rows
    add(HIT_PACK_EN_ZH, 200, 152, 432, 66);
    add(HIT_PACK_JA_ZH, 200, 219, 432, 66);

    // TAB 2: PREFS
    add(HIT_SW_WHEEL, 572, 111, 44, 28);
    add(HIT_SW_CLICK, 572, 165, 44, 28);
    add(HIT_SW_SWITCH, 572, 219, 44, 28);
    add(HIT_SW_BUBBLE, 572, 273, 44, 28);
    add(HIT_THEME_MICA, 355, 333, 86, 30);
    add(HIT_THEME_OBSIDIAN, 445, 333, 86, 30);
    add(HIT_THEME_PAPER, 535, 333, 86, 30);
    add(HIT_BTN_CLEAR_CACHE, 520, 390, 112, 26);
}

LRESULT CALLBACK SettingsWindow::edit_subclass_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam, UINT_PTR uid, DWORD_PTR data) {
    auto* self = reinterpret_cast<SettingsWindow*>(data);
    if (msg == WM_SETFOCUS) {
        self->focused_edit_ = static_cast<int>(uid);
        InvalidateRect(self->hwnd_, nullptr, FALSE);
    } else if (msg == WM_KILLFOCUS) {
        if (self->focused_edit_ == static_cast<int>(uid)) self->focused_edit_ = -1;
        InvalidateRect(self->hwnd_, nullptr, FALSE);
    } else if (msg == WM_KEYDOWN && wParam == VK_RETURN) {
        self->on_click(HIT_BTN_SAVE_API);
        return 0;
    }
    return DefSubclassProc(hwnd, msg, wParam, lParam);
}

void SettingsWindow::create_edits() {
    auto mk = [&](float lx, float ly, float lw, float lh, UINT_PTR uid, DWORD extra = 0) -> HWND {
        int x = MulDiv(static_cast<int>(std::lround(lx)), dpi_, 96);
        int y = MulDiv(static_cast<int>(std::lround(ly)), dpi_, 96);
        int w = MulDiv(static_cast<int>(std::lround(lw)), dpi_, 96);
        int h = MulDiv(static_cast<int>(std::lround(lh)), dpi_, 96);
        HWND e = CreateWindowExW(0, L"EDIT", L"",
                                 WS_CHILD | ES_AUTOHSCROLL | WS_TABSTOP | extra,
                                 x, y, w, h, hwnd_, reinterpret_cast<HMENU>(600 + uid), hInst_, nullptr);
        SendMessageW(e, WM_SETFONT, reinterpret_cast<WPARAM>(edit_font_), TRUE);
        SetWindowSubclass(e, edit_subclass_proc, uid, reinterpret_cast<DWORD_PTR>(this));
        return e;
    };
    edit_key_ = mk(224, 232, 302, 18, 0, ES_PASSWORD);
    edit_url_ = mk(224, 312, 184, 18, 1);
    edit_model_ = mk(426, 312, 184, 18, 2);
    SendMessageW(edit_key_, EM_SETCUEBANNER, TRUE, reinterpret_cast<LPARAM>(L"\x7C98\x8D34 sk-... \x5BC6\x94A5"));
}

void SettingsWindow::update_edit_visibility() {
    auto cfg = service_.config();
    bool show_online = (active_tab_ == NAV_ENGINE && cfg.engine == EngineMode::Online);
    ShowWindow(edit_key_, show_online ? SW_SHOW : SW_HIDE);
    ShowWindow(edit_url_, (show_online && show_advanced_api_) ? SW_SHOW : SW_HIDE);
    ShowWindow(edit_model_, (show_online && show_advanced_api_) ? SW_SHOW : SW_HIDE);
    InvalidateRect(hwnd_, nullptr, FALSE);
}

void SettingsWindow::sync_edits_from_config() {
    auto cfg = service_.config();
    set_edit_text(edit_key_, cfg.api_key);
    set_edit_text(edit_url_, cfg.api_base_url);
    set_edit_text(edit_model_, cfg.api_model);
}

void SettingsWindow::pull_edits_into_config(AppConfig& cfg) {
    cfg.api_key = trim_utf8(get_edit_text(edit_key_));
    cfg.api_base_url = trim_utf8(get_edit_text(edit_url_));
    cfg.api_model = trim_utf8(get_edit_text(edit_model_));
}

SettingsWindow::HitId SettingsWindow::hit_test(float lx, float ly) const {
    auto cfg = service_.config();
    bool online = (cfg.engine == EngineMode::Online);
    for (const auto& r : hits_) {
        // Sidebar always active
        if (r.id >= HIT_NAV_OVERVIEW && r.id <= HIT_NAV_PREFS) {
            if (r.contains(lx, ly)) return r.id;
            continue;
        }
        if (active_tab_ == NAV_OVERVIEW) {
            if (r.id >= HIT_BTN_FULL && r.id <= HIT_SW_BUBBLE_QUICK && r.contains(lx, ly)) return r.id;
        } else if (active_tab_ == NAV_ENGINE) {
            if (r.id == HIT_SEG_ONLINE || r.id == HIT_SEG_OFFLINE) {
                if (r.contains(lx, ly)) return r.id;
            } else if (online && r.id >= HIT_PRESET_0 && r.id <= HIT_TOGGLE_ADVANCED) {
                if (r.contains(lx, ly)) return r.id;
            } else if (!online && (r.id == HIT_PACK_EN_ZH || r.id == HIT_PACK_JA_ZH)) {
                if (r.contains(lx, ly)) return r.id;
            }
        } else if (active_tab_ == NAV_PREFS) {
            if (r.id >= HIT_SW_WHEEL && r.id <= HIT_BTN_CLEAR_CACHE && r.contains(lx, ly)) return r.id;
        }
    }
    return HIT_NONE;
}

void SettingsWindow::paint_d2d() {
    if (!impl_->ensure_rt(hwnd_, dpi_)) return;
    auto& g = *impl_;
    auto cfg = service_.config();
    auto p = get_palette(cfg.ui_theme);
    bool online = (cfg.engine == EngineMode::Online);

    auto hov = [&](HitId id) { return hover_id_ == id; };
    auto prs = [&](HitId id) { return press_id_ == id; };

    g.rt->BeginDraw();
    g.rt->Clear(col(p.bg));

    // ============ LEFT SIDEBAR RAIL ============
    g.br->SetColor(col(p.rail));
    g.rt->FillRectangle(D2D1::RectF(0, 0, RAIL_W, static_cast<float>(WIN_LOGICAL_H)), g.br);
    g.br->SetColor(col(p.rim));
    g.rt->DrawLine(D2D1::Point2F(RAIL_W, 0), D2D1::Point2F(RAIL_W, static_cast<float>(WIN_LOGICAL_H)), g.br, 1.f);

    // Brand lockup
    g.draw_brand_squircle(20, 20, 32, p);
    g.text(L"ScreenLens", 60, 19, 98, 20, g.f_brand, p.text);
    g.text(L"v0.2.1", 60, 38, 60, 14, g.f_ver, p.muted);

    // Nav items
    const wchar_t* nav_labels[3] = {
        L"\x6982\x89C8",
        L"\x5F15\x64CE\x4E0E\x6A21\x578B",
        L"\x504F\x597D\x8BBE\x7F6E",
    };
    const HitId nav_ids[3] = {HIT_NAV_OVERVIEW, HIT_NAV_ENGINE, HIT_NAV_PREFS};
    for (int i = 0; i < 3; ++i) {
        float ny = 78.f + i * 42.f;
        bool sel = (static_cast<int>(active_tab_) == i);
        if (sel) {
            g.plate(14, ny, 144, 36, 10, p, true);
        } else if (hov(nav_ids[i])) {
            g.rrect(14, ny, 144, 36, 10, p.hover, 1.f);
        }
        uint32_t fg = sel ? p.text : p.muted;
        g.draw_nav_icon(i, 33, ny + 18, sel ? p.accent : p.muted);
        g.text(nav_labels[i], 50, ny, 100, 36, g.f_nav, fg);
    }

    // Bottom live status chip in sidebar
    g.rrect(14, 392, 144, 36, 10, p.track, 1.f);
    bool ov_vis = overlay_.is_visible();
    uint32_t dot_col = last_status_err_ ? p.danger : ((busy_ || ov_vis) ? p.active : p.accent);
    std::wstring st_txt = last_status_err_ ? L"\x5F02\x5E38"
                        : busy_ ? L"\x7FFB\x8BD1\x4E2D"
                        : ov_vis ? L"\x8BD1\x6587\x663E\x793A"
                        : L"\x5F85\x547D\x4E2D";
    g.br->SetColor(col(dot_col));
    g.rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(28.f, 410.f), 3.6f, 3.6f), g.br);
    g.text(st_txt, 38, 392, 74, 36, g.f_small, p.text_2);
    g.text(std::to_wstring(service_.cache_size()), 110, 392, 36, 36, g.f_small, p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_TRAILING);

    // ============ RIGHT CONTENT HEADER ============
    const wchar_t* title = L"\x6982\x89C8";
    const wchar_t* sub = L"\x5355\x51FB\x60AC\x6D6E\x7403\x6216\x6309\x5FEB\x6377\x952E\xFF0C\x5373\x523B\x5728\x539F\x6587\x4E0A\x6D6E\x73B0\x8BD1\x6587";
    if (active_tab_ == NAV_ENGINE) {
        title = L"\x5F15\x64CE\x4E0E\x6A21\x578B";
        sub = L"\x5728\x7EBF\x901F\x5EA6\x66F4\x5FEB\xFF0C\x79BB\x7EBF\x652F\x6301\x65AD\x7F51\x4E0E\x5185\x7F6E\x65E5\x8BED\x8BC6\x522B";
    } else if (active_tab_ == NAV_PREFS) {
        title = L"\x504F\x597D\x8BBE\x7F6E";
        sub = L"\x7EC6\x8C03\x81EA\x52A8\x9690\x85CF\x884C\x4E3A\x3001\x5916\x89C2\x6750\x8D28\x4E0E\x672C\x5730\x7F13\x5B58";
    }
    g.text(title, 200, 26, 260, 26, g.f_h1, p.text);
    g.text(sub, 200, 52, 430, 20, g.f_sub, p.muted);

    // ============ TAB 0: OVERVIEW ============
    if (active_tab_ == NAV_OVERVIEW) {
        // Primary CTA button (flat inline shortcut hint — NO keycap button look!)
        g.grad_cta(200, 96, 250, 54, 13, p, hov(HIT_BTN_FULL), prs(HIT_BTN_FULL));
        std::wstring cta_lbl = (busy_ || ov_vis) ? L"\x6E05\x9664\x5F53\x524D\x8BD1\x6587" : L"\x7FFB\x8BD1\x5F53\x524D\x5C4F\x5E55";
        g.text(cta_lbl, 218, 96, 152, 54, g.f_btn, p.accent_fg);
        g.text(L"\x6309 Alt+Q", 360, 96, 74, 54, g.f_hint, p.accent_fg, 0.78f, DWRITE_TEXT_ALIGNMENT_TRAILING);

        // Secondary Region button (flat inline shortcut hint — NO keycap button look!)
        g.plate(462, 96, 170, 54, 13, p, true);
        if (hov(HIT_BTN_REGION)) g.rrect(462, 96, 170, 54, 13, p.hover, 0.65f, p.rim_hi, 1.f, 1.f);
        g.text(L"\x6846\x9009\x533A\x57DF", 476, 96, 86, 54, g.f_btn, p.text);
        g.text(L"\x6309 Alt+W", 548, 96, 70, 54, g.f_hint, p.muted, 0.90f, DWRITE_TEXT_ALIGNMENT_TRAILING);

        // Language Direction Plate
        g.plate(200, 170, 432, 134, 14, p);
        g.text(L"\x8BED\x8A00\x65B9\x5411", 216, 180, 120, 22, g.f_small, p.muted);
        std::wstring eng_sum;
        if (online) {
            std::string vname = "OpenAI";
            for (const auto& pr : vendor_presets()) {
                if (cfg.api_base_url.rfind(pr.base_url, 0) == 0) { vname = pr.name; break; }
            }
            eng_sum = utf8_to_wide(vname) + L" \x00B7 \x5728\x7EBF \x203A";
        } else {
            eng_sum = (cfg.offline_direction == "ja->zh" ? L"ja-zh" : L"nllb-200") + std::wstring(L" \x00B7 \x79BB\x7EBF \x203A");
        }
        g.text(eng_sum, 440, 180, 176, 22, g.f_small, p.accent, hov(HIT_LINK_ENGINE) ? 0.72f : 1.f, DWRITE_TEXT_ALIGNMENT_TRAILING);

        std::string src_c = online ? cfg.online_source : (cfg.offline_direction == "ja->zh" ? "ja" : "en");
        std::string dst_c = online ? cfg.online_target : "zh";

        // Source pill
        g.rrect(216, 212, 176, 40, 10, hov(HIT_SRC_LANG) ? p.hover : p.card_hi, 1.f, p.rim, 1.f, 1.f);
        g.text(utf8_to_wide(language_label(src_c)) + L"  \x25BE", 216, 212, 176, 40, g.f_body, p.text, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

        // Swap button
        g.rrect(400, 216, 32, 32, 9, hov(HIT_BTN_SWAP) ? p.hover : p.track, 1.f);
        bool can_swap = online && cfg.online_source != "auto";
        g.text(L"\x21C4", 400, 216, 32, 32, g.f_body, can_swap ? p.text_2 : p.muted, can_swap ? 1.f : 0.45f, DWRITE_TEXT_ALIGNMENT_CENTER);

        // Target accent-soft pill
        g.rrect(440, 212, 176, 40, 10, p.accent_soft, p.accent_soft_a, p.accent, 0.30f, 1.f);
        g.text(utf8_to_wide(language_label(dst_c)) + (online ? L"  \x25BE" : L""), 440, 212, 176, 40, g.f_body, p.accent, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

        // Hairline divider + OCR status row
        g.br->SetColor(col(p.rim));
        g.rt->DrawLine(D2D1::Point2F(216, 266), D2D1::Point2F(616, 266), g.br, 1.f);
        std::wstring ocr_note = has_bundled_ja_ocr_
            ? L"\x2713  \x5DF2\x5185\x7F6E\x65E5\x8BED\x79BB\x7EBF\x8BC6\x522B"
            : (has_ja_ocr_ ? L"\x2713  \x7CFB\x7EDF OCR \x5C31\x7EEA" : L"\x7F3A\x65E5\x8BED OCR\xFF0C\x8BF7\x68C0\x67E5 packs/ja-zh");
        g.text(ocr_note, 216, 270, 300, 28, g.f_small, (has_bundled_ja_ocr_ || has_ja_ocr_) ? p.muted : p.danger);
        if (last_status_err_) {
            g.text(utf8_to_wide(last_status_), 216, 390, 416, 24, g.f_small, p.danger);
        }

        // Quick Floating Bubble Plate
        g.plate(200, 320, 432, 62, 14, p);
        g.draw_mini_bubble(234, 351, p, busy_ || ov_vis);
        g.text(L"\x7F6E\x9876\x60AC\x6D6E\x7403", 264, 330, 220, 22, g.f_body, p.text);
        g.text(L"\x70B9\x4E00\x4E0B\x7FFB\x8BD1\xFF0C\x518D\x70B9\x53D6\x6D88 \x00B7 \x53EF\x8DE8\x5C4F\x62D6\x52A8", 264, 352, 290, 20, g.f_small, p.muted);
        g.draw_switch(576, 340, cfg.show_bubble, hov(HIT_SW_BUBBLE_QUICK), p);
    }

    // ============ TAB 1: ENGINE & MODELS ============
    if (active_tab_ == NAV_ENGINE) {
        // Machined recessed segmented switch
        g.rrect(200, 96, 432, 40, 11, p.track, 1.f, p.rim, 0.7f, 1.f);
        float tx = online ? 203.f : 416.f;
        g.plate(tx, 99, 213, 34, 8, p, true);
        g.text(L"\x5728\x7EBF AI", 203, 99, 213, 34, g.f_body, online ? p.text : p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        g.text(L"\x79BB\x7EBF\x6A21\x578B", 416, 99, 213, 34, g.f_body, !online ? p.text : p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

        if (online) {
            const auto& presets = vendor_presets();
            float px = 200.f;
            const float pws[5] = {78.f, 82.f, 82.f, 64.f, 94.f};
            for (int i = 0; i < 5 && i < static_cast<int>(presets.size()); ++i) {
                HitId hid = static_cast<HitId>(HIT_PRESET_0 + i);
                bool act = (cfg.api_base_url.rfind(presets[i].base_url, 0) == 0);
                if (act) {
                    g.rrect(px, 152, pws[i], 30, 9, p.accent_soft, p.accent_soft_a, p.accent, 0.40f, 1.f);
                } else {
                    g.rrect(px, 152, pws[i], 30, 9, hov(hid) ? p.hover : p.track, 1.f);
                }
                g.text(utf8_to_wide(presets[i].name), px, 152, pws[i], 30, g.f_chip, act ? p.accent : p.text_2, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
                px += pws[i] + 8.f;
            }

            float card_h = show_advanced_api_ ? 148.f : 106.f;
            g.plate(200, 198, 432, card_h, 14, p);
            g.text(L"API Key", 216, 206, 120, 18, g.f_small, p.text_2);
            // Input frame around edit_key_
            g.rrect(216, 226, 318, 32, 9, p.track, 1.f, focused_edit_ == 0 ? p.accent : p.rim, 1.f, focused_edit_ == 0 ? 1.4f : 1.f);
            // Save CTA
            g.grad_cta(542, 226, 74, 32, 9, p, hov(HIT_BTN_SAVE_API), prs(HIT_BTN_SAVE_API));
            g.text(L"\x4FDD\x5B58", 542, 226, 74, 32, g.f_chip, p.accent_fg, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

            // Divider + collapsible advanced toggle
            g.br->SetColor(col(p.rim));
            g.rt->DrawLine(D2D1::Point2F(216, 268), D2D1::Point2F(616, 268), g.br, 1.f);
            std::wstring adv = (show_advanced_api_ ? L"\x25BE  " : L"\x25B8  ") +
                               std::wstring(L"\x81EA\x5B9A\x4E49\x63A5\x53E3\x5730\x5740\x4E0E\x6A21\x578B\xFF08\x9AD8\x7EA7\xFF09");
            g.text(adv, 216, 272, 280, 26, g.f_small, hov(HIT_TOGGLE_ADVANCED) ? p.text : p.muted);

            if (show_advanced_api_) {
                g.rrect(216, 306, 200, 30, 8, p.track, 1.f, focused_edit_ == 1 ? p.accent : p.rim, 1.f, focused_edit_ == 1 ? 1.3f : 1.f);
                g.rrect(424, 306, 192, 30, 8, p.track, 1.f, focused_edit_ == 2 ? p.accent : p.rim, 1.f, focused_edit_ == 2 ? 1.3f : 1.f);
            }
        } else {
            // Clean hairline-divided offline pack rows
            g.plate(200, 152, 432, 134, 14, p);
            bool ja_sel = (cfg.offline_direction == "ja->zh");
            if (hov(HIT_PACK_EN_ZH)) g.rrect(201, 153, 430, 65, 13, p.hover, 0.55f);
            if (hov(HIT_PACK_JA_ZH)) g.rrect(201, 219, 430, 66, 13, p.hover, 0.55f);

            g.text(L"\x82F1\x8BED \x2192 \x4E2D\x6587", 218, 162, 200, 24, g.f_body, p.text);
            g.text(L"NLLB-200 600M \x00B7 601 MB \x00B7 \x7CFB\x7EDF OCR", 218, 186, 280, 20, g.f_small, p.muted);
            g.rrect(534, 172, 80, 26, 13, !ja_sel ? p.accent_soft : p.track, !ja_sel ? p.accent_soft_a : 1.f);
            g.text(!ja_sel ? L"\x5F53\x524D\x9009\x7528" : L"\x70B9\x51FB\x9009\x7528", 534, 172, 80, 26, g.f_chip, !ja_sel ? p.accent : p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

            g.br->SetColor(col(p.rim));
            g.rt->DrawLine(D2D1::Point2F(218, 219), D2D1::Point2F(614, 219), g.br, 1.f);

            g.text(L"\x65E5\x8BED \x2192 \x4E2D\x6587", 218, 229, 200, 24, g.f_body, p.text);
            std::wstring jsub = has_bundled_ja_ocr_
                ? L"89 MB \x00B7 \x5185\x7F6E PP-OCRv4 \x65E5\x8BED\x8BC6\x522B"
                : L"89 MB \x00B7 \x9700\x65E5\x8BED OCR";
            g.text(jsub, 218, 253, 290, 20, g.f_small, p.muted);
            g.rrect(534, 239, 80, 26, 13, ja_sel ? p.accent_soft : p.track, ja_sel ? p.accent_soft_a : 1.f);
            g.text(ja_sel ? L"\x5F53\x524D\x9009\x7528" : L"\x70B9\x51FB\x9009\x7528", 534, 239, 80, 26, g.f_chip, ja_sel ? p.accent : p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        }

        if (!last_status_.empty() && last_status_ != "\xE5\xB0\xB1\xE7\xBB\xAA") {
            g.text(utf8_to_wide(last_status_), 200, 390, 432, 24, g.f_small, last_status_err_ ? p.danger : p.accent);
        }
    }

    // ============ TAB 2: PREFERENCES ============
    if (active_tab_ == NAV_PREFS) {
        g.plate(200, 96, 432, 218, 14, p);
        struct Row { const wchar_t* t; const wchar_t* d; bool on; HitId id; };
        Row rows[4] = {
            {L"\x6EDA\x8F6E\x79D2\x9690", L"\x6ED1\x52A8\x9875\x9762\x77AC\x95F4\x6536\x8D77\x8BD1\x6587", cfg.dismiss_on_wheel, HIT_SW_WHEEL},
            {L"\x70B9\x51FB\x7A7A\x767D\x9690\x85CF", L"\x70B9\x51FB\x5176\x4ED6\x4F4D\x7F6E\x7ACB\x523B\x5173\x95ED\x906E\x7F69", cfg.dismiss_on_click, HIT_SW_CLICK},
            {L"\x5207\x6362\x7A97\x53E3\x9690\x85CF", L"\x79BB\x5F00\x5F53\x524D\x5E94\x7528\x81EA\x52A8\x6E05\x9664", cfg.dismiss_on_window_switch, HIT_SW_SWITCH},
            {L"\x663E\x793A\x60AC\x6D6E\x7403", L"\x5728\x5C4F\x5E55\x8FB9\x7F18\x5E38\x9A7B\xFF0C\x968F\x65F6\x67E5\x770B\x72B6\x6001", cfg.show_bubble, HIT_SW_BUBBLE},
        };
        for (int i = 0; i < 4; ++i) {
            float ry = 96.f + i * 54.5f;
            if (i > 0) {
                g.br->SetColor(col(p.rim));
                g.rt->DrawLine(D2D1::Point2F(218, ry), D2D1::Point2F(614, ry), g.br, 1.f);
            }
            g.text(rows[i].t, 218, ry + 8, 220, 20, g.f_body, p.text);
            g.text(rows[i].d, 218, ry + 28, 300, 18, g.f_small, p.muted);
            g.draw_switch(574, ry + 16, rows[i].on, hov(rows[i].id), p);
        }

        // Material theme switcher plate
        g.plate(200, 326, 432, 46, 12, p);
        g.text(L"\x5916\x89C2\x6750\x8D28", 218, 326, 110, 46, g.f_body, p.text);
        g.rrect(352, 331, 272, 36, 9, p.track, 1.f);
        const char* tkeys[3] = {"mica", "obsidian", "paper"};
        const wchar_t* tnames[3] = {L"\x96FE\x94F6\x78E8\x7802", L"\x9ED1\x66DC\x7CBE\x5DE5", L"\x4E9A\x9EBB\x7EB8\x611F"};
        const HitId tids[3] = {HIT_THEME_MICA, HIT_THEME_OBSIDIAN, HIT_THEME_PAPER};
        for (int i = 0; i < 3; ++i) {
            float bx = 355.f + i * 90.f;
            bool sel = (cfg.ui_theme == tkeys[i]);
            if (sel) g.plate(bx, 334, 86, 30, 7, p, true);
            else if (hov(tids[i])) g.rrect(bx, 334, 86, 30, 7, p.hover, 0.8f);
            g.text(tnames[i], bx, 334, 86, 30, g.f_chip, sel ? p.text : p.muted, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        }

        // Compact OCR + cache footer line
        std::wstring ocr_line = L"OCR\xFF1A";
        for (size_t i = 0; i < cached_ocr_langs_.size(); ++i) {
            if (i > 0) ocr_line += L" \x00B7 ";
            ocr_line += utf8_to_wide(cached_ocr_langs_[i]);
        }
        if (has_bundled_ja_ocr_) ocr_line += L" \x00B7 ja(\x5185\x7F6E)";
        g.text(ocr_line, 204, 390, 310, 26, g.f_small, p.muted);
        std::wstring clr = L"\x6E05\x7A7A " + std::to_wstring(service_.cache_size()) + L" \x6761\x7F13\x5B58";
        g.text(clr, 514, 390, 118, 26, g.f_small, hov(HIT_BTN_CLEAR_CACHE) ? p.accent : p.text_2, 1.f, DWRITE_TEXT_ALIGNMENT_TRAILING);
    }

    HRESULT hr = g.rt->EndDraw();
    if (hr == D2DERR_RECREATE_TARGET) g.release_rt();
}

void SettingsWindow::show_lang_menu(bool is_source) {
    HMENU m = CreatePopupMenu();
    const auto& opts = is_source ? online_source_options() : online_target_options();
    auto cfg = service_.config();
    std::string cur = is_source ? cfg.online_source : cfg.online_target;
    for (size_t i = 0; i < opts.size(); ++i) {
        UINT flags = MF_STRING | (cur == opts[i].code ? MF_CHECKED : 0);
        AppendMenuW(m, flags, ID_LANG_BASE + static_cast<UINT>(i), utf8_to_wide(opts[i].label).c_str());
    }
    POINT pt{};
    GetCursorPos(&pt);
    UINT cmd = TrackPopupMenu(m, TPM_RETURNCMD | TPM_LEFTALIGN, pt.x, pt.y, 0, hwnd_, nullptr);
    DestroyMenu(m);
    if (cmd >= ID_LANG_BASE && cmd < ID_LANG_BASE + opts.size()) {
        const char* code = opts[cmd - ID_LANG_BASE].code;
        pull_edits_into_config(cfg);
        if (is_source) cfg.online_source = code;
        else cfg.online_target = code;
        service_.set_config(cfg);
        InvalidateRect(hwnd_, nullptr, FALSE);
    }
}

void SettingsWindow::show_offline_dir_menu() {
    auto cfg = service_.config();
    HMENU m = CreatePopupMenu();
    AppendMenuW(m, MF_STRING | (cfg.offline_direction != "ja->zh" ? MF_CHECKED : 0), ID_OFFLINE_EN, L"\x82F1\x8BED \x2192 \x4E2D\x6587 (NLLB-200)");
    AppendMenuW(m, MF_STRING | (cfg.offline_direction == "ja->zh" ? MF_CHECKED : 0), ID_OFFLINE_JA, L"\x65E5\x8BED \x2192 \x4E2D\x6587 (ja-zh)");
    POINT pt{};
    GetCursorPos(&pt);
    UINT cmd = TrackPopupMenu(m, TPM_RETURNCMD | TPM_LEFTALIGN, pt.x, pt.y, 0, hwnd_, nullptr);
    DestroyMenu(m);
    if (cmd == ID_OFFLINE_EN) { cfg.offline_direction = "en->zh"; service_.set_config(cfg); }
    else if (cmd == ID_OFFLINE_JA) { cfg.offline_direction = "ja->zh"; service_.set_config(cfg); }
    InvalidateRect(hwnd_, nullptr, FALSE);
}

void SettingsWindow::on_click(HitId id) {
    auto cfg = service_.config();
    pull_edits_into_config(cfg);

    if (id >= HIT_PRESET_0 && id <= HIT_PRESET_4) {
        const auto& p = vendor_presets()[id - HIT_PRESET_0];
        cfg.api_base_url = p.base_url;
        cfg.api_model = p.model;
        service_.set_config(cfg);
        set_edit_text(edit_url_, p.base_url);
        set_edit_text(edit_model_, p.model);
        SetFocus(edit_key_);
        last_status_ = std::string("\xE5\xB7\xB2\xE5\x88\x87\xE6\x8D\xA2\xE5\x88\xB0 ") + p.name;
        last_status_err_ = false;
        InvalidateRect(hwnd_, nullptr, FALSE);
        return;
    }

    auto set_theme = [&](const char* t) {
        cfg.ui_theme = t;
        service_.set_config(cfg);
        apply_dwm_theme();
        refresh_edit_brush();
        bubble_.set_theme(cfg.ui_theme);
    };

    switch (id) {
        case HIT_NAV_OVERVIEW: active_tab_ = NAV_OVERVIEW; update_edit_visibility(); return;
        case HIT_NAV_ENGINE: active_tab_ = NAV_ENGINE; update_edit_visibility(); return;
        case HIT_NAV_PREFS: active_tab_ = NAV_PREFS; update_edit_visibility(); return;
        case HIT_LINK_ENGINE: active_tab_ = NAV_ENGINE; update_edit_visibility(); return;
        case HIT_BTN_FULL:
            if (busy_ || overlay_.is_visible()) clear_overlay("btn_cancel");
            else trigger_fullscreen();
            return;
        case HIT_BTN_REGION: trigger_region(); return;
        case HIT_SRC_LANG:
            if (cfg.engine == EngineMode::Online) show_lang_menu(true);
            else show_offline_dir_menu();
            return;
        case HIT_DST_LANG:
            if (cfg.engine == EngineMode::Online) show_lang_menu(false);
            return;
        case HIT_BTN_SWAP:
            if (cfg.engine == EngineMode::Online && cfg.online_source != "auto") {
                std::swap(cfg.online_source, cfg.online_target);
                service_.set_config(cfg);
            }
            break;
        case HIT_SEG_ONLINE:
            cfg.engine = EngineMode::Online;
            service_.set_config(cfg);
            update_edit_visibility();
            return;
        case HIT_SEG_OFFLINE:
            cfg.engine = EngineMode::Offline;
            service_.set_config(cfg);
            update_edit_visibility();
            return;
        case HIT_TOGGLE_ADVANCED:
            show_advanced_api_ = !show_advanced_api_;
            update_edit_visibility();
            return;
        case HIT_PACK_EN_ZH:
            cfg.offline_direction = "en->zh";
            service_.set_config(cfg);
            break;
        case HIT_PACK_JA_ZH:
            cfg.offline_direction = "ja->zh";
            service_.set_config(cfg);
            break;
        case HIT_BTN_SAVE_API:
            service_.set_config(cfg);
            last_status_ = "\xE5\x9C\xA8\xE7\xBA\xBF API \xE9\x85\x8D\xE7\xBD\xAE\xE5\xB7\xB2\xE4\xBF\x9D\xE5\xAD\x98";
            last_status_err_ = false;
            break;
        case HIT_SW_WHEEL:
            cfg.dismiss_on_wheel = !cfg.dismiss_on_wheel;
            service_.set_config(cfg);
            hooks_.set_enabled(cfg.dismiss_on_wheel, cfg.dismiss_on_click, cfg.dismiss_on_window_switch);
            break;
        case HIT_SW_CLICK:
            cfg.dismiss_on_click = !cfg.dismiss_on_click;
            service_.set_config(cfg);
            hooks_.set_enabled(cfg.dismiss_on_wheel, cfg.dismiss_on_click, cfg.dismiss_on_window_switch);
            break;
        case HIT_SW_SWITCH:
            cfg.dismiss_on_window_switch = !cfg.dismiss_on_window_switch;
            service_.set_config(cfg);
            hooks_.set_enabled(cfg.dismiss_on_wheel, cfg.dismiss_on_click, cfg.dismiss_on_window_switch);
            break;
        case HIT_SW_BUBBLE:
        case HIT_SW_BUBBLE_QUICK:
            cfg.show_bubble = !cfg.show_bubble;
            service_.set_config(cfg);
            bubble_.set_visible(cfg.show_bubble);
            break;
        case HIT_THEME_MICA: set_theme("mica"); break;
        case HIT_THEME_OBSIDIAN: set_theme("obsidian"); break;
        case HIT_THEME_PAPER: set_theme("paper"); break;
        case HIT_BTN_CLEAR_CACHE:
            service_.clear_cache();
            last_status_ = "\xE7\xBC\x93\xE5\xAD\x98\xE5\xB7\xB2\xE6\xB8\x85\xE7\xA9\xBA";
            last_status_err_ = false;
            break;
        default: break;
    }
    InvalidateRect(hwnd_, nullptr, FALSE);
}

void SettingsWindow::register_hotkeys() {
    RegisterHotKey(hwnd_, HK_FULL, MOD_ALT | MOD_NOREPEAT, 'Q');
    RegisterHotKey(hwnd_, HK_REGION, MOD_ALT | MOD_NOREPEAT, 'W');
}

void SettingsWindow::add_tray_icon() {
    NOTIFYICONDATAW nid{};
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwnd_;
    nid.uID = 1;
    nid.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP;
    nid.uCallbackMessage = WM_TRAY;
    nid.hIcon = icon_;
    wcscpy_s(nid.szTip, L"ScreenLens v0.2.1 (Alt+Q / Alt+W)");
    tray_added_ = Shell_NotifyIconW(NIM_ADD, &nid) == TRUE;
}

void SettingsWindow::remove_tray_icon() {
    if (!tray_added_) return;
    NOTIFYICONDATAW nid{};
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwnd_;
    nid.uID = 1;
    Shell_NotifyIconW(NIM_DELETE, &nid);
    tray_added_ = false;
}

void SettingsWindow::show_tray_menu() {
    HMENU m = CreatePopupMenu();
    AppendMenuW(m, MF_STRING, ID_TRAY_FULL, L"\x7FFB\x8BD1\x5F53\x524D\x5C4F\x5E55 (Alt+Q)");
    AppendMenuW(m, MF_STRING, ID_TRAY_REGION, L"\x6846\x9009\x533A\x57DF\x7FFB\x8BD1 (Alt+W)");
    AppendMenuW(m, MF_STRING, ID_TRAY_CLEAR, L"\x6E05\x9664\x8BD1\x6587 (Esc)");
    AppendMenuW(m, MF_STRING | (bubble_.is_visible() ? MF_CHECKED : 0), ID_TRAY_BUBBLE, L"\x663E\x793A\x60AC\x6D6E\x7403");
    AppendMenuW(m, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(m, MF_STRING, ID_TRAY_SHOW, L"\x6253\x5F00\x8BBE\x7F6E\x9762\x677F");
    AppendMenuW(m, MF_STRING, ID_TRAY_EXIT, L"\x9000\x51FA");
    POINT pt{};
    GetCursorPos(&pt);
    SetForegroundWindow(hwnd_);
    TrackPopupMenu(m, TPM_RIGHTBUTTON, pt.x, pt.y, 0, hwnd_, nullptr);
    DestroyMenu(m);
}

void SettingsWindow::trigger_fullscreen() {
    auto cfg = service_.config();
    pull_edits_into_config(cfg);
    service_.set_config(cfg);
    clear_overlay("retrigger");
    busy_ = true;
    bubble_.set_active(true);
    last_status_ = "\xE6\xAD\xA3\xE5\x9C\xA8\xE8\xAF\x86\xE5\x88\xAB\xE5\xB9\xB6\xE7\xBF\xBB\xE8\xAF\x91...";
    last_status_err_ = false;
    InvalidateRect(hwnd_, nullptr, FALSE);
    service_.trigger_translate(active_monitor_rect());
}

void SettingsWindow::trigger_region() {
    auto cfg = service_.config();
    pull_edits_into_config(cfg);
    service_.set_config(cfg);
    clear_overlay("region");
    region_.start(hInst_, [this](bool ok, const RECT& rect) {
        if (!ok) return;
        busy_ = true;
        bubble_.set_active(true);
        last_status_ = "\xE6\xAD\xA3\xE5\x9C\xA8\xE7\xBF\xBB\xE8\xAF\x91\xE9\x80\x89\xE5\x8C\xBA...";
        last_status_err_ = false;
        InvalidateRect(hwnd_, nullptr, FALSE);
        service_.trigger_translate(rect);
    });
}

void SettingsWindow::clear_overlay(const char*) {
    busy_ = false;
    service_.notify_cleared();
    overlay_.clear();
    bubble_.set_active(false);
    InvalidateRect(hwnd_, nullptr, FALSE);
}

void SettingsWindow::on_render_msg(RenderPayload* payload) {
    if (!payload) return;
    if (payload->generation == service_.generation() && payload->epoch == service_.clear_epoch()) {
        overlay_.show_patches(payload->screen_rect, payload->patches, payload->glass_alpha);
        bubble_.set_active(true);
    }
    delete payload;
}

void SettingsWindow::on_status_msg(StatusPayload* payload) {
    if (!payload) return;
    busy_ = false;
    bubble_.set_active(overlay_.is_visible());
    last_status_ = payload->summary;
    last_status_err_ = payload->is_error;
    InvalidateRect(hwnd_, nullptr, FALSE);
    delete payload;
}

LRESULT CALLBACK SettingsWindow::wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    SettingsWindow* self = nullptr;
    if (msg == WM_NCCREATE) {
        auto* cs = reinterpret_cast<CREATESTRUCTW*>(lParam);
        self = reinterpret_cast<SettingsWindow*>(cs->lpCreateParams);
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(self));
    } else {
        self = reinterpret_cast<SettingsWindow*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
    }
    if (!self) return DefWindowProcW(hwnd, msg, wParam, lParam);

    switch (msg) {
        case WM_PAINT: {
            PAINTSTRUCT ps{};
            BeginPaint(hwnd, &ps);
            self->paint_d2d();
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_SIZE:
            if (self->impl_->rt) {
                self->impl_->rt->Resize(D2D1::SizeU(LOWORD(lParam), HIWORD(lParam)));
            }
            return 0;
        case WM_CTLCOLOREDIT: {
            HDC hdc = reinterpret_cast<HDC>(wParam);
            SetTextColor(hdc, self->edit_text_rgb_);
            SetBkColor(hdc, self->edit_bg_rgb_);
            return reinterpret_cast<LRESULT>(self->edit_bg_brush_);
        }
        case WM_MOUSEMOVE: {
            if (!self->tracking_mouse_) {
                TRACKMOUSEEVENT tme{sizeof(tme), TME_LEAVE, hwnd, 0};
                TrackMouseEvent(&tme);
                self->tracking_mouse_ = true;
            }
            float lx = static_cast<short>(LOWORD(lParam)) * 96.f / self->dpi_;
            float ly = static_cast<short>(HIWORD(lParam)) * 96.f / self->dpi_;
            HitId h = self->hit_test(lx, ly);
            if (h != self->hover_id_) {
                self->hover_id_ = h;
                SetCursor(LoadCursorW(nullptr, h != HIT_NONE ? IDC_HAND : IDC_ARROW));
                InvalidateRect(hwnd, nullptr, FALSE);
            }
            return 0;
        }
        case WM_MOUSELEAVE:
            self->tracking_mouse_ = false;
            if (self->hover_id_ != HIT_NONE || self->press_id_ != HIT_NONE) {
                self->hover_id_ = HIT_NONE;
                self->press_id_ = HIT_NONE;
                InvalidateRect(hwnd, nullptr, FALSE);
            }
            return 0;
        case WM_LBUTTONDOWN: {
            float lx = static_cast<short>(LOWORD(lParam)) * 96.f / self->dpi_;
            float ly = static_cast<short>(HIWORD(lParam)) * 96.f / self->dpi_;
            self->press_id_ = self->hit_test(lx, ly);
            if (self->press_id_ != HIT_NONE) {
                SetCapture(hwnd);
                InvalidateRect(hwnd, nullptr, FALSE);
            }
            return 0;
        }
        case WM_LBUTTONUP: {
            if (self->press_id_ != HIT_NONE) {
                ReleaseCapture();
                float lx = static_cast<short>(LOWORD(lParam)) * 96.f / self->dpi_;
                float ly = static_cast<short>(HIWORD(lParam)) * 96.f / self->dpi_;
                HitId rel = self->hit_test(lx, ly);
                HitId clicked = (rel == self->press_id_) ? self->press_id_ : HIT_NONE;
                self->press_id_ = HIT_NONE;
                InvalidateRect(hwnd, nullptr, FALSE);
                if (clicked != HIT_NONE) self->on_click(clicked);
            }
            return 0;
        }
        case WM_COMMAND:
            switch (LOWORD(wParam)) {
                case ID_TRAY_FULL: self->trigger_fullscreen(); break;
                case ID_TRAY_REGION: self->trigger_region(); break;
                case ID_TRAY_CLEAR: self->clear_overlay("tray"); break;
                case ID_TRAY_BUBBLE: self->on_click(HIT_SW_BUBBLE); break;
                case ID_TRAY_SHOW: self->show(true); break;
                case ID_TRAY_EXIT: DestroyWindow(hwnd); PostQuitMessage(0); break;
            }
            return 0;
        case WM_HOTKEY:
            if (wParam == HK_FULL) self->trigger_fullscreen();
            else if (wParam == HK_REGION) self->trigger_region();
            return 0;
        case WM_TRAY:
            if (lParam == WM_LBUTTONDBLCLK) self->show(true);
            else if (lParam == WM_RBUTTONUP) self->show_tray_menu();
            return 0;
        case WM_SL_RENDER_PATCHES:
            self->on_render_msg(reinterpret_cast<RenderPayload*>(lParam));
            return 0;
        case WM_SL_STATUS_UPDATE:
            self->on_status_msg(reinterpret_cast<StatusPayload*>(lParam));
            return 0;
        case WM_CLOSE: {
            auto cfg = self->service_.config();
            self->pull_edits_into_config(cfg);
            self->service_.set_config(cfg);
            ShowWindow(hwnd, SW_HIDE);
            return 0;
        }
        case WM_DESTROY:
            PostQuitMessage(0);
            return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

} // namespace sl
