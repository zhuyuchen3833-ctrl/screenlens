#include "cache.h"
#include "config.h"
#include "utf8.h"
#include <filesystem>
#include <fstream>
#include <sstream>

namespace sl {
namespace fs = std::filesystem;

static std::wstring cache_path() {
    return app_data_dir() + L"\\cache.tsv";
}

static std::string escape_tab_nl(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (char ch : s) {
        if (ch == '\\') out += "\\\\";
        else if (ch == '\t') out += "\\t";
        else if (ch == '\n') out += "\\n";
        else if (ch == '\r') out += "\\r";
        else out.push_back(ch);
    }
    return out;
}

static std::string unescape_tab_nl(const std::string& s) {
    std::string out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '\\' && i + 1 < s.size()) {
            char n = s[++i];
            if (n == 't') out.push_back('\t');
            else if (n == 'n') out.push_back('\n');
            else if (n == 'r') out.push_back('\r');
            else out.push_back(n);
        } else {
            out.push_back(s[i]);
        }
    }
    return out;
}

TranslationCache::TranslationCache(size_t max_entries) : max_entries_(max_entries) {}

std::string TranslationCache::make_key(const std::string& text,
                                       const std::string& src,
                                       const std::string& dst,
                                       const std::string& engine) {
    return engine + "|" + src + "->" + dst + "|" + trim_utf8(text);
}

std::optional<std::string> TranslationCache::get(const std::string& key) {
    std::lock_guard<std::mutex> lock(mu_);
    auto it = index_.find(key);
    if (it == index_.end()) return std::nullopt;
    lru_.splice(lru_.begin(), lru_, it->second);
    return it->second->second;
}

void TranslationCache::put(const std::string& key, const std::string& value) {
    if (key.empty() || value.empty()) return;
    std::lock_guard<std::mutex> lock(mu_);
    auto it = index_.find(key);
    if (it != index_.end()) {
        it->second->second = value;
        lru_.splice(lru_.begin(), lru_, it->second);
        return;
    }
    lru_.emplace_front(key, value);
    index_[key] = lru_.begin();
    while (lru_.size() > max_entries_) {
        index_.erase(lru_.back().first);
        lru_.pop_back();
    }
}

void TranslationCache::clear() {
    {
        std::lock_guard<std::mutex> lock(mu_);
        lru_.clear();
        index_.clear();
    }
    std::error_code ec;
    fs::remove(fs::path(cache_path()), ec);
}

size_t TranslationCache::size() const {
    std::lock_guard<std::mutex> lock(mu_);
    return lru_.size();
}

void TranslationCache::load_from_disk() {
    std::ifstream in(fs::path(cache_path()), std::ios::binary);
    if (!in) return;
    std::string line;
    std::lock_guard<std::mutex> lock(mu_);
    while (std::getline(in, line)) {
        auto tab = line.find('\t');
        if (tab == std::string::npos) continue;
        std::string k = unescape_tab_nl(line.substr(0, tab));
        std::string v = unescape_tab_nl(line.substr(tab + 1));
        if (k.empty() || v.empty()) continue;
        if (index_.count(k)) continue;
        lru_.emplace_back(std::move(k), std::move(v));
        auto back = std::prev(lru_.end());
        index_[back->first] = back;
        if (lru_.size() >= max_entries_) break;
    }
}

void TranslationCache::save_to_disk() {
    std::vector<std::pair<std::string, std::string>> snapshot;
    {
        std::lock_guard<std::mutex> lock(mu_);
        snapshot.assign(lru_.begin(), lru_.end());
    }
    auto target = fs::path(cache_path());
    auto tmp = fs::path(cache_path() + L".tmp");
    {
        std::ofstream out(tmp, std::ios::binary | std::ios::trunc);
        if (!out) return;
        for (const auto& [k, v] : snapshot) {
            out << escape_tab_nl(k) << '\t' << escape_tab_nl(v) << '\n';
        }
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
