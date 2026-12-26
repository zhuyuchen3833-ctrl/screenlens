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

static constexpr int WIN_LOGICAL_W = 560;
static constexpr int WIN_LOGICAL_H = 650;

enum MenuId : UINT {
    ID_TRAY_SHOW = 301,
    ID_TRAY_FULL,
    ID_TRAY_REGION,
    ID_TRAY_CLEAR,
    ID_TRAY_BUBBLE,
    ID_TRAY_EXIT,
    ID_LANG_BASE = 400,
};

// Modern obsidian + teal + violet palette matching ScreenLens v2 brand identity
static inline D2D1_COLOR_F col(uint32_t rgb, float a = 1.f) {
    return D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f,
                        ((rgb >> 8) & 0xFF) / 255.f,
                        (rgb & 0xFF) / 255.f, a);
}

static constexpr uint32_t HEX_BG = 0x090E17;
static constexpr uint32_t HEX_CARD = 0x111827;
static constexpr uint32_t HEX_CARD_BORDER = 0x1F2A3E;
static constexpr uint32_t HEX_TRACK = 0x0B111C;
static constexpr uint32_t HEX_ELEVATED = 0x182233;
static constexpr uint32_t HEX_ELEVATED_H = 0x212F46;
static constexpr uint32_t HEX_BORDER_HI = 0x2E3E57;
static constexpr uint32_t HEX_TEXT = 0xF1F5F9;
static constexpr uint32_t HEX_TEXT_2 = 0xCBD5E1;
static constexpr uint32_t HEX_MUTED = 0x8B9BB2;
static constexpr uint32_t HEX_SUBTLE = 0x5B6B84;
static constexpr uint32_t HEX_CYAN = 0x3BE0CE;
static constexpr uint32_t HEX_CYAN_H = 0x59ECDC;
static constexpr uint32_t HEX_CYAN_DIM = 0x0E2B31;
static constexpr uint32_t HEX_CYAN_BD = 0x237770;
static constexpr uint32_t HEX_CYAN_DARK = 0x052024;
static constexpr uint32_t HEX_VIOLET = 0x8B7CFF;
static constexpr uint32_t HEX_VIOLET_TXT = 0xDBD5FF;
static constexpr uint32_t HEX_VIOLET_DIM = 0x1E1A3B;
static constexpr uint32_t HEX_VIOLET_BD = 0x5A4FA8;
static constexpr uint32_t HEX_DANGER = 0xF87171;
static constexpr uint32_t HEX_WARN = 0xF59E0B;

struct SettingsWindow::Impl {
    ID2D1Factory* d2d = nullptr;
    IDWriteFactory* dw = nullptr;
    ID2D1HwndRenderTarget* rt = nullptr;
    ID2D1SolidColorBrush* br = nullptr;

    IDWriteTextFormat* f_title = nullptr;
    IDWriteTextFormat* f_sub = nullptr;
    IDWriteTextFormat* f_sec = nullptr;
    IDWriteTextFormat* f_btn = nullptr;
    IDWriteTextFormat* f_body = nullptr;
    IDWriteTextFormat* f_chip = nullptr;
    IDWriteTextFormat* f_badge = nullptr;
    IDWriteTextFormat* f_small = nullptr;

    void release_rt() {
        if (br) { br->Release(); br = nullptr; }
        if (rt) { rt->Release(); rt = nullptr; }
    }
    ~Impl() {
        release_rt();
        auto rel = [](auto*& p) { if (p) { p->Release(); p = nullptr; } };
        rel(f_title); rel(f_sub); rel(f_sec); rel(f_btn);
        rel(f_body); rel(f_chip); rel(f_badge); rel(f_small);
        rel(dw); rel(d2d);
    }

    bool init_factories() {
        if (!d2d && FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &d2d))) return false;
        if (!dw && FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory),
                                              reinterpret_cast<IUnknown**>(&dw)))) return false;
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
        if (!f_title) {
            f_title = mk(22.f, DWRITE_FONT_WEIGHT_BOLD);
            f_sub = mk(12.f, DWRITE_FONT_WEIGHT_NORMAL);
            f_sec = mk(13.5f, DWRITE_FONT_WEIGHT_SEMI_BOLD);
            f_btn = mk(13.5f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_CENTER);
            f_body = mk(13.f, DWRITE_FONT_WEIGHT_NORMAL);
            f_chip = mk(12.f, DWRITE_FONT_WEIGHT_MEDIUM, DWRITE_TEXT_ALIGNMENT_CENTER);
            f_badge = mk(10.5f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_CENTER);
            f_small = mk(11.5f, DWRITE_FONT_WEIGHT_NORMAL);
        }
        return true;
    }

    bool ensure_rt(HWND hwnd, int dpi) {
        if (!init_factories()) return false;
        if (!rt) {
            RECT rc{};
            GetClientRect(hwnd, &rc);
            D2D1_SIZE_U sz = D2D1::SizeU(std::max<LONG>(1, rc.right), std::max<LONG>(1, rc.bottom));
            D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties();
            props.dpiX = static_cast<float>(dpi);
            props.dpiY = static_cast<float>(dpi);
            if (FAILED(d2d->CreateHwndRenderTarget(props, D2D1::HwndRenderTargetProperties(hwnd, sz), &rt))) {
                return false;
            }
            rt->SetAntialiasMode(D2D1_ANTIALIAS_MODE_PER_PRIMITIVE);
            rt->SetTextAntialiasMode(D2D1_TEXT_ANTIALIAS_MODE_CLEARTYPE);
            rt->CreateSolidColorBrush(col(HEX_TEXT), &br);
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

    void draw_brand_icon(float x, float y, float sz) {
        rrect(x, y, sz, sz, sz * 0.25f, 0x0B1019, 1.f, HEX_BORDER_HI, 0.9f, 1.f);
        float s = sz / 108.f;
        br->SetColor(col(HEX_CYAN));
        float st = (std::max)(1.8f, 6.2f * s);
        // 4 corner brackets
        auto line = [&](float x1, float y1, float x2, float y2, float w) {
            rt->DrawLine(D2D1::Point2F(x + x1 * s, y + y1 * s),
                         D2D1::Point2F(x + x2 * s, y + y2 * s), br, w);
        };
        line(24, 24, 37, 24, st); line(24, 21, 24, 37, st);
        line(71, 24, 84, 24, st); line(84, 21, 84, 37, st);
        line(24, 84, 37, 84, st); line(24, 71, 24, 87, st);
        line(71, 84, 84, 84, st); line(84, 71, 84, 87, st);
        // Center lens ring
        rt->DrawEllipse(D2D1::Ellipse(D2D1::Point2F(x + 54 * s, y + 54 * s), 14.5f * s, 14.5f * s), br, (std::max)(2.f, 7.f * s));
        // Scan lines
        br->SetColor(col(HEX_VIOLET));
        line(29, 54, 41, 54, st * 0.9f);
        line(67, 54, 79, 54, st * 0.9f);
    }

    void draw_toggle(float x, float y, bool on, bool hover) {
        float w = 40.f, h = 22.f;
        uint32_t track = on ? (hover ? HEX_CYAN_H : HEX_CYAN) : (hover ? HEX_ELEVATED_H : 0x1E293B);
        rrect(x, y, w, h, h * 0.5f, track, on ? 1.f : 1.f, on ? track : HEX_BORDER_HI, 0.8f, 1.f);
        float kr = 7.5f;
        float kx = on ? (x + w - 11.f) : (x + 11.f);
        br->SetColor(col(on ? HEX_CYAN_DARK : 0xE2E8F0));
        rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(kx, y + h * 0.5f), kr, kr), br);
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
    last_status_ = "\xE5\xB0\xB1\xE7\xBB\xAA \xC2\xB7 \xE6\x8C\x89 Alt+Q \xE7\xBF\xBB\xE8\xAF\x91\xE5\xBD\x93\xE5\x89\x8D\xE5\xB1\x8F\xE5\xB9\x95\xEF\xBC\x8C" "Alt+W \xE6\xA1\x86\xE9\x80\x89\xE7\xBF\xBB\xE8\xAF\x91";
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

    BOOL dark = TRUE;
    DwmSetWindowAttribute(hwnd_, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */, &dark, sizeof(dark));
    COLORREF cap = RGB(9, 14, 23);
    DwmSetWindowAttribute(hwnd_, 35 /* DWMWA_CAPTION_COLOR */, &cap, sizeof(cap));
    COLORREF bd = RGB(31, 42, 62);
    DwmSetWindowAttribute(hwnd_, 34 /* DWMWA_BORDER_COLOR */, &bd, sizeof(bd));

    edit_bg_brush_ = CreateSolidBrush(RGB(11, 17, 28));
    edit_font_ = CreateFontW(-MulDiv(13, dpi_, 96), 0, 0, 0, FW_NORMAL, 0, 0, 0,
                             DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");

    for (const auto& l : list_installed_ocr_languages()) {
        cached_ocr_langs_.push_back(l.tag);
        if (l.tag.rfind("ja", 0) == 0) has_ja_ocr_ = true;
    }

    overlay_.create(hInst);
    service_.attach_notify_window(hwnd_);
    hooks_.set_active_check([this]() { return overlay_.is_visible(); });
    auto cfg = service_.config();
    hooks_.set_enabled(cfg.dismiss_on_wheel, cfg.dismiss_on_click, cfg.dismiss_on_window_switch);
    hooks_.install(hInst, hwnd_, [this](const char* r) { clear_overlay(r); });

    bubble_.create(
        hInst, cfg.bubble_x, cfg.bubble_y,
        [this]() {
            if (busy_ || overlay_.is_visible()) {
                clear_overlay("bubble_cancel");
            } else {
                trigger_fullscreen();
            }
        },
        [this]() { show_tray_menu(); },
        [this](int bx, int by) {
            auto c = service_.config();
            c.bubble_x = bx;
            c.bubble_y = by;
            service_.set_config(c);
        });
    hooks_.set_ignore_hwnd_2(bubble_.hwnd());
    bubble_.set_visible(cfg.show_bubble);

    layout_hits();
    create_edits();
    sync_edits_from_config();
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
    // Action bar (card y=84..156)
    add(HIT_BTN_FULL, 34, 98, 206, 44);
    add(HIT_BTN_REGION, 250, 98, 166, 44);
    add(HIT_BTN_CLEAR, 426, 98, 100, 44);

    // Engine segmented control (card y=170..294)
    add(HIT_TAB_OFFLINE, 40, 206, 238, 34);
    add(HIT_TAB_ONLINE, 282, 206, 238, 34);

    // Offline direction pills OR online dropdowns (y=252..282)
    add(HIT_DIR_EN_ZH, 40, 250, 238, 32);
    add(HIT_DIR_JA_ZH, 282, 250, 238, 32);
    add(HIT_DD_SRC, 36, 249, 212, 34);
    add(HIT_BTN_SWAP, 258, 249, 44, 34);
    add(HIT_DD_DST, 312, 249, 212, 34);

    // Online API presets (card y=308..490)
    float px = 36.f;
    const float pws[5] = {84.f, 94.f, 94.f, 70.f, 98.f};
    for (int i = 0; i < 5; ++i) {
        add(static_cast<HitId>(HIT_PRESET_0 + i), px, 344, pws[i], 28);
        px += pws[i] + 12.f;
    }
    add(HIT_BTN_SAVE_API, 434, 446, 90, 30);

    // 4 balanced toggle switches (card y=504..564, x=34..526 => 120px each)
    add(HIT_SW_WHEEL, 34, 514, 118, 40);
    add(HIT_SW_CLICK, 158, 514, 118, 40);
    add(HIT_SW_SWITCH, 282, 514, 118, 40);
    add(HIT_SW_BUBBLE, 406, 514, 118, 40);

    // Footer cache clear (card y=578..636)
    add(HIT_BTN_CLEAR_CACHE, 434, 589, 90, 26);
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
                                 WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL | WS_TABSTOP | extra,
                                 x, y, w, h, hwnd_, reinterpret_cast<HMENU>(600 + uid), hInst_, nullptr);
        SendMessageW(e, WM_SETFONT, reinterpret_cast<WPARAM>(edit_font_), TRUE);
        SetWindowSubclass(e, edit_subclass_proc, uid, reinterpret_cast<DWORD_PTR>(this));
        return e;
    };
    edit_key_ = mk(124, 389, 390, 20, 0, ES_PASSWORD);
    edit_url_ = mk(124, 421, 390, 20, 1);
    edit_model_ = mk(124, 452, 294, 20, 2);
    SendMessageW(edit_key_, EM_SETCUEBANNER, TRUE, reinterpret_cast<LPARAM>(L"\x5728\x6B64\x7C98\x8D34 sk-... \x5BC6\x94A5"));
}

void SettingsWindow::update_edit_visibility() {
    // Keep edits always accessible inside API card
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
    bool is_offline = (cfg.engine == EngineMode::Offline);
    for (const auto& r : hits_) {
        if (is_offline && (r.id == HIT_DD_SRC || r.id == HIT_BTN_SWAP || r.id == HIT_DD_DST)) continue;
        if (!is_offline && (r.id == HIT_DIR_EN_ZH || r.id == HIT_DIR_JA_ZH)) continue;
        if (r.contains(lx, ly)) return r.id;
    }
    return HIT_NONE;
}

void SettingsWindow::paint_d2d() {
    if (!impl_->ensure_rt(hwnd_, dpi_)) return;
    auto& g = *impl_;
    auto cfg = service_.config();
    bool is_offline = (cfg.engine == EngineMode::Offline);

    auto is_hov = [&](HitId id) { return hover_id_ == id; };
    auto is_prs = [&](HitId id) { return press_id_ == id; };

    g.rt->BeginDraw();
    g.rt->Clear(col(HEX_BG));

    // Subtle top ambient teal glow
    g.rrect(22, 16, 46, 46, 12, HEX_CYAN, 0.08f);
    g.draw_brand_icon(24, 18, 42);

    g.text(L"ScreenLens", 78, 17, 132, 28, g.f_title, HEX_TEXT);
    g.rrect(206, 22, 74, 20, 6, HEX_CYAN_DIM, 1.f, HEX_CYAN_BD, 0.9f, 1.f);
    g.text(L"Desktop", 206, 21, 74, 21, g.f_badge, HEX_CYAN, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
    g.text(L"\x5C4F\x5E55\x539F\x4F4D\x7FFB\x8BD1 \x00B7 \x78E8\x7802\x73BB\x7483 \x00B7 \x6EDA\x8F6E\x79D2\x9690", 79, 44, 300, 18, g.f_sub, HEX_MUTED);

    // Top-right live status pill
    uint32_t st_col = last_status_err_ ? HEX_DANGER : (busy_ ? HEX_VIOLET : HEX_CYAN);
    uint32_t st_bg = last_status_err_ ? 0x2B1418 : (busy_ ? HEX_VIOLET_DIM : HEX_CYAN_DIM);
    uint32_t st_bd = last_status_err_ ? 0x6E2731 : (busy_ ? HEX_VIOLET_BD : HEX_CYAN_BD);
    std::wstring st_txt = last_status_err_ ? L"\x5F02\x5E38" : (busy_ ? L"\x7FFB\x8BD1\x4E2D" : L"\x5DF2\x5C31\x7EEA");
    g.rrect(460, 26, 78, 26, 13, st_bg, 1.f, st_bd, 0.9f, 1.f);
    g.br->SetColor(col(st_col));
    g.rt->FillEllipse(D2D1::Ellipse(D2D1::Point2F(475.f, 39.f), 3.5f, 3.5f), g.br);
    g.text(st_txt, 481, 26, 52, 26, g.f_badge, st_col, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

    // Card 1: Hero Quick Actions
    g.rrect(20, 84, 520, 72, 16, HEX_CARD, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    {
        uint32_t bg = is_prs(HIT_BTN_FULL) ? 0x2AC5B4 : (is_hov(HIT_BTN_FULL) ? HEX_CYAN_H : HEX_CYAN);
        g.rrect(34, 98, 206, 44, 11, bg, 1.f);
        g.text(L"\x7FFB\x8BD1\x5F53\x524D\x5C4F\x5E55", 50, 98, 122, 44, g.f_btn, HEX_CYAN_DARK, 1.f, DWRITE_TEXT_ALIGNMENT_LEADING);
        g.rrect(176, 109, 50, 22, 6, HEX_CYAN_DARK, 0.16f);
        g.text(L"Alt+Q", 176, 109, 50, 22, g.f_badge, HEX_CYAN_DARK, 0.9f, DWRITE_TEXT_ALIGNMENT_CENTER);
    }
    {
        uint32_t bg = is_hov(HIT_BTN_REGION) ? 0x153B42 : HEX_CYAN_DIM;
        g.rrect(250, 98, 166, 44, 11, bg, 1.f, HEX_CYAN_BD, 1.f, 1.f);
        g.text(L"\x6846\x9009\x7FFB\x8BD1", 264, 98, 86, 44, g.f_btn, HEX_CYAN, 1.f, DWRITE_TEXT_ALIGNMENT_LEADING);
        g.rrect(352, 109, 50, 22, 6, HEX_CYAN, 0.15f);
        g.text(L"Alt+W", 352, 109, 50, 22, g.f_badge, HEX_CYAN, 0.95f, DWRITE_TEXT_ALIGNMENT_CENTER);
    }
    {
        uint32_t bg = is_hov(HIT_BTN_CLEAR) ? HEX_ELEVATED_H : HEX_ELEVATED;
        g.rrect(426, 98, 100, 44, 11, bg, 1.f, HEX_BORDER_HI, 0.9f, 1.f);
        g.text(L"\x6E05\x9664", 436, 98, 42, 44, g.f_btn, HEX_TEXT_2, 1.f, DWRITE_TEXT_ALIGNMENT_LEADING);
        g.rrect(478, 109, 36, 22, 6, HEX_BG, 0.7f, HEX_BORDER_HI, 0.6f, 1.f);
        g.text(L"Esc", 478, 109, 36, 22, g.f_badge, HEX_MUTED, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
    }

    // Card 2: Engine & Language Direction
    g.rrect(20, 170, 520, 124, 16, HEX_CARD, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    g.text(L"\x7FFB\x8BD1\x5F15\x64CE\x4E0E\x65B9\x5411", 36, 178, 220, 22, g.f_sec, HEX_TEXT);
    // Segmented track
    g.rrect(36, 202, 488, 42, 11, HEX_TRACK, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    if (is_offline) {
        g.rrect(40, 206, 238, 34, 8, HEX_VIOLET_DIM, 1.f, HEX_VIOLET_BD, 1.f, 1.f);
    } else if (is_hov(HIT_TAB_OFFLINE)) {
        g.rrect(40, 206, 238, 34, 8, HEX_ELEVATED, 0.7f);
    }
    if (!is_offline) {
        g.rrect(282, 206, 238, 34, 8, HEX_CYAN_DIM, 1.f, HEX_CYAN_BD, 1.f, 1.f);
    } else if (is_hov(HIT_TAB_ONLINE)) {
        g.rrect(282, 206, 238, 34, 8, HEX_ELEVATED, 0.7f);
    }
    g.text(L"\x79BB\x7EBF\x6A21\x578B \x00B7 \x672C\x673A", 40, 206, 238, 34, g.f_btn,
           is_offline ? HEX_VIOLET_TXT : HEX_MUTED, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
    g.text(L"\x5728\x7EBF API \x00B7 \x6D41\x5F0F", 282, 206, 238, 34, g.f_btn,
           !is_offline ? HEX_CYAN : HEX_MUTED, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

    if (is_offline) {
        g.rrect(36, 248, 488, 36, 10, HEX_TRACK, 1.f, HEX_CARD_BORDER, 0.9f, 1.f);
        bool ja = (cfg.offline_direction == "ja->zh");
        if (!ja) g.rrect(40, 250, 238, 32, 7, HEX_ELEVATED_H, 1.f, HEX_BORDER_HI, 1.f, 1.f);
        else if (is_hov(HIT_DIR_EN_ZH)) g.rrect(40, 250, 238, 32, 7, HEX_ELEVATED, 0.7f);
        if (ja) g.rrect(282, 250, 238, 32, 7, HEX_ELEVATED_H, 1.f, HEX_BORDER_HI, 1.f, 1.f);
        else if (is_hov(HIT_DIR_JA_ZH)) g.rrect(282, 250, 238, 32, 7, HEX_ELEVATED, 0.7f);
        g.text(L"\x82F1\x8BED  \x2192  \x4E2D\x6587", 40, 250, 238, 32, g.f_chip,
               !ja ? HEX_TEXT : HEX_MUTED, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        g.text(L"\x65E5\x8BED  \x2192  \x4E2D\x6587", 282, 250, 238, 32, g.f_chip,
               ja ? HEX_TEXT : HEX_MUTED, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
    } else {
        g.rrect(36, 249, 212, 34, 9, is_hov(HIT_DD_SRC) ? HEX_ELEVATED : HEX_TRACK, 1.f, HEX_BORDER_HI, 0.9f, 1.f);
        g.text(utf8_to_wide(language_label(cfg.online_source)) + L"  \x25BE", 36, 249, 212, 34, g.f_chip, HEX_TEXT, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        bool can_swap = (cfg.online_source != "auto");
        g.rrect(258, 249, 44, 34, 9, is_hov(HIT_BTN_SWAP) ? HEX_ELEVATED_H : HEX_ELEVATED, 1.f, HEX_BORDER_HI, 0.8f, 1.f);
        g.text(L"\x21C4", 258, 249, 44, 34, g.f_btn, can_swap ? HEX_CYAN : HEX_SUBTLE, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        g.rrect(312, 249, 212, 34, 9, is_hov(HIT_DD_DST) ? HEX_CYAN_DIM : HEX_TRACK, 1.f, HEX_CYAN_BD, 0.95f, 1.f);
        g.text(utf8_to_wide(language_label(cfg.online_target)) + L"  \x25BE", 312, 249, 212, 34, g.f_chip, HEX_CYAN, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
    }

    // Card 3: Online API Presets & Credentials
    g.rrect(20, 308, 520, 182, 16, HEX_CARD, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    g.text(L"\x5728\x7EBF API \x914D\x7F6E", 36, 316, 160, 22, g.f_sec, HEX_TEXT);
    g.text(L"\x70B9\x9009\x5382\x5546\x81EA\x52A8\x586B\x5165\xFF0C\x53EA\x9700\x7C98\x8D34\x5BC6\x94A5", 200, 317, 324, 20, g.f_small, HEX_SUBTLE, 1.f, DWRITE_TEXT_ALIGNMENT_TRAILING);

    const auto& presets = vendor_presets();
    float px = 36.f;
    const float pws[5] = {84.f, 94.f, 94.f, 70.f, 98.f};
    for (int i = 0; i < 5 && i < static_cast<int>(presets.size()); ++i) {
        HitId hid = static_cast<HitId>(HIT_PRESET_0 + i);
        bool active = (cfg.api_base_url.rfind(presets[i].base_url, 0) == 0);
        uint32_t bg = active ? HEX_CYAN_DIM : (is_hov(hid) ? HEX_ELEVATED : HEX_TRACK);
        uint32_t bd = active ? HEX_CYAN : (is_hov(hid) ? HEX_BORDER_HI : HEX_CARD_BORDER);
        g.rrect(px, 344, pws[i], 28, 14, bg, 1.f, bd, 1.f, 1.f);
        g.text(utf8_to_wide(presets[i].name), px, 344, pws[i], 28, g.f_chip, active ? HEX_CYAN : HEX_TEXT_2, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);
        px += pws[i] + 12.f;
    }

    // Input frames around borderless EDIT controls
    auto draw_input_row = [&](const wchar_t* label, float y, float frame_w, int idx) {
        g.text(label, 36, y, 80, 30, g.f_small, HEX_MUTED);
        bool foc = (focused_edit_ == idx);
        g.rrect(116, y, frame_w, 30, 8, HEX_TRACK, 1.f, foc ? HEX_CYAN : HEX_BORDER_HI, foc ? 1.f : 0.8f, foc ? 1.3f : 1.f);
    };
    draw_input_row(L"API Key", 384, 408, 0);
    draw_input_row(L"Base URL", 416, 408, 1);
    draw_input_row(L"Model", 447, 310, 2);

    g.rrect(434, 447, 90, 30, 8, is_hov(HIT_BTN_SAVE_API) ? HEX_CYAN_H : HEX_CYAN, 1.f);
    g.text(L"\x4FDD\x5B58", 434, 447, 90, 30, g.f_btn, HEX_CYAN_DARK, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

    // Card 4: 4 modern Toggle Switches
    g.rrect(20, 504, 520, 60, 16, HEX_CARD, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    auto draw_sw_item = [&](float x, const wchar_t* lbl, bool on, HitId id) {
        g.text(lbl, x + 4, 514, 68, 40, g.f_small, on ? HEX_TEXT : HEX_MUTED);
        g.draw_toggle(x + 70, 523, on, is_hov(id));
    };
    draw_sw_item(34, L"\x6EDA\x8F6E\x79D2\x9690", cfg.dismiss_on_wheel, HIT_SW_WHEEL);
    draw_sw_item(158, L"\x70B9\x51FB\x79D2\x9690", cfg.dismiss_on_click, HIT_SW_CLICK);
    draw_sw_item(282, L"\x5207\x7A97\x79D2\x9690", cfg.dismiss_on_window_switch, HIT_SW_SWITCH);
    draw_sw_item(406, L"\x60AC\x6D6E\x7403", cfg.show_bubble, HIT_SW_BUBBLE);

    // Card 5: Diagnostics Footer
    g.rrect(20, 578, 520, 58, 16, HEX_CARD, 1.f, HEX_CARD_BORDER, 1.f, 1.f);
    auto packs = service_.installed_packs();
    std::wstring pinfo = L"\x79BB\x7EBF\x5305: ";
    if (packs.empty()) pinfo += L"\x672A\x627E\x5230 packs/";
    else {
        for (size_t i = 0; i < packs.size(); ++i) {
            if (i > 0) pinfo += L" \x00B7 ";
            pinfo += utf8_to_wide(packs[i].id);
        }
    }
    pinfo += L"   OCR: ";
    for (size_t i = 0; i < cached_ocr_langs_.size(); ++i) {
        if (i > 0) pinfo += L", ";
        pinfo += utf8_to_wide(cached_ocr_langs_[i]);
    }
    std::wstring pdir = cfg.packs_dir.empty() ? default_packs_dir() : utf8_to_wide(cfg.packs_dir);
    bool bundled_ja = has_bundled_ocr("ja", pdir);
    if (bundled_ja) {
        if (!cached_ocr_langs_.empty()) pinfo += L", ";
        pinfo += L"ja(\x5185\x7F6E)";
    } else if (!has_ja_ocr_) {
        pinfo += L" (\x7F3A\x65E5\x8BED)";
    }
    g.text(pinfo, 36, 586, 390, 20, g.f_small, HEX_VIOLET_TXT, 0.9f);

    std::wstring cbtn = L"\x6E05\x7F13\x5B58 (" + std::to_wstring(service_.cache_size()) + L")";
    g.rrect(434, 589, 90, 26, 8, is_hov(HIT_BTN_CLEAR_CACHE) ? HEX_ELEVATED_H : HEX_ELEVATED, 1.f, HEX_BORDER_HI, 0.8f, 1.f);
    g.text(cbtn, 434, 589, 90, 26, g.f_badge, HEX_TEXT_2, 1.f, DWRITE_TEXT_ALIGNMENT_CENTER);

    g.text(utf8_to_wide(last_status_), 36, 608, 488, 22, g.f_small,
           last_status_err_ ? HEX_DANGER : (busy_ ? HEX_VIOLET_TXT : HEX_MUTED));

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
        last_status_ = std::string("\xE5\xB7\xB2\xE5\x88\x87\xE6\x8D\xA2\xE5\x88\xB0 ") + p.name + "\xEF\xBC\x8C\xE8\xAF\xB7\xE7\xB2\x98\xE8\xB4\xB4 API Key";
        last_status_err_ = false;
        InvalidateRect(hwnd_, nullptr, FALSE);
        return;
    }

    switch (id) {
        case HIT_BTN_FULL: trigger_fullscreen(); break;
        case HIT_BTN_REGION: trigger_region(); break;
        case HIT_BTN_CLEAR: clear_overlay("btn"); break;
        case HIT_TAB_OFFLINE: cfg.engine = EngineMode::Offline; service_.set_config(cfg); break;
        case HIT_TAB_ONLINE: cfg.engine = EngineMode::Online; service_.set_config(cfg); break;
        case HIT_DIR_EN_ZH: cfg.offline_direction = "en->zh"; service_.set_config(cfg); break;
        case HIT_DIR_JA_ZH: cfg.offline_direction = "ja->zh"; service_.set_config(cfg); break;
        case HIT_DD_SRC: show_lang_menu(true); return;
        case HIT_DD_DST: show_lang_menu(false); return;
        case HIT_BTN_SWAP:
            if (cfg.online_source == "auto") {
                last_status_ = "\xE8\xAF\xB7\xE5\x85\x88\xE9\x80\x89\xE6\x8B\xA9\xE5\x85\xB7\xE4\xBD\x93\xE6\xBA\x90\xE8\xAF\xAD\xE8\xA8\x80\xE5\x86\x8D\xE4\xBA\x92\xE6\x8D\xA2";
                last_status_err_ = false;
            } else {
                std::swap(cfg.online_source, cfg.online_target);
                service_.set_config(cfg);
            }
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
            cfg.show_bubble = !cfg.show_bubble;
            service_.set_config(cfg);
            bubble_.set_visible(cfg.show_bubble);
            break;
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
    wcscpy_s(nid.szTip, L"ScreenLens v2 (Alt+Q / Alt+W)");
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
            SetTextColor(hdc, RGB(241, 245, 249));
            SetBkColor(hdc, RGB(11, 17, 28));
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
