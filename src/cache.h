#pragma once
#include <list>
#include <mutex>
#include <optional>
#include <string>
#include <unordered_map>

namespace sl {

class TranslationCache {
public:
    explicit TranslationCache(size_t max_entries = 2000);
    static std::string make_key(const std::string& text,
                                const std::string& src,
                                const std::string& dst,
                                const std::string& engine);

    std::optional<std::string> get(const std::string& key);
    void put(const std::string& key, const std::string& value);
    void clear();
    size_t size() const;

    void load_from_disk();
    void save_to_disk();

private:
    size_t max_entries_;
    mutable std::mutex mu_;
    std::list<std::pair<std::string, std::string>> lru_;
    std::unordered_map<std::string, decltype(lru_)::iterator> index_;
};

} // namespace sl
