# ScreenLens Desktop v0.2.1 (Windows C++20)

ScreenLens 的 Windows 原生桌面版：屏幕原位半透明磨砂玻璃翻译器，支持**单击开关悬浮球**、**三套精工材质皮肤（雾银磨砂 / 黑曜精工 / 亚麻纸感）**、**双轨离线 OCR（内置 PP-OCRv4 + Windows OCR 回退）**、**本地 CTranslate2 int8 离线翻译**与**流式在线 AI 翻译**。

> Android 源码与 APK 发布见仓库 `v2` 分支与 `v0.2.1` Release；早期 Android v1 保留在 `main` 分支。

## 核心特性

- **原位磨砂玻璃渲染**：Win32 + Direct2D + DirectWrite + `PerMonitorV2` 高 DPI 清晰渲染。
- **可拖动置顶悬浮球**：单击开始翻译，再次单击立即取消/清除（待机青色 `#3BE0CE` / 翻译中紫色 `#8B7CFF`），跨屏拖动自动记忆位置，右键快捷菜单，设置面板独立开关显隐。
- **瞬时隐藏交互**：支持 `Esc` / 滚轮 / 鼠标点击 / 切换窗口秒隐（前三项均可在设置面板独立开关）。
- **双轨 OCR（免装系统语言包）**：
  - 优先使用内置 **ONNX Runtime CPU + PP-OCRv4**（动态加载 `onnxruntime.dll`，零链接膨胀）。
  - 缺失内置模型时回退系统 `Windows.Media.Ocr`；若系统也缺少 `ja`/`ko` OCR 包，明确报错提示，不再静默回退到中文 OCR。
- **离线翻译（CTranslate2 int8）**：
  - 英 → 中：`nllb-200`（`NLLB-200-distilled-600M-ct2-int8`，约 601 MB）
  - 日 → 中：`ja-zh`（`opus-mt-ja-zh` + 内置 `japan_PP-OCRv4_rec_mobile.onnx` + `japan_dict.txt`，约 89 MB）
- **在线 AI 流式翻译（WinHTTP SSE）**：
  - 自由选择源语言 / 目标语言（支持一键互换 `⇄`）。
  - 内置 5 大厂商预设：`DeepSeek` / `硅基流动` / `通义千问` / `Kimi` / `智谱 GLM`，点选自动填入 Base URL 与模型名。

## 快捷键

| 操作 | 功能 |
| --- | --- |
| 单击悬浮球 | 开始全屏翻译 / 再次单击立即取消或清除 |
| `Alt + Q` | 翻译当前鼠标所在屏幕 |
| `Alt + W` | 拖动框选区域翻译（文献阅读推荐） |
| `Esc` / 滚轮 / 点击 / 切窗 | 清除屏幕译文 |

## Release 下载与目录结构

在 GitHub Release **`desktop-v0.2.1`** 下载：

1. **`ScreenLens-Desktop-0.2.1-win64.zip`**（必选，本体 + ONNX Runtime + 共享 `packs/ocr-common/det.onnx`，解压即用在线翻译）
2. **`ja-zh-win64.zip`**（可选，位于 `desktop-v2.0.0` Release，解压放入 `packs/`，包含日→中离线翻译模型 **+ 内置日语 PP-OCRv4 模型与字典**）
3. **`nllb-200-en-zh-win64.zip`**（可选，位于 `desktop-v2.0.0` Release，解压放入 `packs/`，包含英→中 `NLLB-200-600M int8` 离线模型）

解压后目录结构：

```text
ScreenLens-Desktop/
├── ScreenLens.exe
├── onnxruntime.dll
├── onnxruntime_providers_shared.dll
├── 使用说明.txt
└── packs/
    ├── ocr-common/
    │   └── det.onnx
    ├── ja-zh/                (可选)
    │   ├── model.bin / ...
    │   ├── ocr_rec.onnx
    │   └── ocr_dict.txt
    └── nllb-200/             (可选)
        └── model.bin / ...
```

## 从源码编译

环境要求：Visual Studio 2022 Build Tools（MSVC C++20）、Windows SDK 10.0.22621+、CMake 3.20+、Ninja。

准备依赖：
1. 将 OpenNMT/CTranslate2 v4.7.1 放到与本目录平级的 `../screenlens-v2/native/CTranslate2`（或通过 `-DCT2_SRC=...` 指定）。
2. 解压 `onnxruntime-win-x64-1.20.1.zip` 到 `third_party/ocr/ort/onnxruntime-win-x64-1.20.1/`。

编译：

```bat
call "C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat"
cmake -B build -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build --target ScreenLens -j
```

> 提示：修改 `.h` 头文件结构体布局后，建议先删除 `build\CMakeFiles\ScreenLens.dir` 再执行构建。

## 配置文件与日志

- 配置：`%LOCALAPPDATA%\ScreenLens\config.ini`
- 运行日志：`%LOCALAPPDATA%\ScreenLens\run.log`
- 崩溃日志：`%LOCALAPPDATA%\ScreenLens\crash.log`（仅异常时生成）
