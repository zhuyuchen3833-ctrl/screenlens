#include "ct2_engine.h"
#include "json_stream.h"
#include "language_router.h"
#include <cassert>
#include <chrono>
#include <cstdio>

int main() {
    using namespace sl;
    std::setvbuf(stdout, nullptr, _IONBF, 0);

    assert(needs_translation("Open Settings", "en", "zh") == true);
    assert(needs_translation("\xE6\x89\x93\xE5\xBC\x80\xE8\xAE\xBE\xE7\xBD\xAE", "en", "zh") == false);
    assert(needs_translation("12:30", "en", "zh") == false);
    assert(needs_translation("\xE8\xA8\xAD\xE5\xAE\x9A\xE3\x82\x92\xE9\x96\x8B\xE3\x81\x8F", "ja", "zh") == true);
    std::puts("[OK] LanguageRouter");

    std::vector<std::string> got;
    IncrementalJsonArrayParser p([&](int, const std::string& v) { got.push_back(v); });
    p.feed("[\"\\u6253\\u5f00");
    p.feed("\\u8bbe\\u7f6e\",\"Second\"]");
    assert(got.size() == 2 && got[1] == "Second");
    std::puts("[OK] IncrementalJsonArrayParser");

    Ct2EngineManager mgr;
    auto packs = mgr.scan_packs(L"C:\\Users\\zyc\\Desktop\\ScreenLens-Desktop\\packs");
    std::printf("Found %zu packs\n", packs.size());

    const InstalledPack* nllb = nullptr;
    const InstalledPack* ja = nullptr;
    for (const auto& pk : packs) {
        std::printf("  pack: %s (nllb=%d)\n", pk.id.c_str(), pk.is_nllb ? 1 : 0);
        if (pk.is_nllb) nllb = &pk;
        else if (pk.src == "ja") ja = &pk;
    }

    if (nllb) {
        const char* en_tests[] = {
            "Settings",
            "Sign in to continue",
            "Swipe left or right",
            "Tap for details",
            "Open Settings and check privacy options.",
            "Are you sure you want to delete this file?",
        };
        std::puts("=== NLLB-200 EN -> ZH ===");
        for (auto* t : en_tests) {
            auto t0 = std::chrono::steady_clock::now();
            std::string out, err;
            bool ok = mgr.translate_one(*nllb, "en", "zh", t, out, err);
            auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
            std::printf("  [%4lldms] ok=%d  %s  ==>  %s  %s\n", ms, ok ? 1 : 0, t, out.c_str(), err.c_str());
            assert(ok && !out.empty());
        }
    }
    if (ja) {
        const char* ja_tests[] = {
            "\xE8\xA8\xAD\xE5\xAE\x9A\xE3\x82\x92\xE9\x96\x8B\xE3\x81\x8F",
            "\xE6\xAC\xA1\xE3\x81\xB8",
            "\xE3\x81\x8A\xE3\x81\xAF\xE3\x82\x88\xE3\x81\x86\xE3\x81\x94\xE3\x81\x96\xE3\x81\x84\xE3\x81\xBE\xE3\x81\x99\xE3\x80\x82",
        };
        std::puts("=== JA -> ZH ===");
        for (auto* t : ja_tests) {
            auto t0 = std::chrono::steady_clock::now();
            std::string out, err;
            bool ok = mgr.translate_one(*ja, "ja", "zh", t, out, err);
            auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count();
            std::printf("  [%4lldms] ok=%d  %s  ==>  %s  %s\n", ms, ok ? 1 : 0, t, out.c_str(), err.c_str());
            assert(ok && !out.empty());
        }
    }
    mgr.clear();
    std::puts("[OK] ALL SELFTESTS PASSED");
    return 0;
}
