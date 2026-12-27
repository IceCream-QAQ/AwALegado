# NativeAOT 构建与安装

## 从 GitHub 获取

打开 [NativeAOT packages](https://github.com/IceCream-QAQ/AwALegado/actions/workflows/native.yml)，选择成功的运行记录，在 Artifacts 中按文件名下载。每个产物单独上传，不再套一层 ZIP。推送到 master、推送 v 开头的标签或点击 Run workflow 可以触发打包。纯文档更新跳过自动打包。工作流只申请仓库内容读取权限，不发布到应用商店。

| 目标 | 运行器 | 输出 |
| --- | --- | --- |
| win-x64 | windows-2025 | AwALegado-windows-amd64.exe |
| linux-x64 | ubuntu-24.04 | AwALegado-linux-x86_64.AppImage |
| linux-arm64 | ubuntu-24.04-arm | AwALegado-linux-aarch64.AppImage |
| osx-arm64 | macos-15 | AwALegado-macos-arm64.dmg、AwALegado-macos-arm64.app.tar |
| android-arm64 | ubuntu-24.04 | AwALegado-android-arm64-debug.apk |
| ios-arm64 | macos-26 | AwALegado-ios-arm64-unsigned.ipa |

构建日志末尾包含各个文件的 SHA-256。可用 `shasum -a 256 文件名` 或 PowerShell 的 `Get-FileHash 文件名` 核对下载。

## 平台说明

- Windows 只分发未签名的 amd64 EXE。网页登录依赖系统 WebView2 Runtime。
- Linux 需要系统图形环境和中文字体。网页登录根据宿主使用 WebKitGTK 或 WPE WebKit。AppImage 在相应架构的 Ubuntu 24.04 上编译并通过自解压模式做离屏测试。下载后运行 `chmod +x AwALegado-linux-*.AppImage`。没有 FUSE 时，可用 `./AwALegado-linux-x86_64.AppImage --appimage-extract-and-run`，arm64 请替换文件名。
- macOS 两种包中的应用相同。打开 DMG 后，将左侧 AwALegado 拖入右侧「应用程序」文件夹。TAR 可用 `tar -xf AwALegado-macos-arm64.app.tar` 展开。分发副本移除了链接器临时签名，也没有公证。[Apple Silicon 要求代码签名](https://developer.apple.com/documentation/xcode/embedding-a-helper-tool-in-a-sandboxed-app)。如已核实来源并决定本地测试，可在可写目录运行 `codesign --force --sign - --timestamp=none AwALegado.app`，再执行 `codesign --verify --strict AwALegado.app`。本地签名不提供开发者身份或公证。
- Android 使用 Release 模式的 [NativeAOT](https://learn.microsoft.com/dotnet/android/messages/xa1040) 和运行器生成的调试证书，APK 仅包含 arm64-v8a。不同任务的证书可能不同，系统可能拒绝覆盖安装。更换安装前请确认进度已同步。为兼容自建服务，应用允许 HTTP，公网请使用 HTTPS。系统 WebView 可能保留站点数据。
- iOS 和 iPadOS 共用一个面向真机的未签名 IPA，包含 `Payload/AwALegado.app`。安装前需要用自己的 Apple 签名身份和相应描述文件重新签名。包内没有证书私钥或描述文件。

## 本地构建

在目标系统上安装 Python 3、JDK 21 和根目录 global.json 指定的 .NET SDK。只有 macOS 的 DMG 打包步骤使用额外的 Python 包。NuGet.Config 指向 DotKt 的自建源与 NuGet.org。移动宿主独立于桌面解决方案，构建桌面应用时无需移动工作负载。

在仓库根目录选择一个目标，运行相应命令。产物写入 `artifacts/packages/<目标>`，也可以用环境变量 `OUT_DIR` 更改 artifacts 的位置。

```sh
python3 scripts/build.py win-x64
python3 scripts/build.py linux-x64
python3 scripts/build.py linux-arm64
python3 scripts/build.py osx-arm64 --locked-mode
python3 scripts/build.py android-arm64
python3 scripts/build.py ios-arm64
```

- Windows 需要 Visual Studio C++ 桌面工具链和 Windows SDK，命令中的 python3 可换为 python。
- Linux 需要 clang、zlib1g-dev、squashfs-tools、curl 和 fonts-noto-cjk。脚本核对 [AppImage type-2 运行时](https://github.com/AppImage/type2-runtime/releases/tag/continuous) 的 SHA-256 后再与 SquashFS 拼装。上游如替换运行时，需先核对发布记录，更新 scripts/build.py 的 RUNTIMES。
- macOS 桌面需要 Xcode Command Line Tools 和带 pip 的 Python 3.9 或更高版本。也可用 `./scripts/macos.sh --locked-mode`。仓库签入的锁文件以 osx-arm64 为准，其他目标将锁文件放在 obj 下。
- Android 另需 .NET SDK 11.0.101、Android SDK 及 NDK。配置 ANDROID_HOME 和 ANDROID_NDK_HOME，在 Mobile/Android 下运行 `dotnet workload install android --version 11.0.101 --source https://api.nuget.org/v3/index.json`。执行打包脚本时它会自动选用该目录的 global.json。JDK 和 .NET 10 仍用于 DotKt 编译。
- iOS 需要 macOS 和 Xcode 26.6，使用与之匹配的 [iOS 工作负载](https://github.com/dotnet/macios/releases/tag/dotnet-10.0.1xx-xcode26.5-10318)。在仓库根目录运行 `dotnet workload install ios --version 10.0.401 --source https://api.nuget.org/v3/index.json`。用 `xcodebuild -version` 确认活动工具链。

## macOS 安装窗口

脚本通过 pip 按 `scripts/dmg-requirements.txt` 中的版本和 SHA-256 安装 dmgbuild 及其依赖。工具只在临时目录中使用，打包结束后自动清理。构建直接写入 Finder 布局，无需授权脚本控制 Finder。

`assets/DmgBackground.tiff` 包含两档采用 JPEG 压缩的 sRGB 背景，打包时直接复制到安装盘。替换时按顺序保留 660 × 440 像素（72 DPI）和 1320 × 880 像素（144 DPI），两档都对应 660 × 440 点的窗口。请为左右两个图标和下方文件名留白，并让箭头与 `scripts/build.py` 中的 `locations` 对齐。`assets/DmgVolume.icns` 用作挂载后的磁盘图标。背景和磁盘图标只放在安装盘里。

## 验证范围

桌面任务验证发布后的可执行文件并运行离屏阅读测试。Windows 检查 PE 架构和 CLR 头，Linux 检查 ELF 架构并实际运行打包后的 AppImage，macOS 对 DMG 执行 `hdiutil verify`，再只读挂载，核对应用包内文件、应用程序链接、磁盘图标、图标位置及背景引用。Android 检查 APK 签名和原生库，iOS 检查设备类型、架构、未签名状态及 IPA 结构。移动端打包检查无法覆盖真机上的输入法、后台恢复和网页登录。
