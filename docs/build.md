# NativeAOT 构建与安装

## 从 GitHub 获取

[GitHub Releases](https://github.com/IceCream-QAQ/AwALegado/releases) 提供按版本发布的安装包、更新日志和校验文件。开发版可在 [NativeAOT packages](https://github.com/IceCream-QAQ/AwALegado/actions/workflows/native.yml) 的成功运行记录中按文件名下载 Artifacts。每个产物单独上传，不再套一层 ZIP。

| 目标 | 运行器 | 输出 |
| --- | --- | --- |
| win-x64 | windows-2025 | AwALegado-windows-amd64.exe |
| Linux amd64 | ubuntu-24.04 | 4 个 AppImage、3 个 RPM、1 个 DEB |
| Linux aarch64 | ubuntu-24.04-arm | 4 个 AppImage、3 个 RPM、1 个 DEB |
| osx-arm64 | macos-15 | AwALegado-macos-arm64.dmg、AwALegado-macos-arm64.app.tar |
| android-arm64 | ubuntu-24.04 | 开发构建为 AwALegado-android-arm64-debug.apk，Release 为 AwALegado-android-arm64-release.apk |
| ios-arm64 | macos-15 | AwALegado-ios-arm64-unsigned.ipa |

完整构建包含 11 个打包任务，提供 21 个安装包，其中 Linux 占 16 个。推送到 `master` 的构建还会保存一个小型 JSON 记录，用于后续发版。用 `shasum -a 256 文件名` 或 PowerShell 的 `Get-FileHash 文件名` 计算下载文件的摘要，与 Release 附件 `SHA256SUMS` 中同名文件的记录对照。

完整构建时，macOS 和 iOS 共用一个 `macos-15` 任务，Apple 平台只排一次队。先构建并上传 DMG 和应用 TAR，再切换 Xcode 和 .NET SDK 构建 IPA。两个平台共用 JDK、Python 和 NuGet 缓存。iOS 从同一提交解出独立的源码目录，避免复用桌面构建的 `bin` 和 `obj`。

共用工具准备成功后，即使 macOS 的打包或上传失败，未取消的任务仍会尝试构建 iOS。任一平台失败都会阻止 Android 正式签名和版本发布，已成功上传的文件仍可下载。重跑这个任务会重新构建两个平台。

### Apple 运行器排队超时

`NativeAOT packages` 整轮结束后，独立的 [Retry Apple runner allocation](../.github/workflows/retry-apple.yml) 工作流会在 Linux 上检查失败原因。仅当 Apple 是唯一未成功且未跳过的任务、没有获配运行器、一个步骤都未执行，且 GitHub 明确报告未能分配托管运行器时，才会请求[重跑指定任务和依赖它的后续任务](https://docs.github.com/en/rest/actions/workflow-runs#re-run-a-job-from-a-workflow-run)。已成功的 Windows、Linux 和 Android 打包任务不重跑。仅有容量提醒不触发重试。

每个原始运行最多尝试 5 次（首次加 4 次重试，手动重跑也计数）。手动取消整轮运行、已进入编译或测试、其他平台失败、分支或标签已移动以及已有新尝试时均跳过。到达上限后可以在原构建页面手动重跑。重试脚本默认只读，工作流显式传入 `--apply` 才会提交重跑请求。

该工作流需要先进入默认分支，仅读取本仓库 `master` 和版本标签的推送或手动构建。它从默认分支加载脚本，使用任务级 `actions: write`、`checks: read` 和 `contents: read` 权限，无需额外配置个人令牌。

## 标签发版

标签决定 GitHub Release 的名称和发布渠道。安装包保留编译时的版本名。工作流把版本名、构建号和完整提交 SHA 逐行写入应用的嵌入资源 `ReaderVersion.txt`。在开发机上直接构建时，版本名和构建号默认取自 `Directory.Build.props`，提交 SHA 可通过环境变量 `AWALEGADO_COMMIT` 提供。

### 复用 master 构建

1. 如需让包内版本名与计划发布的版本一致，在推送前将 `Directory.Build.props` 的 `Version` 填为目标版本（不带 `v`）。`master` 取预填值与最近标签中较新的版本。构建号仍取 `git rev-list --count HEAD`，无需手动更新 `ApplicationVersion`。
2. 等待同一提交的 `master` 推送构建成功，再创建新标签。标签工作流先在 Linux 上用 `git rev-parse HEAD^{commit}` 解析提交，避免误用附注标签对象的 SHA。只查本仓库 `native.yml` 的成功 `push` 记录。机器可读的 `AwALegado-build-v*.json` 记录包含运行 ID、提交 SHA、包内版本和构建号。
3. 同一运行的提交 SHA 和构建号都必须一致。预检核对记录摘要、21 个包的文件名、有效期、大小和 SHA-256 摘要信息。命中时跳过所有打包任务，按原始产物 ID 下载 20 个非 Android 包和 1 个待签名 APK。APK 按原包版本名及构建号校验并正式签名，发版时再次核对标签提交和 21 个包。构建记录和调试 APK 均不随 Release 发布。
4. 若构建仍在排队、失败、过期、缺少文件或元数据，或查询 GitHub 失败，立即按标签完整重建。若文件在预检通过后被删除或下载时校验不符，工作流会停止发布。重跑整个工作流可重新判断是否需要构建。

例如，`master` 的版本名为 `0.7.0`、构建号为 `49`，同一提交随后发布 `v0.8.0-rc.1` 和 `v0.8.0`。只要主分支产物仍可用，两次都可以复用。系统和包管理器显示的版本仍为 `0.7.0`，Release 会注明包内版本。Android 开发包使用调试证书，无法直接覆盖安装正式签名包，反向也一样。

Release 正文首行固定为 `<!-- awalegado build=49 commit=<完整提交 SHA> -->`（示意），供客户端从一次 REST 请求中读取。相同提交不重复提醒，不同提交仅在正式版构建号更大时提示。旧版公告缺少标记时沿用版本名比较。提交数不能唯一标识提交，避免重写发版分支历史。

### 发布步骤

首次发版前先配置 [Android 发布签名](#android-发布签名)。将需要发布的提交推送到 `master` 后，在该提交上创建并推送一个新标签。以下以正式版 `v0.6.0` 为例。

```sh
git tag -a v0.6.0 -m "AwALegado v0.6.0"
git push origin v0.6.0
```

- 正式版使用 `vX.Y.Z`。`vX.Y.Z-beta.N` 和 `vX.Y.Z-rc.N` 会发布为预发布版，不替换最新正式版。各段使用十进制整数，不加多余的前导零。
- 仅新标签的推送触发发布。`master` 推送和手动运行只打包，主分支上的纯文档更新会跳过自动构建。标签格式不符合规则时，版本检查会阻止发版。
- 工作流沿第一父链查找最近的版本标签。构建号统计本次提交及它的所有祖先。无法复用时，标签去掉 `v` 后用作新包的版本名。
- 更新日志以上一个主线版本标签为起点，排除该标签已有的提交，包含本次标签的提交。预发布标签也可作为起点。日志逐条列出提交标题和链接，包含合并提交和新合入的分支提交。首个版本列出全部历史。
- 发布任务等待正式签名成功，再检查 21 个文件的文件名、完整性和校验值。只有发布任务申请 `contents: write`。它使用 GitHub 自动提供的令牌，上传安装包和 `SHA256SUMS` 后公开 Release。若构建失败，可在 Actions 重跑失败任务。若上传中断，先检查 Releases 中是否有未完成的草稿，处理后再重跑。工作流不会覆盖已发布的版本，也不会提交版本文件或发布到应用商店。

以 `v0.6.0-rc.1` 和第 28 个提交为例，Android 版本为 `0.6.0-rc.1`，构建号为 `28`。Apple 平台使用纯数字版本 `0.6.0` 和构建号 `28`。Windows 文件版本为 `0.6.0.28`。RPM 和 DEB 使用 `0.6.0~rc.1-28`，让预发布版排在同版本的正式版之前。RPM 还会附加 EL 主版本。为适配 Windows 四段文件版本，当前构建号上限为 65535。

本地运行 `python3 -m unittest discover -s Tests -p 'test_*.py' -v` 可验证发版和运行器重试规则。直接调用打包脚本时默认沿用 `Directory.Build.props`，也可同时设置 `AWALEGADO_VERSION`（去掉 `v`）和 `AWALEGADO_BUILD`，复现指定版本。

## Android 发布签名

执行 `master` 构建、手动运行或本地打包时，Android 使用 Release 优化和临时调试证书。推送正式版、Beta 或 RC 标签时，复用预检命中或全部打包任务成功后，才启动独立的 `sign-android` 任务。它在新运行器上使用 [apksigner](https://developer.android.com/tools/apksigner) 替换已有签名，保留经过测试的应用内容。只有该任务的签名步骤会收到密钥和密码。发布任务只接收已验证的 APK、公开证书指纹和文件摘要。

### 首次配置

1. 为项目准备专用的 PKCS#12 密钥库，只放一把私钥，私钥与密钥库共用一个强密码。已有正式版本时必须沿用原密钥。首次创建可使用下面的命令，在受信任设备的仓库外目录中执行，按提示输入密码。将加密密钥库和密码分开备份，确认备份可恢复。丢失密钥会影响已安装版本的[后续更新](https://developer.android.com/studio/publish/app-signing)。

   ```sh
   umask 077
   keytool -genkeypair -storetype PKCS12 -keystore awalegado.p12 \
     -alias awalegado -keyalg RSA -keysize 3072 -validity 10000 \
     -dname "CN=AwALegado"
   keytool -list -v -keystore awalegado.p12 -alias awalegado
   ```

2. 在仓库 Settings → Environments 创建 `android-release`。在 Deployment branches and tags 中仅允许类型为 Tag 的 `v*`，并通过仓库规则限制发布标签的创建和修改权限。需要人工复核时可配置 Required reviewers。切勿将此密钥配置为普通分支也能读取的仓库级 Secret。详见 [GitHub 环境保护规则](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments)。
3. 在该环境中设置下表的两项 Secret 和一项 Variable。指纹取自上一步 `keytool` 输出的证书 SHA-256，允许带冒号。不要使用 APK 或密钥库文件的 SHA-256。

| 类型 | 名称 | 内容 |
| --- | --- | --- |
| Secret | `ANDROID_KEYSTORE_BASE64` | PKCS#12 文件的单行 Base64 编码 |
| Secret | `ANDROID_KEYSTORE_PASSWORD` | 密钥库密码 |
| Variable | `ANDROID_CERT_SHA256` | 预期的公开签名证书指纹 |

也可以在密钥库所在目录通过 GitHub CLI 配置。先确认目标仓库和环境，密码在交互提示中输入。Base64 编码的密钥库仍是敏感数据，请勿将其写入仓库、聊天或日志。

```sh
repo=IceCream-QAQ/AwALegado
base64 < awalegado.p12 | tr -d '\r\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repo" --env android-release
gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$repo" --env android-release
gh variable set ANDROID_CERT_SHA256 --repo "$repo" --env android-release
```

### 校验和升级

签名任务要求 Android SDK Build Tools 35 或更高版本。脚本核对包名、版本名、构建号和不可调试标记，验证签名、单一证书指纹及 16 KiB 对齐。密钥库只在临时目录中还原。缺少配置或验证失败时停止发版，绝不回退到调试签名。补齐配置后可从 Actions 重跑失败的任务。

Release 只包含 `-release.apk`。安装前可用 `apksigner verify --verbose --print-certs AwALegado-android-arm64-release.apk` 对照 Release 中的证书指纹，再用 `SHA256SUMS` 核对文件。首次从调试签名包切换时，请先确认进度已同步，卸载旧包会清除本地数据。之后保持包名和签名证书不变，并使用更大的构建号。

## 平台说明

- Windows 只分发未签名的 amd64 EXE。网页登录依赖系统 WebView2 Runtime。
- Linux 按 CPU 和系统 C 库选择安装包。可直接运行 AppImage，也可以通过系统包管理器安装 RPM 或 DEB。
- macOS 两种包中的应用相同。打开 DMG 后，将左侧的云图（Yuntu）拖入右侧「应用程序」文件夹。TAR 可用 `tar -xf AwALegado-macos-arm64.app.tar` 展开。分发副本移除了链接器临时签名，也没有公证。[Apple Silicon 要求代码签名](https://developer.apple.com/documentation/xcode/embedding-a-helper-tool-in-a-sandboxed-app)。如已核实来源并决定本地测试，可在可写目录运行 `codesign --force --sign - --timestamp=none AwALegado.app`，再执行 `codesign --verify --strict AwALegado.app`。本地签名不提供开发者身份或公证。
- Android 使用 Release 模式的 [NativeAOT](https://learn.microsoft.com/dotnet/android/messages/xa1040)，APK 仅包含 arm64-v8a。为兼容自建服务，应用允许 HTTP，公网请使用 HTTPS。系统 WebView 可能保留站点数据。
- iOS 和 iPadOS 共用一个面向真机的未签名 IPA，包含 `Payload/AwALegado.app`。安装前需要用自己的 Apple 签名身份和相应描述文件重新签名。包内没有证书私钥或描述文件。

## 评论语音播放

阅读器使用与 kAwA 匹配的 `AwAUI.Media 0.3.8`。平台入口直接注册后端，播放逻辑位于 [ReviewVoice.kt](../Reader/ReviewVoice.kt)。音频按需下载，交给原生后端解码，无需在发布目录中放置额外的托管播放器或外部播放程序。

| 目标 | 后端 |
| --- | --- |
| macOS、iOS、iPadOS | AVFoundation |
| Android | Android MediaPlayer |
| Windows | Media Foundation，需要系统媒体组件 |
| Linux glibc 和 musl | GStreamer 1.0，使用 `playbin`、音频输出插件和对应解码器 |

DEB 和 RPM 将常用的 GStreamer 插件列为推荐依赖。AppImage 使用本机的 GStreamer。Debian 或 Ubuntu 上可安装 `gstreamer1.0-plugins-base`、`gstreamer1.0-plugins-good` 和 `gstreamer1.0-libav`。RPM 系统可先安装 `gstreamer1-plugins-base` 和 `gstreamer1-plugins-good`。不同发行版提供的编解码器有差异，详见 [GStreamer Linux 安装说明](https://gstreamer.freedesktop.org/documentation/installing/on-linux.html)。缺少播放器或解码器时，语音控件会显示错误，其他阅读功能仍可使用。

## Linux 运行环境

本地书架和笔记使用系统 SQLite 3。DEB 和 RPM 分别声明 `libsqlite3-0` 和 `sqlite-libs` 依赖。AppImage 需要系统提供 `libsqlite3.so.0`，Alpine 可安装 `sqlite-libs`。

文件名统一为 `AwALegado-linux-<架构>-<libc>.<格式>`。运行 `uname -m`，输出 `x86_64` 时选 `amd64`，输出 `aarch64` 时选 `aarch64`。RPM 内部架构按惯例使用 `x86_64` 和 `aarch64`，DEB 使用 `amd64` 和 `arm64`。

| 文件标签 | 构建环境 | AppImage | RPM | DEB |
| --- | --- | --- | --- | --- |
| `glibc228` | Rocky Linux 8，glibc 2.28 | 两种架构 | EL8 | 两种架构 |
| `glibc234` | Rocky Linux 9，glibc 2.34 | 两种架构 | EL9 | — |
| `glibc239` | Rocky Linux 10，glibc 2.39 | 两种架构 | EL10 | — |
| `musl` | Alpine 3.24 | 两种架构 | — | — |

Debian 和 Ubuntu 用户可选择对应架构的 DEB。RHEL 系用户按系统主版本选择 RPM。其他 glibc 桌面可用 `getconf GNU_LIBC_VERSION` 查询版本，选择基线不高于本机的 AppImage。例如 glibc 2.36 可选 `glibc234`。标签标注构建基线，实际二进制所需的最高 GLIBC 符号版本可能更低。

在[首次分层构建](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52086649970)中，两种架构检查出的最高 GLIBC 符号版本一致。EL8 为 2.27，EL9 为 2.34，EL10 为 2.38。该结果用于核对链接环境，实际运行还取决于 CPU、图形库、ICU 和 OpenSSL。支持范围按表中构建基线选择。

以下命令按系统和架构任选一组。安装后可从应用菜单的「云图」或「Yuntu」启动。命令仍为 `AwALegado`，RPM 和 DEB 包名均为 `awalegado`，可分别用 `sudo dnf remove awalegado` 或 `sudo apt remove awalegado` 卸载。包管理器使用应用版本和构建号识别升级，RPM 还会加上 `.el8`、`.el9` 或 `.el10` 后缀。卸载不删除用户目录里的数据。

```sh
# Debian / Ubuntu，amd64
sudo apt install ./AwALegado-linux-amd64-glibc228.deb

# EL9，aarch64
sudo dnf install ./AwALegado-linux-aarch64-glibc234.rpm

# AppImage，示例为 Alpine amd64。没有 FUSE 时可追加 --appimage-extract-and-run
chmod +x AwALegado-linux-amd64-musl.AppImage
./AwALegado-linux-amd64-musl.AppImage
```

AppImage 的静态启动器只负责挂载或解包，桌面窗口和网页登录仍会使用系统库。

- musl 版在 Alpine 3.24 中构建，分别使用 `/lib/ld-musl-x86_64.so.1` 或 `/lib/ld-musl-aarch64.so.1`。适用于使用 musl 的桌面系统。仅有旧版 glibc 的系统缺少对应的加载器和 musl 版动态库，切换包名或使用自解压模式均不能补齐这些依赖。
- 需要可用的 X11 或 Wayland 桌面、图形驱动、ICU 和中文字体。Alpine 上可安装 `icu-libs icu-data-full fontconfig font-noto-cjk`。网页登录还需要 WebKitGTK 或 WPE WebKit，Alpine 的 WebKitGTK 4.1 包名为 `webkit2gtk-4.1`。

## 本地构建

直接构建时，在目标系统上安装 Python 3、JDK 21 和根目录 global.json 指定的 .NET SDK。使用 musl 容器脚本时，这些依赖由容器提供。只有 macOS 的 DMG 打包步骤使用额外的 Python 包。NuGet.Config 指向 DotKt 的自建源与 NuGet.org。移动宿主独立于桌面解决方案，构建桌面应用时无需移动工作负载。

在仓库根目录选择一个目标，运行相应命令。产物写入 `artifacts/packages/<目标>`，也可以用环境变量 `OUT_DIR` 更改 artifacts 的位置。

```sh
python3 scripts/build.py win-x64
bash scripts/linux-glibc.sh amd64 glibc228
bash scripts/linux-glibc.sh aarch64 glibc234
bash scripts/linux-glibc.sh amd64 glibc239
bash scripts/linux-musl.sh linux-musl-x64
bash scripts/linux-musl.sh linux-musl-arm64
python3 scripts/build.py osx-arm64 --locked-mode
python3 scripts/build.py android-arm64
python3 scripts/build.py ios-arm64
```

- Windows 需要 Visual Studio C++ 桌面工具链和 Windows SDK，命令中的 python3 可换为 python。
- Linux 的两种封装脚本都从 `git archive HEAD` 读取当前提交，结果写到 `artifacts/packages/linux-<架构>-<libc>`。八个组合按架构共用锁定 SHA-256 的 [AppImage type-2 运行时](https://github.com/AppImage/type2-runtime/releases/tag/continuous)。
- glibc 版使用对应架构的 Ubuntu 运行器，需要 Git、Docker、.NET 10.0.405、设置了 `JAVA_HOME` 的 JDK 21、Python 3、dpkg-deb、中文字体和 Xvfb。脚本将宿主的 SDK 和 JDK 只读挂载到 Rocky Linux 容器。每档独立编译和链接一次，检查 ELF 架构及 GLIBC 符号上限，再复用 AppImage 内的 `usr` 目录制作系统安装包。RPM 在对应的 Rocky Linux 容器中安装运行，DEB 在 Debian 12 中安装运行。两个检查都包含卸载。使用原生环境直接执行 `python3 scripts/build.py linux-x64` 或 `linux-arm64` 时只生成按本机 glibc 标记的 AppImage。
- musl 封装命令需要 Git 和 Docker。它把当前提交的源码送入固定摘要的 .NET 10.0.405 Alpine NativeAOT 镜像，隔离本机编译缓存。可在装有对应依赖的原生 Alpine 环境中运行 `python3 scripts/build.py linux-musl-x64` 或 `python3 scripts/build.py linux-musl-arm64` 构建工作区版本。CI 为两种架构分别使用原生运行器，打包前通过 readelf 检查解释器并拒绝 GLIBC 符号版本。打包后在容器中对 AppImage 做离屏测试和 Xvfb 窗口启动测试。
- macOS 桌面需要 Xcode Command Line Tools 和带 pip 的 Python 3.9 或更高版本。也可用 `./scripts/macos.sh --locked-mode`。仓库签入的锁文件以 osx-arm64 为准，其他目标将锁文件放在 obj 下。
- Android 另需 .NET SDK 11.0.101、Android SDK 及 NDK。配置 ANDROID_HOME 和 ANDROID_NDK_HOME，在 Mobile/Android 下运行 `dotnet workload install android --version 11.0.101 --source https://api.nuget.org/v3/index.json`。执行打包脚本时它会自动选用该目录的 global.json。JDK 和 .NET 10 仍用于 DotKt 编译。
- iOS 使用 macOS 15.6 或更高版本、Xcode 26.3、.NET SDK 10.0.204 和 [iOS 工作负载集 10.0.202](https://github.com/dotnet/macios/releases/tag/dotnet-10.0.1xx-xcode26.2-10233)。保留根目录的 .NET 10.0.405 供 DotKt 工具使用。用 `xcodebuild -version` 确认 Xcode，在 `Mobile/iOS` 下运行 `dotnet workload install ios --version 10.0.202 --source https://api.nuget.org/v3/index.json`。打包脚本在同一目录选择 SDK。最低部署版本仍为 iOS / iPadOS 15.0。

[GitHub 计划在 2027 年 11 月 29 日停用 macos-15](https://github.com/actions/runner-images/issues/15456)。升级时一起核对运行器、预装 Xcode、iOS 工作负载集和 `Mobile/iOS/global.json`。

### iOS 打包验证

切换后两次 iOS 任务均生成了未签名 IPA。按工作流创建至任务开始计算，[第一次](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52082126547/job/161041256923) 等待 33 秒，[第二次](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52083150346/job/161044384176) 等待 6 秒。排队时长会随运行器容量变化。两次运行产物的 `DTXcode` 均为 `2630`，iPhoneOS SDK 为 26.2，`MinimumOSVersion` 和 Mach-O 的 `minos` 均为 15.0，设备族包含 iPhone 和 iPad。

## 应用名称和图标

中文显示名为「云图」，英文名为 Yuntu。应用标识、仓库、程序集、数据目录和 Release 产物文件名沿用原值。macOS 保留 `AwALegado.app` 的磁盘路径和同名的基础 `CFBundleDisplayName`，Finder 才会使用本地化的名称。菜单栏取自包内的进程名 `Yuntu`。macOS 和 iOS 共享 `assets/Apple` 中的名称资源。

帆船图标「一叶舟」的矢量原稿在 [Yuntu.svg](../assets/Yuntu.svg)，侧栏直接使用该图。图标输出不超过 40 像素时使用 [Yuntu-small.svg](../assets/Yuntu-small.svg)，加宽帆间留白。修改后在 macOS 仓库根目录执行 `swift scripts/Icon.swift`，将生成的资源一起提交。每个尺寸都从矢量稿直接渲染。

- [Android 自适应图标](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)使用 `@mipmap/awalegado`。Android 8 及以上由启动器合成墨黑底色与透明帆船前景。图层大小为 108 dp，帆船放在中心直径 66 dp 的安全区内。主题图标复用前景的透明度。Android 7 使用五档密度的独立图标。
- [iOS 和 iPadOS 图标目录](https://developer.apple.com/documentation/xcode/configuring-your-app-icon)采用 All Sizes。iPhone 和 iPad 分别提供通知、设置、搜索和主屏幕图标，包含 iPad Pro 的 167 像素图标与 1024 像素的商店图标。所有文件均为方形 RGB PNG，由系统处理圆角。
- [macOS 图标集](https://developer.apple.com/library/archive/documentation/GraphicsAnimation/Conceptual/HighResolutionOSX/Optimizing/Optimizing.html)为应用和安装盘分别提供 16、32、128、256、512 点的 1× 和 2× 图标，用 `iconutil` 打包为 ICNS。Windows 使用 16 至 256 像素的七档 ICO，Linux 使用 256 像素 PNG。

## macOS 安装窗口

脚本通过 pip 按 `scripts/dmg-requirements.txt` 中的版本和 SHA-256 安装 dmgbuild 及其依赖。工具只在临时目录中使用，打包结束后自动清理。构建直接写入 Finder 布局，无需授权脚本控制 Finder。

`assets/DmgBackground.tiff` 包含两档采用 JPEG 压缩的 sRGB 背景，打包时直接复制到安装盘。替换时按顺序保留 660 × 440 像素（72 DPI）和 1320 × 880 像素（144 DPI），两档都对应 660 × 440 点的窗口。请为左右两个图标和下方文件名留白，并让箭头与 `scripts/build.py` 中的 `locations` 对齐。`assets/DmgVolume.icns` 用作挂载后的磁盘图标。背景和磁盘图标只放在安装盘里。

## 验证范围

桌面任务验证发布后的可执行文件并运行离屏阅读测试。Windows 检查 PE 架构和 CLR 头，Linux 检查 ELF 架构并实际运行打包后的 AppImage，macOS 对 DMG 执行 `hdiutil verify`，再只读挂载，核对应用包内文件、应用程序链接、磁盘图标、图标位置及背景引用。Android 检查 APK 签名和原生库，iOS 检查设备类型、架构、未签名状态及 IPA 结构。移动端打包检查无法覆盖真机上的输入法、后台恢复和网页登录。

在 Alpine 上，[首次运行](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52082126547/job/161041256898) 时主线程触发了 AwAUI 的剩余栈空间保护。现在仅 `linux-musl-*` 使用显式分配 8 MiB 栈的 UI 线程。离屏模式和普通窗口共用这个入口。两种架构的 [x86_64 检查](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52083150346/job/161044383852) 和 [aarch64 检查](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52083150346/job/161044384216) 都覆盖了离屏阅读和 X11 软件渲染窗口的打开与关闭。Wayland、真机 GPU 和网页登录需另行验证。
