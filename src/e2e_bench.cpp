#include "ct2_engine.h"
#include "language_router.h"
#include "overlay_window.h"
#include "utf8.h"
#include "win_capture.h"
#include "win_ocr.h"

#include <d2d1.h>
#include <dwrite.h>
#include <wincodec.h>
#include <winrt/base.h>
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <vector>

#pragma comment(lib, "d2d1.lib")
#pragma comment(lib, "dwrite.lib")
#pragma comment(lib, "windowscodecs.lib")

using namespace sl;

static bool save_bgra_png(const wchar_t* path, int w, int h, const std::vector<uint8_t>& bgra) {
    IWICImagingFactory* fac = nullptr;
    if (FAILED(CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&fac)))) return false;
    IWICStream* stream = nullptr;
    IWICBitmapEncoder* enc = nullptr;
    IWICBitmapFrameEncode* frame = nullptr;
    bool ok = false;
    if (SUCCEEDED(fac->CreateStream(&stream)) &&
        SUCCEEDED(stream->InitializeFromFilename(path, GENERIC_WRITE)) &&
        SUCCEEDED(fac->CreateEncoder(GUID_ContainerFormatPng, nullptr, &enc)) &&
        SUCCEEDED(enc->Initialize(stream, WICBitmapEncoderNoCache)) &&
        SUCCEEDED(enc->CreateNewFrame(&frame, nullptr)) &&
        SUCCEEDED(frame->Initialize(nullptr)) &&
        SUCCEEDED(frame->SetSize(w, h))) {
        WICPixelFormatGUID pf = GUID_WICPixelFormat32bppBGRA;
        frame->SetPixelFormat(&pf);
        if (SUCCEEDED(frame->WritePixels(h, w * 4, static_cast<UINT>(bgra.size()), const_cast<BYTE*>(bgra.data()))) &&
            SUCCEEDED(frame->Commit()) &&
            SUCCEEDED(enc->Commit())) {
            ok = true;
        }
    }
    if (frame) frame->Release();
    if (enc) enc->Release();
    if (stream) stream->Release();
    fac->Release();
    return ok;
}

static CapturedImage make_paper_image(ID2D1Factory* d2d, IDWriteFactory* dw) {
    const int W = 1280, H = 820;
    HDC hdcScreen = GetDC(nullptr);
    HDC hdcMem = CreateCompatibleDC(hdcScreen);
    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = W;
    bmi.bmiHeader.biHeight = -H;
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;
    void* bits = nullptr;
    HBITMAP hbm = CreateDIBSection(hdcMem, &bmi, DIB_RGB_COLORS, &bits, nullptr, 0);
    HGDIOBJ old = SelectObject(hdcMem, hbm);

    D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
        D2D1_RENDER_TARGET_TYPE_DEFAULT,
        D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED), 96.f, 96.f);
    ID2D1DCRenderTarget* rt = nullptr;
    d2d->CreateDCRenderTarget(&props, &rt);
    RECT rc{0, 0, W, H};
    rt->BindDC(hdcMem, &rc);
    ID2D1SolidColorBrush* br = nullptr;
    rt->CreateSolidColorBrush(D2D1::ColorF(0, 0, 0), &br);

    auto txt = [&](const wchar_t* s, float x, float y, float w, float h, float sz, DWRITE_FONT_WEIGHT wt, uint32_t rgb) {
        IDWriteTextFormat* f = nullptr;
        dw->CreateTextFormat(L"Segoe UI", nullptr, wt, DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, sz, L"en-us", &f);
        f->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
        br->SetColor(D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f, ((rgb >> 8) & 0xFF) / 255.f, (rgb & 0xFF) / 255.f));
        rt->DrawTextW(s, static_cast<UINT32>(wcslen(s)), f, D2D1::RectF(x, y, x + w, y + h), br);
        f->Release();
    };

    rt->BeginDraw();
    rt->Clear(D2D1::ColorF(0.98f, 0.98f, 0.99f));
    txt(L"Efficient On-Device Neural Machine Translation via Quantized Transformers", 80, 50, 1120, 70, 26, DWRITE_FONT_WEIGHT_BOLD, 0x111827);
    txt(L"Abstract", 80, 130, 300, 32, 18, DWRITE_FONT_WEIGHT_BOLD, 0x1F2937);
    txt(L"Deploying neural machine translation models on consumer laptops and mobile devices requires careful trade-offs between translation accuracy, inference latency, and memory footprint. In this paper, we evaluate post-training 8-bit integer quantization on encoder-decoder Transformer architectures using diverse benchmarks covering news articles, technical documentation, and short user interface strings. Our experiments demonstrate that selective quantization preserves over 98% of full-precision BLEU scores while reducing model storage by nearly 70% and accelerating CPU decoding throughput by more than 2.4x without specialized hardware accelerators.", 80, 170, 1100, 210, 17, DWRITE_FONT_WEIGHT_NORMAL, 0x1F2937);
    txt(L"1. Introduction", 80, 395, 300, 32, 18, DWRITE_FONT_WEIGHT_BOLD, 0x1F2937);
    txt(L"Recent advances in large language models have substantially improved translation fluency, yet cloud-based APIs introduce network latency, recurring usage costs, and privacy concerns when processing sensitive documents. Consequently, lightweight local translation engines remain essential for real-time screen reading workflows. However, conventional compact models often suffer from repetition loops on short fragments and poor handling of domain-specific terminology, motivating a rigorous evaluation of both long-form academic prose and fragmented webpage layouts.", 80, 435, 1100, 210, 17, DWRITE_FONT_WEIGHT_NORMAL, 0x1F2937);
    txt(L"Figure 1: Latency comparison across batch sizes (2026). All values measured in milliseconds.", 80, 680, 1100, 40, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x4B5563);
    rt->EndDraw();

    CapturedImage img{0, 0, W, H, std::vector<uint8_t>(static_cast<size_t>(W) * H * 4)};
    memcpy(img.bgra.data(), bits, img.bgra.size());
    br->Release(); rt->Release();
    SelectObject(hdcMem, old); DeleteObject(hbm); DeleteDC(hdcMem); ReleaseDC(nullptr, hdcScreen);
    return img;
}

static CapturedImage make_web_image(ID2D1Factory* d2d, IDWriteFactory* dw) {
    const int W = 1280, H = 760;
    HDC hdcScreen = GetDC(nullptr);
    HDC hdcMem = CreateCompatibleDC(hdcScreen);
    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = W;
    bmi.bmiHeader.biHeight = -H;
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;
    void* bits = nullptr;
    HBITMAP hbm = CreateDIBSection(hdcMem, &bmi, DIB_RGB_COLORS, &bits, nullptr, 0);
    HGDIOBJ old = SelectObject(hdcMem, hbm);

    D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
        D2D1_RENDER_TARGET_TYPE_DEFAULT,
        D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED), 96.f, 96.f);
    ID2D1DCRenderTarget* rt = nullptr;
    d2d->CreateDCRenderTarget(&props, &rt);
    RECT rc{0, 0, W, H};
    rt->BindDC(hdcMem, &rc);
    ID2D1SolidColorBrush* br = nullptr;
    rt->CreateSolidColorBrush(D2D1::ColorF(0, 0, 0), &br);

    auto fill = [&](float x, float y, float w, float h, uint32_t rgb, float r = 0.f) {
        br->SetColor(D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f, ((rgb >> 8) & 0xFF) / 255.f, (rgb & 0xFF) / 255.f));
        if (r > 0.f) rt->FillRoundedRectangle(D2D1::RoundedRect(D2D1::RectF(x, y, x + w, y + h), r, r), br);
        else rt->FillRectangle(D2D1::RectF(x, y, x + w, y + h), br);
    };
    auto txt = [&](const wchar_t* s, float x, float y, float w, float h, float sz, DWRITE_FONT_WEIGHT wt, uint32_t rgb) {
        IDWriteTextFormat* f = nullptr;
        dw->CreateTextFormat(L"Segoe UI", nullptr, wt, DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, sz, L"en-us", &f);
        f->SetWordWrapping(DWRITE_WORD_WRAPPING_WRAP);
        br->SetColor(D2D1::ColorF(((rgb >> 16) & 0xFF) / 255.f, ((rgb >> 8) & 0xFF) / 255.f, (rgb & 0xFF) / 255.f));
        rt->DrawTextW(s, static_cast<UINT32>(wcslen(s)), f, D2D1::RectF(x, y, x + w, y + h), br);
        f->Release();
    };

    rt->BeginDraw();
    rt->Clear(D2D1::ColorF(0.06f, 0.08f, 0.12f));
    // Top navbar
    fill(0, 0, W, 62, 0x111827);
    txt(L"Features", 220, 19, 100, 30, 15, DWRITE_FONT_WEIGHT_MEDIUM, 0xE5E7EB);
    txt(L"Pricing", 350, 19, 90, 30, 15, DWRITE_FONT_WEIGHT_MEDIUM, 0xE5E7EB);
    txt(L"Documentation", 470, 19, 140, 30, 15, DWRITE_FONT_WEIGHT_MEDIUM, 0xE5E7EB);
    txt(L"Blog", 640, 19, 70, 30, 15, DWRITE_FONT_WEIGHT_MEDIUM, 0xE5E7EB);
    txt(L"Sign in", 980, 19, 80, 30, 15, DWRITE_FONT_WEIGHT_MEDIUM, 0xE5E7EB);
    fill(1070, 13, 150, 36, 0x2563EB, 8.f);
    txt(L"Get Started", 1098, 20, 120, 26, 15, DWRITE_FONT_WEIGHT_SEMI_BOLD, 0xFFFFFF);

    // Sidebar
    fill(24, 90, 220, 620, 0x111827, 12.f);
    const wchar_t* side[] = {L"Dashboard", L"Projects", L"Team Members", L"Billing", L"Notifications", L"Security", L"API Keys", L"Settings"};
    for (int i = 0; i < 8; ++i) {
        txt(side[i], 48, 120.f + i * 52.f, 170, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, i == 0 ? 0x38BDF8 : 0xCBD5E1);
    }

    // Main hero & cards
    txt(L"Welcome back, Alex", 280, 96, 400, 42, 26, DWRITE_FONT_WEIGHT_BOLD, 0xF9FAFB);
    txt(L"2h ago", 1130, 108, 90, 26, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);

    // 3 small metric cards
    fill(280, 165, 290, 125, 0x1F2937, 12.f);
    txt(L"Active Users", 304, 185, 220, 26, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);
    txt(L"12,480", 304, 218, 220, 40, 28, DWRITE_FONT_WEIGHT_BOLD, 0xFFFFFF);

    fill(600, 165, 290, 125, 0x1F2937, 12.f);
    txt(L"Monthly Revenue", 624, 185, 220, 26, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);
    txt(L"$19/mo", 624, 218, 220, 40, 28, DWRITE_FONT_WEIGHT_BOLD, 0x34D399);

    fill(920, 165, 310, 125, 0x1F2937, 12.f);
    txt(L"Download complete", 944, 185, 250, 26, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);
    txt(L"View Details", 944, 226, 180, 32, 16, DWRITE_FONT_WEIGHT_SEMI_BOLD, 0x38BDF8);

    // Feed items with mixed English + Chinese
    fill(280, 320, 950, 390, 0x111827, 12.f);
    txt(L"Recent Activity", 310, 344, 260, 30, 18, DWRITE_FONT_WEIGHT_BOLD, 0xF3F4F6);
    txt(L"Search the web", 1040, 346, 160, 26, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x60A5FA);

    txt(L"Upload successful", 310, 402, 300, 28, 15, DWRITE_FONT_WEIGHT_SEMI_BOLD, 0xE5E7EB);
    txt(L"Cancel", 1000, 402, 80, 28, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);
    txt(L"Retry", 1120, 402, 80, 28, 14, DWRITE_FONT_WEIGHT_NORMAL, 0x38BDF8);

    txt(L"Swipe left or right to switch tabs", 310, 462, 520, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0xD1D5DB);
    txt(L"Save changes", 1050, 462, 140, 28, 14, DWRITE_FONT_WEIGHT_SEMI_BOLD, 0x34D399);

    txt(L"Privacy Policy", 310, 522, 220, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0x93C5FD);
    txt(L"Terms of Service", 580, 522, 220, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0x93C5FD);
    txt(L"Help Center", 860, 522, 180, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0x93C5FD);

    txt(L"Delete Account", 310, 586, 220, 28, 15, DWRITE_FONT_WEIGHT_SEMI_BOLD, 0xF87171);
    txt(L"Sign out", 1080, 586, 110, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0xCBD5E1);
    txt(L"\x6253\x5F00\x8BBE\x7F6E", 310, 646, 200, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0xA7F3D0);
    txt(L"12:30", 1120, 646, 80, 28, 15, DWRITE_FONT_WEIGHT_NORMAL, 0x9CA3AF);

    rt->EndDraw();

    CapturedImage img{0, 0, W, H, std::vector<uint8_t>(static_cast<size_t>(W) * H * 4)};
    memcpy(img.bgra.data(), bits, img.bgra.size());
    br->Release(); rt->Release();
    SelectObject(hdcMem, old); DeleteObject(hbm); DeleteDC(hdcMem); ReleaseDC(nullptr, hdcScreen);
    return img;
}

static void paint_overlay_into_png(ID2D1Factory* d2d, IDWriteFactory* dw,
                                   const CapturedImage& base,
                                   const std::vector<OcrBlock>& blocks,
                                   const std::vector<std::string>& trans,
                                   const wchar_t* out_png) {
    int W = base.width, H = base.height;
    HDC hdcScreen = GetDC(nullptr);
    HDC hdcMem = CreateCompatibleDC(hdcScreen);
    BITMAPINFO bmi{};
    bmi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth = W;
    bmi.bmiHeader.biHeight = -H;
    bmi.bmiHeader.biPlanes = 1;
    bmi.bmiHeader.biBitCount = 32;
    bmi.bmiHeader.biCompression = BI_RGB;
    void* bits = nullptr;
    HBITMAP hbm = CreateDIBSection(hdcMem, &bmi, DIB_RGB_COLORS, &bits, nullptr, 0);
    HGDIOBJ old = SelectObject(hdcMem, hbm);
    memcpy(bits, base.bgra.data(), base.bgra.size());

    D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(
        D2D1_RENDER_TARGET_TYPE_DEFAULT,
        D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_PREMULTIPLIED), 96.f, 96.f);
    ID2D1DCRenderTarget* rt = nullptr;
    d2d->CreateDCRenderTarget(&props, &rt);
    RECT rc{0, 0, W, H};
    rt->BindDC(hdcMem, &rc);
    ID2D1SolidColorBrush* br = nullptr;
    rt->CreateSolidColorBrush(D2D1::ColorF(1, 1, 1), &br);

    rt->BeginDraw();
    for (size_t i = 0; i < blocks.size(); ++i) {
        if (trans[i].empty()) continue;
        const auto& b = blocks[i];
        uint32_t bg = sample_patch_bg(base, b.left, b.top, b.right, b.bottom);
        int rr = (bg >> 16) & 0xFF, gg = (bg >> 8) & 0xFF, bb = bg & 0xFF;
        bool dark = (rr * 299 + gg * 587 + bb * 114) / 1000 < 140;
        float w = static_cast<float>(b.right - b.left);
        float h = static_cast<float>(b.bottom - b.top);
        bool single = (b.line_count <= 1);
        float px = (std::max)(8.f, single ? h * 0.45f : w * 0.04f);
        float py = (std::max)(5.f, h * (single ? 0.28f : 0.10f));
        float x0 = (std::max)(0.f, b.left - px), y0 = (std::max)(0.f, b.top - py);
        float x1 = (std::min)(static_cast<float>(W), b.right + px), y1 = (std::min)(static_cast<float>(H), b.bottom + py);

        // Frosted high-opacity patch (94%) prevents crisp English text ghosting through Chinese
        D2D1_ROUNDED_RECT rrect = D2D1::RoundedRect(D2D1::RectF(x0, y0, x1, y1), 6.f, 6.f);
        br->SetColor(D2D1::ColorF(rr / 255.f, gg / 255.f, bb / 255.f, 0.94f));
        rt->FillRoundedRectangle(rrect, br);
        br->SetColor(dark ? D2D1::ColorF(1, 1, 1, 0.24f) : D2D1::ColorF(0, 0, 0, 0.14f));
        rt->DrawRoundedRectangle(rrect, br, 1.f);

        float max_sz = (h / (std::max)(1, b.line_count)) * (b.line_count >= 3 ? 0.95f : 0.92f);
        float lo = 10.f, hi = std::clamp(max_sz, lo, 36.f);
        std::wstring ws = utf8_to_wide(trans[i]);
        IDWriteTextLayout* best = nullptr;
        while (hi - lo > 0.75f) {
            float mid = (lo + hi) * 0.5f;
            IDWriteTextFormat* f = nullptr;
            dw->CreateTextFormat(L"Microsoft YaHei UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_NORMAL,
                                 DWRITE_FONT_STRETCH_NORMAL, mid, L"zh-cn", &f);
            f->SetWordWrapping(single ? DWRITE_WORD_WRAPPING_NO_WRAP : DWRITE_WORD_WRAPPING_WRAP);
            f->SetParagraphAlignment(b.line_count >= 3 ? DWRITE_PARAGRAPH_ALIGNMENT_NEAR : DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            IDWriteTextLayout* lay = nullptr;
            dw->CreateTextLayout(ws.c_str(), static_cast<UINT32>(ws.size()), f, (std::max)(12.f, x1 - x0 - 12.f), (std::max)(10.f, y1 - y0 - 4.f), &lay);
            f->Release();
            DWRITE_TEXT_METRICS m{};
            lay->GetMetrics(&m);
            if (m.height <= y1 - y0 && m.widthIncludingTrailingWhitespace <= x1 - x0 - 10.f) {
                if (best) best->Release();
                best = lay;
                lo = mid;
            } else {
                lay->Release();
                hi = mid;
            }
        }
        if (!best) {
            IDWriteTextFormat* f = nullptr;
            dw->CreateTextFormat(L"Microsoft YaHei UI", nullptr, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_FONT_STYLE_NORMAL,
                                 DWRITE_FONT_STRETCH_NORMAL, 10.f, L"zh-cn", &f);
            f->SetWordWrapping(single ? DWRITE_WORD_WRAPPING_NO_WRAP : DWRITE_WORD_WRAPPING_WRAP);
            f->SetParagraphAlignment(b.line_count >= 3 ? DWRITE_PARAGRAPH_ALIGNMENT_NEAR : DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
            dw->CreateTextLayout(ws.c_str(), static_cast<UINT32>(ws.size()), f, (std::max)(12.f, x1 - x0 - 12.f), (std::max)(10.f, y1 - y0 - 4.f), &best);
            f->Release();
        }
        br->SetColor(dark ? D2D1::ColorF(1, 1, 1, 0.99f) : D2D1::ColorF(0.06f, 0.09f, 0.16f, 0.99f));
        rt->DrawTextLayout(D2D1::Point2F(x0 + 6.f, y0 + 2.f), best, br, D2D1_DRAW_TEXT_OPTIONS_CLIP);
        best->Release();
    }
    rt->EndDraw();

    CapturedImage out{0, 0, W, H, std::vector<uint8_t>(static_cast<size_t>(W) * H * 4)};
    memcpy(out.bgra.data(), bits, out.bgra.size());
    save_bgra_png(out_png, W, H, out.bgra);
    br->Release(); rt->Release();
    SelectObject(hdcMem, old); DeleteObject(hbm); DeleteDC(hdcMem); ReleaseDC(nullptr, hdcScreen);
}

static void run_scenario(const char* name, const CapturedImage& img,
                         Ct2EngineManager& mgr, const InstalledPack& pack,
                         ID2D1Factory* d2d, IDWriteFactory* dw,
                         const wchar_t* src_png, const wchar_t* out_png) {
    using clk = std::chrono::steady_clock;
    save_bgra_png(src_png, img.width, img.height, img.bgra);
    std::printf("\n==================== %s ====================\n", name);

    auto t0 = clk::now();
    std::vector<OcrBlock> blocks;
    std::string used_lang, err;
    bool ocr_ok = run_windows_ocr(img, "en", blocks, used_lang, err);
    auto ocr_ms = std::chrono::duration_cast<std::chrono::milliseconds>(clk::now() - t0).count();
    std::printf("OCR(%s) ok=%d blocks=%zu time=%lldms err=%s\n", used_lang.c_str(), ocr_ok ? 1 : 0, blocks.size(), ocr_ms, err.c_str());

    std::vector<std::string> trans(blocks.size());
    int skipped = 0, translated_cnt = 0;
    long long total_tr_ms = 0, first_tr_ms = -1;
    auto tr_start = clk::now();
    for (size_t i = 0; i < blocks.size(); ++i) {
        bool need = needs_translation(blocks[i].text, "en", "zh");
        if (!need) {
            skipped++;
            std::printf("  [%2zu] SKIP  (%4d,%4d)-(%4d,%4d) L=%d | %s\n",
                        i, blocks[i].left, blocks[i].top, blocks[i].right, blocks[i].bottom,
                        blocks[i].line_count, blocks[i].text.c_str());
            continue;
        }
        auto bt0 = clk::now();
        std::string out, terr;
        mgr.translate_one(pack, "en", "zh", blocks[i].text, out, terr);
        auto bms = std::chrono::duration_cast<std::chrono::milliseconds>(clk::now() - bt0).count();
        if (first_tr_ms < 0) first_tr_ms = std::chrono::duration_cast<std::chrono::milliseconds>(clk::now() - tr_start).count();
        total_tr_ms += bms;
        trans[i] = out;
        translated_cnt++;
        std::printf("  [%2zu] %4lldms (%4d,%4d)-(%4d,%4d) L=%d\n       EN: %s\n       ZH: %s\n",
                    i, bms, blocks[i].left, blocks[i].top, blocks[i].right, blocks[i].bottom,
                    blocks[i].line_count, blocks[i].text.c_str(), out.c_str());
    }
    std::printf("SUMMARY: blocks=%zu translated=%d skipped=%d ocr=%lldms first_block=%lldms total_tr=%lldms total=%lldms\n",
                blocks.size(), translated_cnt, skipped, ocr_ms, first_tr_ms, total_tr_ms, ocr_ms + total_tr_ms);
    paint_overlay_into_png(d2d, dw, img, blocks, trans, out_png);
}

int main() {
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    winrt::init_apartment(winrt::apartment_type::single_threaded);

    ID2D1Factory* d2d = nullptr;
    IDWriteFactory* dw = nullptr;
    D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &d2d);
    DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), reinterpret_cast<IUnknown**>(&dw));

    Ct2EngineManager mgr;
    auto packs = mgr.scan_packs(L"C:\\Users\\zyc\\Desktop\\ScreenLens-Desktop\\packs");
    const InstalledPack* nllb = nullptr;
    for (const auto& pk : packs) if (pk.is_nllb) nllb = &pk;
    if (!nllb) { std::puts("ERROR: nllb-200 pack not found!"); return 1; }

    auto paper = make_paper_image(d2d, dw);
    auto web = make_web_image(d2d, dw);

    run_scenario("SCENARIO A: ACADEMIC PAPER (LONG TEXT)", paper, mgr, *nllb, d2d, dw,
                 L"C:\\Users\\zyc\\.gemini\\antigravity\\brain\\77975ab2-50f3-4ed7-b490-3dbfbf34b034\\scratch\\e2e_paper_src.png",
                 L"C:\\Users\\zyc\\.gemini\\antigravity\\brain\\77975ab2-50f3-4ed7-b490-3dbfbf34b034\\scratch\\e2e_paper_out.png");
    run_scenario("SCENARIO B: WEBSITE (MANY SMALL BLOCKS)", web, mgr, *nllb, d2d, dw,
                 L"C:\\Users\\zyc\\.gemini\\antigravity\\brain\\77975ab2-50f3-4ed7-b490-3dbfbf34b034\\scratch\\e2e_web_src.png",
                 L"C:\\Users\\zyc\\.gemini\\antigravity\\brain\\77975ab2-50f3-4ed7-b490-3dbfbf34b034\\scratch\\e2e_web_out.png");

    dw->Release();
    d2d->Release();
    return 0;
}
