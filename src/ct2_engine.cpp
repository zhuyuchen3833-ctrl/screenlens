#include "ct2_engine.h"
#include "spm_tokenizer.h"
#include "utf8.h"
#include <ctranslate2/translator.h>
#include <algorithm>
#include <filesystem>
#include <fstream>

namespace sl {
namespace fs = std::filesystem;

struct Ct2EngineManager::LoadedPack {
    std::string id;
    bool is_nllb = false;
    std::unique_ptr<UnigramTokenizer> tokenizer;
    std::unique_ptr<ctranslate2::Translator> translator;
};

static std::vector<unsigned char> read_all_bytes(const fs::path& p) {
    std::ifstream in(p, std::ios::binary | std::ios::ate);
    if (!in) throw std::runtime_error("Cannot open file");
    auto sz = in.tellg();
    in.seekg(0, std::ios::beg);
    std::vector<unsigned char> buf(static_cast<size_t>(sz));
    in.read(reinterpret_cast<char*>(buf.data()), sz);
    return buf;
}

static std::string nllb_lang_tag(const std::string& code) {
    if (code == "en") return "eng_Latn";
    if (code == "ja") return "jpn_Jpan";
    if (code == "ko") return "kor_Hang";
    if (code == "zh") return "zho_Hans";
    if (code == "fr") return "fra_Latn";
    if (code == "de") return "deu_Latn";
    if (code == "es") return "spa_Latn";
    if (code == "ru") return "rus_Cyrl";
    return "eng_Latn";
}

static bool is_cjk_cp(char32_t cp) {
    return (cp >= 0x3000 && cp <= 0x30FF) || (cp >= 0x3400 && cp <= 0x4DBF) ||
           (cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0xFF00 && cp <= 0xFFEF);
}

// Clean Chinese typography: drop spaces before/after CJK punctuation and normalize trailing ASCII punct.
static std::string polish_zh_output(const std::string& raw) {
    std::vector<char32_t> cps;
    size_t pos = 0;
    while (pos < raw.size()) cps.push_back(next_utf8_cp(raw, pos));

    std::string out;
    out.reserve(raw.size() + 8);
    for (size_t i = 0; i < cps.size(); ++i) {
        char32_t c = cps[i];
        char32_t prev = (i > 0) ? cps[i - 1] : 0;
        char32_t next = (i + 1 < cps.size()) ? cps[i + 1] : 0;

        // Drop space adjacent to CJK punctuation or between two CJK chars
        if (c == ' ' && ((prev && is_cjk_cp(prev) && next && (is_cjk_cp(next) || next == '.' || next == ',' || next == '?' || next == '!' || next == ':' || next == ';')) ||
                         (next && is_cjk_cp(next) && prev && (prev == '.' || prev == ',' || prev == '?' || prev == '!' || prev == ':' || prev == ';')))) {
            continue;
        }
        // Convert ASCII punctuation immediately following CJK into crisp fullwidth Chinese punctuation
        if (prev && is_cjk_cp(prev)) {
            if (c == '.') { append_utf8_cp(out, 0x3002); continue; } // 。
            if (c == ',') { append_utf8_cp(out, 0xFF0C); continue; } // ，
            if (c == '?') { append_utf8_cp(out, 0xFF1F); continue; } // ？
            if (c == '!') { append_utf8_cp(out, 0xFF01); continue; } // ！
        }
        append_utf8_cp(out, c);
    }
    return trim_utf8(out);
}

Ct2EngineManager::Ct2EngineManager() = default;
Ct2EngineManager::~Ct2EngineManager() = default;

std::vector<InstalledPack> Ct2EngineManager::scan_packs(const std::wstring& packs_root) const {
    std::vector<InstalledPack> out;
    std::error_code ec;
    if (!fs::is_directory(packs_root, ec)) return out;
    for (const auto& entry : fs::directory_iterator(packs_root, ec)) {
        if (!entry.is_directory()) continue;
        std::string id = entry.path().filename().string();
        bool has_model = fs::is_regular_file(entry.path() / "model.bin", ec);
        if (!has_model) continue;

        bool has_bpe_spm = fs::is_regular_file(entry.path() / "sentencepiece.bpe.model", ec);
        if (has_bpe_spm) {
            out.push_back({id, "*", "*", true, entry.path().wstring()});
            continue;
        }

        auto dash = id.find('-');
        if (dash == std::string::npos || dash == 0 || dash + 1 >= id.size()) continue;
        bool has_spm = fs::is_regular_file(entry.path() / "source.spm", ec);
        bool has_vocab = false;
        for (const auto& f : fs::directory_iterator(entry.path(), ec)) {
            if (f.path().filename().string().find("vocabulary") != std::string::npos) {
                has_vocab = true;
                break;
            }
        }
        if (has_spm && has_vocab) {
            out.push_back({id, id.substr(0, dash), id.substr(dash + 1), false, entry.path().wstring()});
        }
    }
    std::sort(out.begin(), out.end(), [](const auto& a, const auto& b) { return a.id < b.id; });
    return out;
}

bool Ct2EngineManager::translate_one(const InstalledPack& pack,
                                     const std::string& src_lang,
                                     const std::string& dst_lang,
                                     const std::string& text,
                                     std::string& out_translation,
                                     std::string& out_error) {
    out_translation.clear();
    out_error.clear();
    std::shared_ptr<LoadedPack> loaded;
    try {
        {
            std::lock_guard<std::mutex> lock(mu_);
            auto it = index_.find(pack.id);
            if (it != index_.end()) {
                lru_.splice(lru_.begin(), lru_, it->second);
                loaded = it->second->second;
            }
        }
        if (!loaded) {
            fs::path spm_path = pack.is_nllb
                ? (fs::path(pack.dir) / "sentencepiece.bpe.model")
                : (fs::path(pack.dir) / "source.spm");
            auto spm_bytes = read_all_bytes(spm_path);
            auto spm_data = parse_sentencepiece_model(spm_bytes);
            auto tok = std::make_unique<UnigramTokenizer>(spm_data, pack.is_nllb);

            // Single-threaded per replica avoids OPENMP_RUNTIME=NONE spinlock deadlocks on MSVC /MT
            ctranslate2::ReplicaPoolConfig pool_cfg;
            pool_cfg.num_threads_per_replica = 1;
            pool_cfg.max_queued_batches = 2;

            std::string dir_utf8 = wide_to_utf8(pack.dir);
            auto tr = std::make_unique<ctranslate2::Translator>(
                dir_utf8,
                ctranslate2::Device::CPU,
                ctranslate2::ComputeType::INT8,
                std::vector<int>{0},
                false,
                pool_cfg);

            auto lp = std::make_shared<LoadedPack>();
            lp->id = pack.id;
            lp->is_nllb = pack.is_nllb;
            lp->tokenizer = std::move(tok);
            lp->translator = std::move(tr);

            std::lock_guard<std::mutex> lock(mu_);
            auto it = index_.find(pack.id);
            if (it != index_.end()) {
                loaded = it->second->second;
            } else {
                lru_.emplace_front(pack.id, lp);
                index_[pack.id] = lru_.begin();
                loaded = lp;
                while (lru_.size() > 2) {
                    index_.erase(lru_.back().first);
                    lru_.pop_back();
                }
            }
        }

        auto src_tokens = loaded->tokenizer->encode_pieces(text, true);
        if (src_tokens.empty()) return true;

        ctranslate2::TranslationOptions opts;
        size_t max_len = src_tokens.size() * 3 + 16;
        if (max_len < 24) max_len = 24;
        if (max_len > 512) max_len = 512;
        opts.max_decoding_length = max_len;

        std::vector<ctranslate2::TranslationResult> results;
        {
            std::lock_guard<std::mutex> tlock(translate_mu_);
            if (loaded->is_nllb) {
                src_tokens.insert(src_tokens.begin(), nllb_lang_tag(src_lang));
                opts.beam_size = 1;
                opts.repetition_penalty = 1.05f;
                std::string tgt_tag = nllb_lang_tag(dst_lang);
                results = loaded->translator->translate_batch({src_tokens}, {{tgt_tag}}, opts);
            } else {
                opts.beam_size = 1;
                opts.repetition_penalty = 1.05f;
                opts.no_repeat_ngram_size = 0;
                results = loaded->translator->translate_batch({src_tokens}, opts);
            }
        }

        if (!results.empty() && !results[0].hypotheses.empty()) {
            std::string decoded = loaded->tokenizer->decode_pieces(results[0].hypotheses[0]);
            out_translation = (dst_lang == "zh") ? polish_zh_output(decoded) : decoded;
        }
        return true;
    } catch (const std::exception& e) {
        out_error = e.what();
        return false;
    }
}

void Ct2EngineManager::clear() {
    std::lock_guard<std::mutex> lock(mu_);
    lru_.clear();
    index_.clear();
}

} // namespace sl
