#include "json_stream.h"
#include "utf8.h"
#include <cstdio>

namespace sl {

std::string json_escape(std::string_view s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (unsigned char ch : s) {
        switch (ch) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (ch < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", ch);
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(ch));
                }
        }
    }
    return out;
}

static int hex_val(char ch) {
    if (ch >= '0' && ch <= '9') return ch - '0';
    if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
    if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
    return -1;
}

static bool parse_json_string_at(std::string_view s, size_t& pos, std::string& out) {
    if (pos >= s.size() || s[pos] != '"') return false;
    ++pos;
    out.clear();
    while (pos < s.size()) {
        char ch = s[pos++];
        if (ch == '"') return true;
        if (ch != '\\') {
            out.push_back(ch);
            continue;
        }
        if (pos >= s.size()) return false;
        char e = s[pos++];
        switch (e) {
            case '"': out.push_back('"'); break;
            case '\\': out.push_back('\\'); break;
            case '/': out.push_back('/'); break;
            case 'b': out.push_back('\b'); break;
            case 'f': out.push_back('\f'); break;
            case 'n': out.push_back('\n'); break;
            case 'r': out.push_back('\r'); break;
            case 't': out.push_back('\t'); break;
            case 'u': {
                if (pos + 4 > s.size()) return false;
                unsigned int code = 0;
                for (int i = 0; i < 4; ++i) {
                    int h = hex_val(s[pos + i]);
                    if (h < 0) return false;
                    code = (code << 4) | static_cast<unsigned int>(h);
                }
                pos += 4;
                // Handle UTF-16 surrogate pairs
                if (code >= 0xD800 && code <= 0xDBFF && pos + 6 <= s.size() && s[pos] == '\\' && s[pos + 1] == 'u') {
                    unsigned int low = 0;
                    bool ok = true;
                    for (int i = 0; i < 4; ++i) {
                        int h = hex_val(s[pos + 2 + i]);
                        if (h < 0) { ok = false; break; }
                        low = (low << 4) | static_cast<unsigned int>(h);
                    }
                    if (ok && low >= 0xDC00 && low <= 0xDFFF) {
                        pos += 6;
                        code = 0x10000 + (((code - 0xD800) << 10) | (low - 0xDC00));
                    }
                }
                append_utf8_cp(out, static_cast<char32_t>(code));
                break;
            }
            default: out.push_back(e); break;
        }
    }
    return false;
}

bool json_extract_string_field(std::string_view json, std::string_view field, std::string& out) {
    std::string needle = "\"";
    needle.append(field);
    needle.push_back('"');
    size_t pos = 0;
    while ((pos = json.find(needle, pos)) != std::string_view::npos) {
        size_t i = pos + needle.size();
        while (i < json.size() && (json[i] == ' ' || json[i] == '\t' || json[i] == '\r' || json[i] == '\n')) ++i;
        if (i < json.size() && json[i] == ':') {
            ++i;
            while (i < json.size() && (json[i] == ' ' || json[i] == '\t' || json[i] == '\r' || json[i] == '\n')) ++i;
            if (i < json.size() && json[i] == '"') {
                return parse_json_string_at(json, i, out);
            }
        }
        pos += needle.size();
    }
    return false;
}

bool extract_sse_content_delta(std::string_view sse_data, std::string& out) {
    size_t dpos = sse_data.find("\"delta\"");
    if (dpos == std::string_view::npos) return false;
    return json_extract_string_field(sse_data.substr(dpos), "content", out);
}

IncrementalJsonArrayParser::IncrementalJsonArrayParser(Callback cb) : cb_(std::move(cb)) {}

void IncrementalJsonArrayParser::flush_unicode() {
    append_utf8_cp(buf_, static_cast<char32_t>(unicode_val_));
    unicode_val_ = 0;
    unicode_left_ = 0;
}

void IncrementalJsonArrayParser::feed(std::string_view chunk) {
    if (finished_) return;
    for (char ch : chunk) {
        if (!started_) {
            if (ch == '[') started_ = true;
            continue;
        }
        if (!in_string_) {
            if (ch == '"') {
                in_string_ = true;
                escape_ = false;
                unicode_left_ = 0;
                buf_.clear();
            } else if (ch == ']') {
                finished_ = true;
                break;
            }
            continue;
        }
        if (unicode_left_ > 0) {
            int h = hex_val(ch);
            if (h >= 0) {
                unicode_val_ = (unicode_val_ << 4) | static_cast<unsigned int>(h);
                if (--unicode_left_ == 0) flush_unicode();
            } else {
                unicode_left_ = 0;
            }
            continue;
        }
        if (escape_) {
            escape_ = false;
            switch (ch) {
                case '"': buf_.push_back('"'); break;
                case '\\': buf_.push_back('\\'); break;
                case '/': buf_.push_back('/'); break;
                case 'b': buf_.push_back('\b'); break;
                case 'f': buf_.push_back('\f'); break;
                case 'n': buf_.push_back('\n'); break;
                case 'r': buf_.push_back('\r'); break;
                case 't': buf_.push_back('\t'); break;
                case 'u': unicode_left_ = 4; unicode_val_ = 0; break;
                default: buf_.push_back(ch); break;
            }
            continue;
        }
        if (ch == '\\') {
            escape_ = true;
        } else if (ch == '"') {
            in_string_ = false;
            if (cb_) cb_(next_index_, buf_);
            next_index_++;
        } else {
            buf_.push_back(ch);
        }
    }
}

bool parse_json_string_array(std::string_view text, size_t expected, std::vector<std::string>& out) {
    out.clear();
    size_t s = text.find('[');
    size_t e = text.rfind(']');
    if (s != std::string_view::npos && e != std::string_view::npos && e > s) {
        std::vector<std::string> items;
        IncrementalJsonArrayParser parser([&](int, const std::string& v) { items.push_back(trim_utf8(v)); });
        parser.feed(text.substr(s, e - s + 1));
        if (items.size() == expected) {
            out = std::move(items);
            return true;
        }
    }
    return false;
}

} // namespace sl
