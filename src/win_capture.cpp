#include "win_capture.h"
#include <algorithm>
#include <vector>

namespace sl {

RECT active_monitor_rect() {
    POINT pt{};
    GetCursorPos(&pt);
    HMONITOR hmon = MonitorFromPoint(pt, MONITOR_DEFAULTTONEAREST);
    MONITORINFO mi{};
    mi.cbSize = sizeof(mi);
    if (GetMonitorInfoW(hmon, &mi)) {
        return mi.rcMonitor;
    }
    return {0, 0, GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN)};
}

bool capture_screen_rect(const RECT& rect, CapturedImage& out) {
    int w = rect.right - rect.left;
    int h = rect.bottom - rect.top;
    if (w <= 0 || h <= 0) return false;

    HDC hdcScreen = GetDC(nullptr);
    if (!hdcScreen) return false;
    HDC hdcMem = CreateCompatibleDC(hdcScreen);
    if (!hdcMem) {
        ReleaseDC(nullptr, hdcScreen);
        return false;
    }

    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = w;
    bmi.bmiHeader.biHeight = -h; // top-down
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;

    void* bits = nullptr;
    HBITMAP hbm = CreateDIBSection(hdcMem, &bmi, DIB_RGB_COLORS, &bits, nullptr, 0);
    if (!hbm || !bits) {
        if (hbm) DeleteObject(hbm);
        DeleteDC(hdcMem);
        ReleaseDC(nullptr, hdcScreen);
        return false;
    }

    HGDIOBJ old = SelectObject(hdcMem, hbm);
    BOOL ok = BitBlt(hdcMem, 0, 0, w, h, hdcScreen, rect.left, rect.top, SRCCOPY | CAPTUREBLT);
    SelectObject(hdcMem, old);

    if (ok) {
        out.origin_x = rect.left;
        out.origin_y = rect.top;
        out.width = w;
        out.height = h;
        size_t bytes = static_cast<size_t>(w) * static_cast<size_t>(h) * 4;
        out.bgra.resize(bytes);
        memcpy(out.bgra.data(), bits, bytes);
    }

    DeleteObject(hbm);
    DeleteDC(hdcMem);
    ReleaseDC(nullptr, hdcScreen);
    return ok == TRUE;
}

uint32_t sample_patch_bg(const CapturedImage& img, int left, int top, int right, int bottom) {
    if (img.width <= 0 || img.height <= 0 || img.bgra.empty()) return 0x131A26;
    auto px = [&](int x, int y, uint8_t& r, uint8_t& g, uint8_t& b) {
        x = std::clamp(x, 0, img.width - 1);
        y = std::clamp(y, 0, img.height - 1);
        size_t off = (static_cast<size_t>(y) * img.width + x) * 4;
        b = img.bgra[off + 0];
        g = img.bgra[off + 1];
        r = img.bgra[off + 2];
    };

    int pad = 4;
    int x0 = std::clamp(left - pad, 0, img.width - 1);
    int x1 = std::clamp(right + pad, 0, img.width - 1);
    int y0 = std::clamp(top - pad, 0, img.height - 1);
    int y1 = std::clamp(bottom + pad, 0, img.height - 1);

    std::vector<uint8_t> rs, gs, bs;
    rs.reserve(48);
    gs.reserve(48);
    bs.reserve(48);

    const int steps = 10;
    for (int i = 0; i <= steps; ++i) {
        int x = x0 + (x1 - x0) * i / steps;
        uint8_t r, g, b;
        px(x, y0, r, g, b); rs.push_back(r); gs.push_back(g); bs.push_back(b);
        px(x, y1, r, g, b); rs.push_back(r); gs.push_back(g); bs.push_back(b);
    }
    for (int i = 1; i < 4; ++i) {
        int y = y0 + (y1 - y0) * i / 4;
        uint8_t r, g, b;
        px(x0, y, r, g, b); rs.push_back(r); gs.push_back(g); bs.push_back(b);
        px(x1, y, r, g, b); rs.push_back(r); gs.push_back(g); bs.push_back(b);
    }

    auto med = [](std::vector<uint8_t>& v) -> uint32_t {
        size_t m = v.size() / 2;
        std::nth_element(v.begin(), v.begin() + m, v.end());
        return v[m];
    };
    return (med(rs) << 16) | (med(gs) << 8) | med(bs);
}

} // namespace sl
