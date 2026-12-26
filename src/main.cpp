#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <dbghelp.h>
#include <winrt/base.h>
#include <cstdio>
#include "settings_window.h"

#pragma comment(lib, "dbghelp.lib")

static LONG WINAPI sl_crash_handler(EXCEPTION_POINTERS* ep) {
    wchar_t path[MAX_PATH]{};
    DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", path, MAX_PATH);
    std::wstring logp = (n > 0 ? std::wstring(path, n) : L".") + L"\\ScreenLens\\crash.log";
    FILE* f = nullptr;
    if (_wfopen_s(&f, logp.c_str(), L"w") == 0 && f) {
        auto* c = ep->ContextRecord;
        DWORD64 base = reinterpret_cast<DWORD64>(GetModuleHandleW(nullptr));
        std::fprintf(f, "EXCEPTION=0x%08lX addr=0x%p base=0x%llX offset=0x%llX tid=%lu\n",
                     ep->ExceptionRecord->ExceptionCode,
                     ep->ExceptionRecord->ExceptionAddress,
                     base,
                     reinterpret_cast<DWORD64>(ep->ExceptionRecord->ExceptionAddress) - base,
                     GetCurrentThreadId());
        if (ep->ExceptionRecord->NumberParameters >= 2) {
            std::fprintf(f, "INFO0=%llu INFO1=0x%llX\n",
                         static_cast<unsigned long long>(ep->ExceptionRecord->ExceptionInformation[0]),
                         static_cast<unsigned long long>(ep->ExceptionRecord->ExceptionInformation[1]));
        }
        std::fprintf(f, "RAX=0x%llX RBX=0x%llX RCX=0x%llX RDX=0x%llX RDI=0x%llX RSI=0x%llX\n",
                     c->Rax, c->Rbx, c->Rcx, c->Rdx, c->Rdi, c->Rsi);
        std::fflush(f);
        std::fclose(f);
    }
    return EXCEPTION_EXECUTE_HANDLER;
}

int WINAPI wWinMain(HINSTANCE hInst, HINSTANCE, PWSTR, int) {
    SetUnhandledExceptionFilter(sl_crash_handler);
    HANDLE mutex = CreateMutexW(nullptr, TRUE, L"Local\\ScreenLensV2DesktopSingleton");
    if (mutex && GetLastError() == ERROR_ALREADY_EXISTS) {
        HWND existing = FindWindowW(L"ScreenLensV2Settings", nullptr);
        if (existing) {
            ShowWindow(existing, SW_SHOW);
            SetForegroundWindow(existing);
        }
        CloseHandle(mutex);
        return 0;
    }

    winrt::init_apartment(winrt::apartment_type::single_threaded);

    sl::SettingsWindow app;
    if (!app.create(hInst)) {
        if (mutex) CloseHandle(mutex);
        return 1;
    }
    app.show(true);

    MSG msg{};
    while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
        if (!IsDialogMessageW(app.hwnd(), &msg)) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }

    if (mutex) CloseHandle(mutex);
    return static_cast<int>(msg.wParam);
}
