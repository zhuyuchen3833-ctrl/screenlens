#include "online_client.h"
#include "json_stream.h"
#include "utf8.h"

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <winhttp.h>

#include <sstream>

namespace sl {

static std::string build_endpoint(std::string base_url) {
    base_url = trim_utf8(base_url);
    while (!base_url.empty() && base_url.back() == '/') base_url.pop_back();
    if (base_url.size() >= 17 && base_url.substr(base_url.size() - 17) == "/chat/completions") {
        return base_url;
    }
    return base_url + "/chat/completions";
}

static std::string strip_echoed_num(const std::string& line, int expected_num) {
    size_t i = 0;
    while (i < line.size() && line[i] == ' ') ++i;
    int val = 0;
    size_t dstart = i;
    while (i < line.size() && line[i] >= '0' && line[i] <= '9') {
        val = val * 10 + (line[i] - '0');
        ++i;
    }
    if (i > dstart && val == expected_num && i < line.size() && (line[i] == '.' || line[i] == ')')) {
        ++i;
        while (i < line.size() && line[i] == ' ') ++i;
        return trim_utf8(line.substr(i));
    }
    return trim_utf8(line);
}

bool translate_online_streaming(
    const AppConfig& cfg,
    const std::vector<std::string>& blocks,
    const std::string& source_lang,
    const std::string& target_lang,
    std::function<void(int index, const std::string& translated)> on_element,
    std::function<bool()> is_cancelled,
    std::vector<std::string>& out_results,
    std::string& out_error) {
    out_results.assign(blocks.size(), {});
    out_error.clear();

    if (blocks.empty()) return true;
    if (cfg.api_base_url.empty() || cfg.api_key.empty() || cfg.api_model.empty()) {
        out_error = "\xE5\x9C\xA8\xE7\xBA\xBF API \xE6\x9C\xAA\xE9\x85\x8D\xE7\xBD\xAE\xEF\xBC\x88\xE8\xAF\xB7\xE5\x85\x88\xE5\xA1\xAB\xE5\x86\x99\xE5\xAF\x86\xE9\x92\xA5\xEF\xBC\x89";
        return false;
    }

    std::string endpoint = build_endpoint(cfg.api_base_url);
    std::wstring wurl = utf8_to_wide(endpoint);

    URL_COMPONENTS uc{};
    uc.dwStructSize = sizeof(uc);
    wchar_t host[256]{};
    wchar_t path[1024]{};
    uc.lpszHostName = host;
    uc.dwHostNameLength = 255;
    uc.lpszUrlPath = path;
    uc.dwUrlPathLength = 1023;
    if (!WinHttpCrackUrl(wurl.c_str(), static_cast<DWORD>(wurl.size()), 0, &uc)) {
        out_error = "Invalid API Base URL";
        return false;
    }

    std::ostringstream numbered;
    for (size_t i = 0; i < blocks.size(); ++i) {
        std::string flat = blocks[i];
        for (char& ch : flat) if (ch == '\n' || ch == '\r') ch = ' ';
        numbered << (i + 1) << ". " << flat;
        if (i + 1 < blocks.size()) numbered << "\n";
    }

    std::string dir_clause = (source_lang == "auto")
        ? ("into " + target_lang + " (auto-detect source language)")
        : ("from " + source_lang + " into " + target_lang);
    std::string sys_prompt =
        "Translate each numbered line " + dir_clause + ". "
        "Reply ONLY with a JSON array of " + std::to_string(blocks.size()) +
        " strings in the exact same order. No notes, no markdown fences.";

    std::string body = std::string("{\"model\":\"") + json_escape(cfg.api_model) +
        "\",\"stream\":true,\"temperature\":0.1,\"messages\":["
        "{\"role\":\"system\",\"content\":\"" + json_escape(sys_prompt) + "\"},"
        "{\"role\":\"user\",\"content\":\"" + json_escape(numbered.str()) + "\"}]}";

    HINTERNET hSession = WinHttpOpen(L"ScreenLensDesktop/2.0", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
                                     WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
    if (!hSession) { out_error = "WinHttpOpen failed"; return false; }
    WinHttpSetTimeouts(hSession, 8000, 8000, 15000, 30000);

    HINTERNET hConnect = WinHttpConnect(hSession, host, uc.nPort, 0);
    if (!hConnect) {
        WinHttpCloseHandle(hSession);
        out_error = "WinHttpConnect failed";
        return false;
    }

    DWORD flags = (uc.nScheme == INTERNET_SCHEME_HTTPS) ? WINHTTP_FLAG_SECURE : 0;
    HINTERNET hReq = WinHttpOpenRequest(hConnect, L"POST", path, nullptr,
                                        WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES, flags);
    if (!hReq) {
        WinHttpCloseHandle(hConnect);
        WinHttpCloseHandle(hSession);
        out_error = "WinHttpOpenRequest failed";
        return false;
    }

    std::wstring headers = L"Content-Type: application/json\r\nAccept: text/event-stream\r\nAuthorization: Bearer " +
                           utf8_to_wide(cfg.api_key) + L"\r\n";
    BOOL sent = WinHttpSendRequest(hReq, headers.c_str(), static_cast<DWORD>(headers.size()),
                                   body.data(), static_cast<DWORD>(body.size()),
                                   static_cast<DWORD>(body.size()), 0);
    if (!sent || !WinHttpReceiveResponse(hReq, nullptr)) {
        DWORD err = GetLastError();
        WinHttpCloseHandle(hReq);
        WinHttpCloseHandle(hConnect);
        WinHttpCloseHandle(hSession);
        out_error = "HTTP request failed (err " + std::to_string(err) + ")";
        return false;
    }

    DWORD status = 0, status_sz = sizeof(status);
    WinHttpQueryHeaders(hReq, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                        WINHTTP_HEADER_NAME_BY_INDEX, &status, &status_sz, WINHTTP_NO_HEADER_INDEX);

    std::string full_content;
    std::string line_buf;
    std::string err_body;
    IncrementalJsonArrayParser arr_parser([&](int idx, const std::string& val) {
        if (idx >= 0 && static_cast<size_t>(idx) < blocks.size()) {
            std::string cleaned = strip_echoed_num(val, idx + 1);
            if (!cleaned.empty()) {
                out_results[static_cast<size_t>(idx)] = cleaned;
                if (on_element && (!is_cancelled || !is_cancelled())) {
                    on_element(idx, cleaned);
                }
            }
        }
    });

    DWORD avail = 0;
    bool ok = true;
    while (WinHttpQueryDataAvailable(hReq, &avail) && avail > 0) {
        if (is_cancelled && is_cancelled()) { ok = false; break; }
        std::string chunk(avail, '\0');
        DWORD read = 0;
        if (!WinHttpReadData(hReq, chunk.data(), avail, &read) || read == 0) break;
        chunk.resize(read);

        if (status >= 400) {
            if (err_body.size() < 512) err_body += chunk;
            continue;
        }

        line_buf += chunk;
        size_t nl;
        while ((nl = line_buf.find('\n')) != std::string::npos) {
            std::string line = line_buf.substr(0, nl);
            line_buf.erase(0, nl + 1);
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (line.rfind("data:", 0) != 0) continue;
            std::string data = trim_utf8(line.substr(5));
            if (data == "[DONE]") break;
            std::string delta;
            if (extract_sse_content_delta(data, delta) && !delta.empty()) {
                full_content += delta;
                arr_parser.feed(delta);
            }
        }
    }

    WinHttpCloseHandle(hReq);
    WinHttpCloseHandle(hConnect);
    WinHttpCloseHandle(hSession);

    if (is_cancelled && is_cancelled()) return false;
    if (status >= 400) {
        out_error = "HTTP " + std::to_string(status) + (err_body.empty() ? "" : (": " + err_body.substr(0, 140)));
        return false;
    }
    if (!ok) return false;

    std::vector<std::string> parsed;
    if (parse_json_string_array(full_content, blocks.size(), parsed)) {
        for (size_t i = 0; i < blocks.size(); ++i) {
            out_results[i] = strip_echoed_num(parsed[i], static_cast<int>(i) + 1);
        }
        return true;
    }
    if (arr_parser.emitted_count() > 0) return true;
    out_error = "API \xE8\xBF\x94\xE5\x9B\x9E\xE6\xA0\xBC\xE5\xBC\x8F\xE4\xB8\x8D\xE5\x8C\xB9\xE9\x85\x8D";
    return false;
}

} // namespace sl
