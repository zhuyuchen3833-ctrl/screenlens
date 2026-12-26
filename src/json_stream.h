#pragma once
#include <functional>
#include <string>
#include <string_view>
#include <vector>

namespace sl {

std::string json_escape(std::string_view s);

// Extracts `"key":"value"` string field from a tiny JSON object (e.g. OpenAI SSE delta).
bool json_extract_string_field(std::string_view json, std::string_view field, std::string& out);

// Extracts the nested OpenAI SSE delta content: choices[0].delta.content
bool extract_sse_content_delta(std::string_view sse_data, std::string& out);

// Incrementally parses completed string elements inside a streamed JSON string array.
class IncrementalJsonArrayParser {
public:
    using Callback = std::function<void(int index, const std::string& value)>;
    explicit IncrementalJsonArrayParser(Callback cb);
    void feed(std::string_view chunk);
    int emitted_count() const { return next_index_; }

private:
    void flush_unicode();
    Callback cb_;
    bool started_ = false;
    bool finished_ = false;
    bool in_string_ = false;
    bool escape_ = false;
    int unicode_left_ = 0;
    unsigned int unicode_val_ = 0;
    std::string buf_;
    int next_index_ = 0;
};

// Parses a complete JSON array of strings (with markdown fence / fallback tolerance).
bool parse_json_string_array(std::string_view text, size_t expected, std::vector<std::string>& out);

} // namespace sl
