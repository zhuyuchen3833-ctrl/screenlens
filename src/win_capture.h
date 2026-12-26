#pragma once
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <cstdint>
#include <vector>

namespace sl {

struct CapturedImage {
    int origin_x = 0; // screen coordinate left
    int origin_y = 0; // screen coordinate top
    int width = 0;
    int height = 0;
    std::vector<uint8_t> bgra; // top-down premultiplied BGRA (stride = width * 4)
};

// Captures the specified screen rectangle (e.g. active monitor or user-selected region).
bool capture_screen_rect(const RECT& rect, CapturedImage& out);

// Returns the monitor rectangle containing the current cursor position.
RECT active_monitor_rect();

// Samples the dominant edge background color (0x00RRGGBB) around a box inside CapturedImage.
uint32_t sample_patch_bg(const CapturedImage& img, int left, int top, int right, int bottom);

} // namespace sl
