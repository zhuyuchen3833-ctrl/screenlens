#pragma once
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

namespace sl {

struct SentencePieceData {
    std::vector<std::string> pieces;
    std::vector<float> scores;
};

SentencePieceData parse_sentencepiece_model(const std::vector<unsigned char>& bytes);

class UnigramTokenizer {
public:
    explicit UnigramTokenizer(const SentencePieceData& model, bool is_bpe = false);
    ~UnigramTokenizer();

    std::vector<std::string> encode_pieces(const std::string& utf8, bool append_eos = true) const;
    std::string decode_pieces(const std::vector<std::string>& pieces) const;

private:
    std::vector<std::string> encode_bpe(const std::string& prep, bool append_eos) const;

    struct TrieNode {
        int piece_index = -1;
        float score = 0.f;
        std::unordered_map<char32_t, std::unique_ptr<TrieNode>> children;
    };
    std::unique_ptr<TrieNode> root_;
    const std::vector<std::string> pieces_;
    std::unordered_map<std::string, float> bpe_scores_;
    bool is_bpe_ = false;
    float unknown_penalty_ = -30.f;
};

} // namespace sl
