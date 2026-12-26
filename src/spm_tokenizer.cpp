#include "spm_tokenizer.h"
#include "utf8.h"
#include <algorithm>
#include <cstring>
#include <limits>
#include <stdexcept>

namespace sl {

static uint64_t read_varint(const unsigned char* data, size_t size, size_t& pos) {
    uint64_t result = 0;
    int shift = 0;
    while (pos < size && shift < 64) {
        unsigned char b = data[pos++];
        result |= static_cast<uint64_t>(b & 0x7F) << shift;
        if ((b & 0x80) == 0) return result;
        shift += 7;
    }
    throw std::runtime_error("Truncated protobuf varint");
}

static void skip_field(const unsigned char* data, size_t size, size_t& pos, uint64_t wire) {
    switch (wire) {
        case 0: read_varint(data, size, pos); break;
        case 1: pos = (std::min)(size, pos + 8); break;
        case 2: {
            uint64_t len = read_varint(data, size, pos);
            pos = (std::min)(size, pos + static_cast<size_t>(len));
            break;
        }
        case 5: pos = (std::min)(size, pos + 4); break;
        default: throw std::runtime_error("Unsupported protobuf wire type");
    }
}

SentencePieceData parse_sentencepiece_model(const std::vector<unsigned char>& bytes) {
    SentencePieceData out;
    const unsigned char* data = bytes.data();
    size_t size = bytes.size();
    size_t pos = 0;
    while (pos < size) {
        uint64_t tag = read_varint(data, size, pos);
        uint64_t field = tag >> 3;
        uint64_t wire = tag & 7;
        if (field == 1 && wire == 2) {
            uint64_t msg_len = read_varint(data, size, pos);
            size_t end = (std::min)(size, pos + static_cast<size_t>(msg_len));
            std::string piece;
            float score = 0.f;
            while (pos < end) {
                uint64_t ptag = read_varint(data, size, pos);
                uint64_t pfield = ptag >> 3;
                uint64_t pwire = ptag & 7;
                if (pfield == 1 && pwire == 2) {
                    uint64_t slen = read_varint(data, size, pos);
                    size_t send = (std::min)(end, pos + static_cast<size_t>(slen));
                    piece.assign(reinterpret_cast<const char*>(data + pos), send - pos);
                    pos = send;
                } else if (pfield == 2 && pwire == 5 && pos + 4 <= end) {
                    std::memcpy(&score, data + pos, 4);
                    pos += 4;
                } else {
                    skip_field(data, end, pos, pwire);
                }
            }
            out.pieces.push_back(std::move(piece));
            out.scores.push_back(score);
        } else {
            skip_field(data, size, pos, wire);
        }
    }
    return out;
}

static constexpr const char* kMetaspace = "\xE2\x96\x81"; // U+2581
static constexpr const char* kUnk = "<unk>";
static constexpr const char* kPad = "<pad>";
static constexpr const char* kEos = "</s>";
static constexpr const char* kBos = "<s>";

static std::string normalise_for_spm(const std::string& utf8) {
    std::string trimmed = trim_utf8(utf8);
    if (trimmed.empty()) return {};
    std::string out = kMetaspace;
    bool prev_space = false;
    size_t pos = 0;
    while (pos < trimmed.size()) {
        char32_t cp = next_utf8_cp(trimmed, pos);
        bool is_ws = (cp == ' ' || cp == '\t' || cp == '\r' || cp == '\n' || cp == 0x3000);
        if (is_ws) {
            if (!prev_space) {
                out += kMetaspace;
                prev_space = true;
            }
        } else {
            append_utf8_cp(out, cp);
            prev_space = false;
        }
    }
    return out;
}

UnigramTokenizer::UnigramTokenizer(const SentencePieceData& model, bool is_bpe)
    : root_(std::make_unique<TrieNode>()), pieces_(model.pieces), is_bpe_(is_bpe) {
    if (is_bpe_) {
        bpe_scores_.reserve(model.pieces.size());
        for (size_t i = 0; i < model.pieces.size(); ++i) {
            const auto& p = model.pieces[i];
            if (p.empty() || p == kUnk || p == kEos || p == kBos || p == kPad) continue;
            float sc = (i < model.scores.size()) ? model.scores[i] : -1e9f;
            bpe_scores_.emplace(p, sc);
        }
        return;
    }
    float min_score = 0.f;
    bool has_score = false;
    for (size_t i = 0; i < model.pieces.size(); ++i) {
        const auto& p = model.pieces[i];
        float sc = (i < model.scores.size()) ? model.scores[i] : 0.f;
        if (!has_score || sc < min_score) {
            min_score = sc;
            has_score = true;
        }
        if (p.empty() || p == kUnk || p == kEos || p == kBos || p == kPad) continue;
        TrieNode* node = root_.get();
        size_t pos = 0;
        while (pos < p.size()) {
            char32_t cp = next_utf8_cp(p, pos);
            auto& child = node->children[cp];
            if (!child) child = std::make_unique<TrieNode>();
            node = child.get();
        }
        if (node->piece_index < 0) {
            node->piece_index = static_cast<int>(i);
            node->score = sc;
        }
    }
    unknown_penalty_ = (has_score ? min_score : -20.f) - 10.f;
}

UnigramTokenizer::~UnigramTokenizer() = default;

std::vector<std::string> UnigramTokenizer::encode_bpe(const std::string& prep, bool append_eos) const {
    std::vector<std::string> syms;
    size_t pos = 0;
    while (pos < prep.size()) {
        char32_t cp = next_utf8_cp(prep, pos);
        std::string s;
        append_utf8_cp(s, cp);
        syms.push_back(std::move(s));
    }
    if (syms.empty()) return {};

    // Standard SentencePiece BPE greedy highest-score merge loop
    while (syms.size() >= 2) {
        float best_score = -std::numeric_limits<float>::infinity();
        size_t best_idx = std::string::npos;
        std::string merged;
        for (size_t i = 0; i + 1 < syms.size(); ++i) {
            std::string cand = syms[i] + syms[i + 1];
            auto it = bpe_scores_.find(cand);
            if (it != bpe_scores_.end() && it->second > best_score) {
                best_score = it->second;
                best_idx = i;
                merged = std::move(cand);
            }
        }
        if (best_idx == std::string::npos) break;
        syms[best_idx] = std::move(merged);
        syms.erase(syms.begin() + static_cast<ptrdiff_t>(best_idx + 1));
    }

    for (auto& s : syms) {
        if (!bpe_scores_.count(s)) s = kUnk;
    }
    if (append_eos) syms.emplace_back(kEos);
    return syms;
}

std::vector<std::string> UnigramTokenizer::encode_pieces(const std::string& utf8, bool append_eos) const {
    std::string prep = normalise_for_spm(utf8);
    if (prep.empty()) return {};
    if (is_bpe_) return encode_bpe(prep, append_eos);

    std::vector<char32_t> cps;
    cps.reserve(prep.size());
    size_t pos = 0;
    while (pos < prep.size()) cps.push_back(next_utf8_cp(prep, pos));

    size_t n = cps.size();
    const float neg_inf = -std::numeric_limits<float>::infinity();
    std::vector<float> best(n + 1, neg_inf);
    std::vector<int> best_piece(n + 1, -2);
    std::vector<int> best_start(n + 1, -1);
    best[0] = 0.f;

    for (size_t start = 0; start < n; ++start) {
        if (best[start] == neg_inf) continue;
        bool taken = false;
        const TrieNode* node = root_.get();
        for (size_t end = start; end < n; ++end) {
            auto it = node->children.find(cps[end]);
            if (it == node->children.end()) break;
            node = it->second.get();
            if (node->piece_index >= 0) {
                float cand = best[start] + node->score;
                if (cand > best[end + 1]) {
                    best[end + 1] = cand;
                    best_piece[end + 1] = node->piece_index;
                    best_start[end + 1] = static_cast<int>(start);
                }
                taken = true;
            }
        }
        if (!taken && best[start + 1] == neg_inf) {
            best[start + 1] = best[start] + unknown_penalty_;
            best_piece[start + 1] = -1;
            best_start[start + 1] = static_cast<int>(start);
        }
    }

    if (best_piece[n] == -2) return {};

    std::vector<std::string> out;
    size_t cur = n;
    while (cur > 0) {
        int idx = best_piece[cur];
        out.push_back(idx >= 0 ? pieces_[static_cast<size_t>(idx)] : std::string(kUnk));
        cur = static_cast<size_t>(best_start[cur]);
    }
    std::reverse(out.begin(), out.end());
    if (append_eos) out.emplace_back(kEos);
    return out;
}

std::string UnigramTokenizer::decode_pieces(const std::vector<std::string>& pieces) const {
    std::string raw;
    for (const auto& p : pieces) {
        if (p.empty() || p == kUnk || p == kPad || p == kEos || p == kBos) continue;
        // Skip NLLB language tags if echoed
        if (p.size() == 8 && p[3] == '_') continue;
        raw += p;
    }
    std::string out;
    out.reserve(raw.size());
    size_t pos = 0;
    while (pos < raw.size()) {
        if (pos + 3 <= raw.size() && raw[pos] == kMetaspace[0] &&
            raw[pos + 1] == kMetaspace[1] && raw[pos + 2] == kMetaspace[2]) {
            out.push_back(' ');
            pos += 3;
        } else {
            out.push_back(raw[pos++]);
        }
    }
    return trim_utf8(out);
}

} // namespace sl
