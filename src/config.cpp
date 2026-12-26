#include "config.h"
#include "utf8.h"
#include <shlobj.h>
#include <fstream>
#include <sstream>
#include <filesystem>

namespace sl {
namespace fs = std::filesystem;

const std::vector<VendorPreset>& vendor_presets() {
    static const std::vector<VendorPreset> kPresets = {
        {"DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"},
        {"\xE7\xA1\x85\xE5\x9F\xBA\xE6\xB5\x81\xE5\x8A\xA8", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct"},
        {"\xE9\x80\x9A\xE4\xB9\x89\xE5\x8D\x83\xE9\x97\xAE", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-turbo"},
        {"Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"},
        {"\xE6\x99\xBA\xE8\xB0\xB1 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash"},
    };
    return kPresets;
}

const std::vector<LanguageOption>& online_source_options() {
    static const std::vector<LanguageOption> kSrc = {
        {"auto", "\xE8\x87\xAA\xE5\x8A\xA8\xE8\xAF\x86\xE5\x88\xAB"},
        {"en", "\xE8\x8B\xB1\xE8\xAF\xAD"},
        {"ja", "\xE6\x97\xA5\xE8\xAF\xAD"},
        {"ko", "\xE9\x9F\xA9\xE8\xAF\xAD"},
        {"zh", "\xE4\xB8\xAD\xE6\x96\x87"},
        {"fr", "\xE6\xB3\x95\xE8\xAF\xAD"},
        {"de", "\xE5\xBE\xB7\xE8\xAF\xAD"},
        {"es", "\xE8\xA5\xBF\xE7\x8F\xAD\xE7\x89\x99\xE8\xAF\xAD"},
        {"ru", "\xE4\xBF\x84\xE8\xAF\xAD"},
    };
    return kSrc;
}

const std::vector<LanguageOption>& online_target_options() {
    static const std::vector<LanguageOption> kDst = {
        {"zh", "\xE4\xB8\xAD\xE6\x96\x87"},
        {"en", "\xE8\x8B\xB1\xE8\xAF\xAD"},
        {"ja", "\xE6\x97\xA5\xE8\xAF\xAD"},
        {"ko", "\xE9\x9F\xA9\xE8\xAF\xAD"},
        {"fr", "\xE6\xB3\x95\xE8\xAF\xAD"},
        {"de", "\xE5\xBE\xB7\xE8\xAF\xAD"},
        {"es", "\xE8\xA5\xBF\xE7\x8F\xAD\xE7\x89\x99\xE8\xAF\xAD"},
        {"ru", "\xE4\xBF\x84\xE8\xAF\xAD"},
    };
    return kDst;
}

std::string language_label(const std::string& code) {
    for (const auto& opt : online_source_options()) {
        if (code == opt.code) return opt.label;
    }
    for (const auto& opt : online_target_options()) {
        if (code == opt.code) return opt.label;
    }
    return code;
}

std::wstring app_data_dir() {
    PWSTR raw = nullptr;
    std::wstring dir;
    if (SUCCEEDED(SHGetKnownFolderPath(FOLDERID_LocalAppData, 0, nullptr, &raw)) && raw) {
        dir = std::wstring(raw) + L"\\ScreenLens";
        CoTaskMemFree(raw);
    } else {
        dir = exe_dir();
    }
    std::error_code ec;
    fs::create_directories(dir, ec);
    return dir;
}

std::wstring exe_dir() {
    wchar_t buf[MAX_PATH]{};
    DWORD n = GetModuleFileNameW(nullptr, buf, MAX_PATH);
    std::wstring p(buf, n);
    auto pos = p.find_last_of(L"\\/");
    return pos == std::wstring::npos ? L"." : p.substr(0, pos);
}

std::wstring default_packs_dir() {
    auto beside = exe_dir() + L"\\packs";
    std::error_code ec;
    if (fs::is_directory(beside, ec)) return beside;
    auto data = app_data_dir() + L"\\packs";
    fs::create_directories(data, ec);
    return data;
}

static std::wstring config_path() {
    return app_data_dir() + L"\\config.ini";
}

AppConfig load_config() {
    AppConfig cfg;
    std::ifstream in(fs::path(config_path()), std::ios::binary);
    if (!in) return cfg;

    std::string line;
    while (std::getline(in, line)) {
        line = trim_utf8(line);
        if (line.empty() || line[0] == '#' || line[0] == ';' || line[0] == '[') continue;
        auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string k = trim_utf8(line.substr(0, eq));
        std::string v = trim_utf8(line.substr(eq + 1));

        if (k == "engine") cfg.engine = (v == "online") ? EngineMode::Online : EngineMode::Offline;
        else if (k == "offline_direction") cfg.offline_direction = (v == "ja->zh") ? "ja->zh" : "en->zh";
        else if (k == "online_source") cfg.online_source = v.empty() ? "auto" : v;
        else if (k == "online_target") cfg.online_target = (v.empty() || v == "auto") ? "zh" : v;
        else if (k == "api_base_url" && !v.empty()) cfg.api_base_url = v;
        else if (k == "api_model" && !v.empty()) cfg.api_model = v;
        else if (k == "api_key") cfg.api_key = v;
        else if (k == "dismiss_on_wheel") cfg.dismiss_on_wheel = (v != "0");
        else if (k == "dismiss_on_click") cfg.dismiss_on_click = (v != "0");
        else if (k == "dismiss_on_window_switch") cfg.dismiss_on_window_switch = (v != "0");
        else if (k == "show_bubble") cfg.show_bubble = (v != "0");
        else if (k == "bubble_x") cfg.bubble_x = std::atoi(v.c_str());
        else if (k == "bubble_y") cfg.bubble_y = std::atoi(v.c_str());
        else if (k == "ui_theme") {
            if (v == "obsidian" || v == "paper" || v == "mica") cfg.ui_theme = v;
        }
        else if (k == "glass_alpha") {
            int a = std::atoi(v.c_str());
            if (a >= 100 && a <= 255) cfg.glass_alpha = a;
        } else if (k == "packs_dir") cfg.packs_dir = v;
    }
    return cfg;
}

void save_config(const AppConfig& cfg) {
    auto target = fs::path(config_path());
    auto tmp = fs::path(config_path() + L".tmp");
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        out << "engine=" << (cfg.engine == EngineMode::Online ? "online" : "offline") << "\n";
        out << "offline_direction=" << (cfg.offline_direction == "ja->zh" ? "ja->zh" : "en->zh") << "\n";
        out << "online_source=" << cfg.online_source << "\n";
        out << "online_target=" << cfg.online_target << "\n";
        out << "api_base_url=" << cfg.api_base_url << "\n";
        out << "api_model=" << cfg.api_model << "\n";
        out << "api_key=" << cfg.api_key << "\n";
        out << "dismiss_on_wheel=" << (cfg.dismiss_on_wheel ? "1" : "0") << "\n";
        out << "dismiss_on_click=" << (cfg.dismiss_on_click ? "1" : "0") << "\n";
        out << "dismiss_on_window_switch=" << (cfg.dismiss_on_window_switch ? "1" : "0") << "\n";
        out << "show_bubble=" << (cfg.show_bubble ? "1" : "0") << "\n";
        out << "bubble_x=" << cfg.bubble_x << "\n";
        out << "bubble_y=" << cfg.bubble_y << "\n";
        out << "ui_theme=" << cfg.ui_theme << "\n";
        out << "glass_alpha=" << cfg.glass_alpha << "\n";
        if (!cfg.packs_dir.empty()) out << "packs_dir=" << cfg.packs_dir << "\n";
    }
    std::error_code ec;
    fs::rename(tmp, target, ec);
    if (ec) {
        fs::remove(target, ec);
        ec.clear();
        fs::rename(tmp, target, ec);
    }
}

} // namespace sl
