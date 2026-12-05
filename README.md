# QuarkBox · 纯原生跨平台双网盘私人影院（夸克 + 115）

<p align="center">
  <strong>零中转服务器 · 零浏览器内核 · 100% 纯原生三端（Windows / macOS / Android）</strong><br/>
  同时支持直连你的夸克网盘与 115 网盘，自动识别杂乱目录并刮削海报、构建私人海报墙；支持本地手动改名锁定（防和谐）、原画直链内嵌字幕（ASS/SRT/PGS）及杜比视界色调映射播放。
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Windows-WPF%20%2B%20libmpv-0078D6?style=flat-square&logo=windows" alt="Windows" />
  <img src="https://img.shields.io/badge/macOS-SwiftUI%20%2B%20libmpv%20(arm64)-000000?style=flat-square&logo=apple" alt="macOS" />
  <img src="https://img.shields.io/badge/Android-Compose%20%2B%20Media3-3DDC84?style=flat-square&logo=android" alt="Android" />
  <img src="https://img.shields.io/badge/License-MIT-blue?style=flat-square" alt="MIT License" />
</p>

---

## 核心特性

### 1. 100% 纯原生架构（三端无浏览器、无 Electron、无 Node 后台）
| 平台 | 技术栈 | 视频解码引擎 | 当前版本 |
|---|---|---|---|
| **Windows (x64)** | C# WPF (DirectX) | 原生 `libmpv-2.dll`（`gpu-next`/`libplacebo` + D3D11 硬解 + `libass`/PGS） | `v2.4.0` |
| **macOS (Apple Silicon M1–M4)** | SwiftUI + AppKit + C Bridge | 原生 `libmpv.2.dylib`（VideoToolbox 硬件解码 + `libass`/PGS） | `v2.4.0` |
| **Android (手机 / 折叠屏 / 平板)** | Kotlin + Jetpack Compose | Media3 (ExoPlayer) + OkHttp 多云流 + 文本/位图字幕渲染 + 自适应布局 | `v3.4.0` |

### 2. 双云盘原生接入（夸克网盘 + 115 网盘同库共存）
- **原生 115 网盘支持**：三端同时支持 **115 App 扫码登录**、**Cookie 登录**（Android 额外支持应用内网页登录），可在同一片库中自由勾选夸克目录与 115 目录共存播放。
- **M115 原画直链 + 云端多码率 HLS**：客户端本地实现 115 M115 加密下载协议获取原画直链，并自动注入对应的 `User-Agent` / `Cookie` / `Referer`，同时兼容 115 云端多分辨率 M3U8 转码流。

### 3. 智能影视意图识别 + 本地手动改名与永久锁定（防和谐）
针对网盘资源命名杂乱、防和谐替换字、多版别嵌套等痛点，内置三端算法完全一致的 v3 识别引擎，并在 `v2.4.0` 新增防和谐手动识别体系：
- **本地手动改名 / 手动匹配海报**：针对含乱码防伪、拼音缩写等极端片名，可在详情页点击「编辑片名 / 手动识别」直接修改本地片名、年份、电影/剧集类型或手动搜索绑定海报。
- **永不改动网盘原文件 & 同步永久锁定**：所有修改仅保存于本机片库并标记 `ManualLocked`，重新同步网盘目录绝不会被覆盖，也绝不会触碰网盘原始文件名（彻底防和谐）。
- **版别/技术子文件夹自动跳过**：自动识别并跳过 `内嵌简英双语字幕 4K修复`、`全弹幕版 1080P`、`外挂简英双语字幕`、`花絮/特典/预告` 及扫描根目录，绝不误生成“空气电影”。
- **多源跨语言原名融合**：融合豆瓣 + 猫眼 + WMDB 结果并将英文原名自动回填校验，完美匹配 `Blade Runner`、`Blade Runner 2049`、`Resident Evil` 续集系列等纯英文命名影片。
- **防和谐遮罩 & 谐音/空格还原**：支持单字空格折叠（如 `澳 德 塞` → `奥德赛`）、跨引擎谐音共识校验与锚定通配遮罩识别（如 `是II相` / `是A首A` 自动归并多季为完整剧集）。
- **就近优先年份提取 & 多版别去重**：从内层目录向高层解析年份并在合集边界截断（准确区分不同年代翻拍/重置版），同季同集存在多个画质或弹幕版别时自动择优去重，连播不重复。
- **严格置信度门控**：宁可保留干净原名，绝不张冠李戴塞入未保存过的陌生电影。

### 4. 影院级播放体验（原画直链 · 全能字幕 · 杜比视界）
- **画质实时无缝切换（含「原画直链」）**：支持 原画直链 / 4K / 2K / 超清 / 高清 / 标清 / 流畅 随时切换，并可在设置中开启「默认优先原画直链」；自动保持进度、倍速与字幕状态。
- **全能字幕系统（外挂 + MKV/MP4 内嵌文本/位图）**：
  - 自动关联云盘同目录外挂字幕（`ASS / SSA / SRT / VTT`），自动检测并修复 `GB18030 / GBK / UTF-16 / UTF-8` 乱码；
  - 完整支持 **MKV/MP4 内嵌多语言字幕与 PGS/VobSub 位图字幕**，播放云端转码流未检测到内嵌字幕时，字幕面板提供「一键切换原画直链加载内嵌字幕」快捷入口；
  - 支持加载/拖拽本地字幕，实时调节字号、描边与时间轴偏移，彻底杜绝双层重复字幕。
- **杜比视界与 HDR 支持**：
  - Windows 端原生 `libmpv` 升级启用 `vo=gpu-next`（`libplacebo` 色调映射引擎，老旧显卡自动回退 `gpu`），在「原画直链」下支持杜比视界 **P5 / P8** 及 **P7（基础层 + RPU 动态元数据，不偏绿偏紫）** 与 HDR10；
  - macOS / Android 端在「原画直链」下分别交由 `libmpv`（VideoToolbox）与 Media3 硬件管线结合系统显示能力解码播放。
- **多设备自适应与断点续播**：手机竖屏/横屏、折叠屏与平板自适应排版，自动记录观看进度与剧集连播。
- **内置 GitHub Release 一键检查更新**：三端设置页均内置「检查更新」按钮，自动对接本仓库 Releases，发现新版本后弹窗展示更新日志并询问是否升级，确认后自动下载、SHA-256 校验并无损保留个人片库数据完成更新。

### 5. 隐私与账号安全
- **零中转服务器**：全部请求由本机客户端直连夸克 / 115 官方接口，所有 Cookie、片库索引、海报缓存、观看进度均**仅存储在本地设备**。
- **只读低频设计**：仅执行目录浏览、播放直链/转码地址获取与外挂字幕读取，自带请求节流与严格并发控制，不改写网盘文件、不做分享/转存/爬虫。

---

## 目录结构

```text
QuarkBox/
├── native/                     # Windows 原生客户端源码（C# WPF + libmpv）
├── macos/                      # macOS Apple Silicon 原生客户端源码（SwiftUI + libmpv）
│   ├── Package.swift
│   ├── Sources/
│   ├── Resources/
│   ├── build-macos.sh          # 一键编译打包 QuarkBox.app 与 .dmg
│   └── 一键编译打包 QuarkBox.command
├── android-native/             # Android 原生客户端源码（Kotlin + Jetpack Compose + Media3）
│   ├── app/src/main/
│   ├── app/build.gradle.kts
│   └── build-release.bat
├── assets/                     # 跨平台应用图标（.ico / .icns / .png）
├── scripts/
│   ├── build-native.cjs        # Windows 原生编译与纯净分发 zip 打包脚本
│   ├── pack-mac-native-src.cjs # macOS 源码打包脚本（保留 Unix LF 与可执行权限）
│   └── mac-zip.cjs
└── LICENSE
```

---

## 从源码构建

### Windows（x64）
无需安装 Visual Studio，利用系统内置 `.NET Framework 4.x csc.exe` + Node.js 脚本即可一键编译：
1. 下载 64 位 `libmpv-2.dll`（可从 [shinchiro/mpv-winbuild-cmake](https://github.com/shinchiro/mpv-winbuild-cmake/releases) 获取）放到 `.cache/libmpv/libmpv-2.dll`。
2. 在项目根目录执行：
   ```bash
   node scripts/build-native.cjs
   ```
3. 构建产物位于 `release/QuarkBox-Native/QuarkBox.exe` 与纯净分发包 `release/QuarkBox-2.4.0-win-x64-native.zip`。

### macOS（Apple Silicon M1–M4）
在 Mac 上安装 Xcode Command Line Tools 与 Homebrew 后，直接双击 `macos/一键编译打包 QuarkBox.command`，或在终端运行：
```bash
cd macos
chmod +x build-macos.sh
./build-macos.sh
```
脚本会自动编译 `arm64` 原生二进制、递归打包 `libmpv.2.dylib` 及依赖库并完成本地 `codesign`，输出 `macos/dist/QuarkBox.app` 与 `macos/dist/QuarkBox-2.4.0-mac-arm64.dmg`。

### Android（手机 / 平板，免 Root）
需要 JDK 17+、Android SDK (API 35) 与 Gradle 8.10+（或直接用 Android Studio 打开 `android-native/`）：
1. （可选）如需正式签名包，在 `android-native/` 下新建 `keystore.properties`（已被 `.gitignore` 忽略，切勿提交）：
   ```properties
   storeFile=../path/to/your-release.jks
   storePassword=your_store_password
   keyAlias=your_alias
   keyPassword=your_key_password
   ```
   也支持通过环境变量 `QUARKBOX_KEYSTORE_PATH`、`QUARKBOX_STORE_PASSWORD`、`QUARKBOX_KEY_ALIAS`、`QUARKBOX_KEY_PASSWORD` 注入。
2. 运行构建：
   ```bash
   cd android-native
   gradle assembleRelease --no-daemon
   ```
3. APK 产物位于 `android-native/app/build/outputs/apk/release/`。

---

## 常用播放快捷键（Windows / macOS）

| 按键 | 功能 |
|---|---|
| `Space` / `K` | 播放 / 暂停 |
| `←` / `→` | 快退 / 快进 10 秒 |
| `↑` / `↓` / 滚轮 | 调节音量 |
| `M` | 静音切换 |
| `F` / 双击画面 | 进入 / 退出全屏 |
| `Esc` | 关闭弹层 / 退出全屏 / 返回片库 |
| `⌘K` (macOS) | 全局搜索片库 |

---

## 免责声明

本项目仅供个人学习与管理自有网盘合法影视资料使用，不提供、不存储、不传播任何影视资源内容。请遵守相关法律法规与网盘服务条款。

## License

[MIT License](LICENSE)
