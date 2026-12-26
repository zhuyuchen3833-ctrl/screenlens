#pragma once
#include <string>
#include <vector>

namespace sl {

enum class EngineMode {
    Offline = 0,
    Online = 1,
};

struct VendorPreset {
    const char* name;
    const char* base_url;
    const char* model;
};

struct LanguageOption {
    const char* code;
    const char* label;
};

struct AppConfig {
    EngineMode engine = EngineMode::Offline;
    // Offline mode: explicit "en->zh" or "ja->zh" only
    std::string offline_direction = "en->zh";
    // Online mode: free source -> target
    std::string online_source = "auto";
    std::string online_target = "zh";

    std::string api_base_url = "https://api.deepseek.com/v1";
    std::string api_model = "deepseek-chat";
    std::string api_key;

    bool dismiss_on_wheel = true;
    bool dismiss_on_click = true;
    bool dismiss_on_window_switch = true;
    bool show_bubble = true;
    int bubble_x = -1;
    int bubble_y = -1;
    // UI material theme: "mica" | "obsidian" | "paper"
    std::string ui_theme = "mica";
    // Glass opacity 0..255 (0xEC = ~92% frosted tint to prevent English ghosting through Chinese)
    int glass_alpha = 0xEC;

    std::string packs_dir; // empty = auto (<exe_dir>\packs or <localappdata>\ScreenLens\packs)
};

const std::vector<VendorPreset>& vendor_presets();
const std::vector<LanguageOption>& online_source_options();
const std::vector<LanguageOption>& online_target_options();
std::string language_label(const std::string& code);

std::wstring app_data_dir();
std::wstring exe_dir();
std::wstring default_packs_dir();

AppConfig load_config();
void save_config(const AppConfig& cfg);

} // namespace sl
