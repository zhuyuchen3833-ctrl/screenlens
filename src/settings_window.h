#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <string>
#include <vector>
#include "floating_bubble.h"
#include "hooks.h"
#include "overlay_window.h"
#include "region_selector.h"
#include "translator_service.h"

namespace sl {

class SettingsWindow {
public:
    SettingsWindow();
    ~SettingsWindow();

    bool create(HINSTANCE hInst);
    void show(bool focus = true);
    HWND hwnd() const { return hwnd_; }

private:
    enum NavTab : int {
        NAV_OVERVIEW = 0,
        NAV_ENGINE = 1,
        NAV_PREFS = 2,
    };

    enum HitId : int {
        HIT_NONE = 0,
        // Sidebar nav
        HIT_NAV_OVERVIEW,
        HIT_NAV_ENGINE,
        HIT_NAV_PREFS,
        // Overview tab
        HIT_BTN_FULL,
        HIT_BTN_REGION,
        HIT_LINK_ENGINE,
        HIT_SRC_LANG,
        HIT_BTN_SWAP,
        HIT_DST_LANG,
        HIT_SW_BUBBLE_QUICK,
        // Engine tab
        HIT_SEG_ONLINE,
        HIT_SEG_OFFLINE,
        HIT_PRESET_0,
        HIT_PRESET_1,
        HIT_PRESET_2,
        HIT_PRESET_3,
        HIT_PRESET_4,
        HIT_BTN_SAVE_API,
        HIT_TOGGLE_ADVANCED,
        HIT_PACK_EN_ZH,
        HIT_PACK_JA_ZH,
        // Prefs tab
        HIT_SW_WHEEL,
        HIT_SW_CLICK,
        HIT_SW_SWITCH,
        HIT_SW_BUBBLE,
        HIT_THEME_MICA,
        HIT_THEME_OBSIDIAN,
        HIT_THEME_PAPER,
        HIT_BTN_CLEAR_CACHE,
    };

    struct HitRect {
        HitId id = HIT_NONE;
        float x = 0, y = 0, w = 0, h = 0; // logical DIPs
        bool contains(float px, float py) const {
            return px >= x && px <= x + w && py >= y && py <= y + h;
        }
    };

    static LRESULT CALLBACK wnd_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam);
    static LRESULT CALLBACK edit_subclass_proc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam, UINT_PTR uid, DWORD_PTR data);

    void create_edits();
    void update_edit_visibility();
    void sync_edits_from_config();
    void pull_edits_into_config(AppConfig& cfg);
    void apply_dwm_theme();
    void refresh_edit_brush();
    void layout_hits();
    void paint_d2d();
    HitId hit_test(float lx, float ly) const;
    void on_click(HitId id);
    void show_lang_menu(bool is_source);
    void show_offline_dir_menu();

    void register_hotkeys();
    void add_tray_icon();
    void remove_tray_icon();
    void show_tray_menu();
    void trigger_fullscreen();
    void trigger_region();
    void clear_overlay(const char* reason);
    void on_render_msg(RenderPayload* payload);
    void on_status_msg(StatusPayload* payload);

    HINSTANCE hInst_ = nullptr;
    HWND hwnd_ = nullptr;
    HICON icon_ = nullptr;
    HFONT edit_font_ = nullptr;
    HBRUSH edit_bg_brush_ = nullptr;
    COLORREF edit_text_rgb_ = RGB(18, 21, 26);
    COLORREF edit_bg_rgb_ = RGB(236, 239, 243);
    int dpi_ = 96;

    NavTab active_tab_ = NAV_OVERVIEW;
    bool show_advanced_api_ = false;

    HWND edit_key_ = nullptr;
    HWND edit_url_ = nullptr;
    HWND edit_model_ = nullptr;
    int focused_edit_ = -1; // 0=key, 1=url, 2=model

    std::vector<HitRect> hits_;
    HitId hover_id_ = HIT_NONE;
    HitId press_id_ = HIT_NONE;
    bool tracking_mouse_ = false;

    OverlayWindow overlay_;
    FloatingBubble bubble_;
    RegionSelector region_;
    GlobalHooks hooks_;
    TranslatorService service_;
    bool tray_added_ = false;
    bool busy_ = false;
    bool last_status_err_ = false;
    std::string last_status_;
    std::vector<std::string> cached_ocr_langs_;
    bool has_ja_ocr_ = false;
    bool has_bundled_ja_ocr_ = false;

    struct Impl;
    Impl* impl_ = nullptr;
};

} // namespace sl
