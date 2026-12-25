# ScreenLens v2

基于 **Kotlin 极简原生 View + C++17 CTranslate2 (`int8`)** 的安卓屏幕原位翻译器重写版。  
零 Compose / Material3 / AppCompat / ONNX Runtime 依赖，译文以半透明磨砂玻璃卡片直接覆盖原文，滑动或切换页面瞬间消失。

## v2.0.0 核心特性

- **极小原生引擎**：静态链接 `OpenNMT/CTranslate2 v4.7.1` + `ruy`（ARM64 NEON `int8`），`libscreenlens_ct2.so` Release 仅约 `2 MB`（相比 v1 `libonnxruntime.so` `31.5 MB` 缩小 15×）。
- **紧凑离线模型包**：`en-zh`、`ja-zh` 均已量化为 CTranslate2 `int8`（各约 `79 MB`），整合包从 v1 的 `684 MB` 降至 **`185.5 MB`**。
- **专向离线翻译**：离线模式移除自动猜测，强制用户显式选择 **`英 → 中`** 或 **`日 → 中`**，提升短句与混合文本准确率（默认仅译成中文，不反译中文）。
- **仅翻译外语语块**：跳过纯数字、时间、符号及已是目标语言的语块，不遮挡无需翻译的文字。
- **极速隐藏**：`TYPE_ACCESSIBILITY_OVERLAY` 保留窗口免重建 + `1×1` `FLAG_WATCH_OUTSIDE_TOUCH` 哨兵，竖向滑动清除分发约 `3.7 ms`。
- **逐块流式渲染**：离线与在线模式均为翻译好一块立即显示一块（离线冷缓存实测首块约 `458 ms` 上屏）。
- **在线 API 自由互译**：内置 `DeepSeek`、`硅基流动`、`通义千问`、`Kimi`、`智谱 GLM` 预设，支持自由选择源语言 / 目标语言（`自动识别 / 中文 / 英语 / 日语 / 韩语 / 法语 / 德语 / 西班牙语 / 俄语`）及一键互换。
- **全新深色 UI & 原版图标**：统一 `#0B1019` / `#3BE0CE` / `#8B7CFF` 视觉语言，适配 Android 12+ 深色启动页，复用 v1 原版自适应图标。

## 下载与使用

见 [GitHub Releases](https://github.com/zhuyuchen3833-ctrl/screenlens/releases/tag/v2.0.0)：

- `screenlens-2.0.0-arm64-full.apk`：整合包（内置 `en-zh` + `ja-zh` 离线包，开箱即用）。
- `screenlens-2.0.0-arm64.apk`：软件本体（不含离线包，适合仅用在线 API 或自行管理离线包）。
- `en-zh.zip` / `ja-zh.zip`：独立 CTranslate2 `int8` 离线语言包。

> 要求：Android 11+（`minSdk 30`）、`arm64-v8a` 64 位设备。需要开启 **悬浮窗权限** 与 **无障碍服务**。

## 从源码构建

1. 克隆 `OpenNMT/CTranslate2`（tag `v4.7.1`，含子模块）至 `native/CTranslate2/`，并应用 `native/ctranslate2-android.patch`（修复 Android NDK 下 `pthread_setaffinity_np` 编译错误）。
2. 如需内置离线包，将 `en-zh` / `ja-zh` 的 CTranslate2 `int8` 目录放入 `app/src/main/assets/packs/`。
3. 运行：
   - 整合包：`./gradlew :app:assembleDebug`
   - 本体包：`./gradlew :app:assembleDebug -PexcludePacks=true`

> **日转中模型转换提示**：`shun89/opus-mt-ja-zh` 在 Hugging Face 微调时 `<pad>`（id `65000`）是学习过的非零起始向量，使用 CTranslate2 转换时需保留 `<pad>` 向量并设置 `start_from_zero_embedding = False`、`decoder_start_token = "<pad>"`（`Helsinki-NLP/opus-mt-en-zh` 的 `<pad>` 为零向量，无此问题）。
