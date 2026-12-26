#pragma once
#include <list>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace sl {

struct InstalledPack {
    std::string id;     // e.g. "nllb-200", "en-zh", "ja-zh"
    std::string src;    // "en", "ja", or "*" for multilingual NLLB
    std::string dst;    // "zh" or "*"
    bool is_nllb = false;
    std::wstring dir;
};

class Ct2EngineManager {
public:
    Ct2EngineManager();
    ~Ct2EngineManager();

    std::vector<InstalledPack> scan_packs(const std::wstring& packs_root) const;
    bool translate_one(const InstalledPack& pack,
                       const std::string& src_lang,
                       const std::string& dst_lang,
                       const std::string& text,
                       std::string& out_translation,
                       std::string& out_error);
    void clear();

private:
    struct LoadedPack;
    std::mutex mu_;
    std::mutex translate_mu_;
    std::list<std::pair<std::string, std::shared_ptr<LoadedPack>>> lru_;
    std::unordered_map<std::string, decltype(lru_)::iterator> index_;
};

} // namespace sl
