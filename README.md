# AwALegado

用 Kotlin 和 [kAwA](https://github.com/IceCream-QAQ/kAwA) 写的文字阅读器。界面通过 [DotKt](https://github.com/tmyt/dotkt) 编译，连接 [kukume/legado-web](https://github.com/kukume/legado-web) 的 OpenAPI v1。当前交付为 macOS Apple Silicon 的 NativeAOT 应用。

![试读书架](docs/shelf.png)

## 0.2.0 界面

窗口和菜单参考 [Apple 为 macOS 设计的指南](https://developer.apple.com/design/human-interface-guidelines/designing-for-macos) 及[工具栏指南](https://developer.apple.com/design/human-interface-guidelines/toolbars)。控件参考 [shadcn/ui Nova](https://ui.shadcn.com/docs/changelog/2025-12-shadcn-create) 的紧凑间距和 [Neutral 主题](https://ui.shadcn.com/docs/theming)。窗口与菜单栏接入 macOS，页面控件由 kAwA 和 AwAUI 绘制。

- 外观默认跟随系统。连接页左上区域、书架侧栏底部和菜单栏的「显示 → 外观」可切换浅色、深色或跟随系统。阅读工具栏的月亮或太阳会切换整个应用的外观。
- 连接页在地址框按回车移到密钥框，再按回车连接。焦点框包住整行，在密钥显示或清除按钮上改用底色提示键盘位置。
- 资料库可以按全部、正在阅读、未读筛选。调整窗口或收起侧栏后，网格随可用宽度调整为 4 到 8 列。
- macOS 菜单栏提供「文件」「编辑」「显示」以及随页面切换的「书架」或「阅读」。可从菜单查询相应的键盘快捷键。

| 快捷键 | 作用 |
| --- | --- |
| ⌘F | 书架中查找图书，阅读时打开目录并查找章节 |
| ⌃⌘S | 显示或隐藏资料库侧栏或章节目录 |
| ⌘1 / ⌘2 | 网格视图 / 列表视图 |
| ⌘R | 刷新书架 |
| ⌘= / ⌘− / ⌘0 | 放大、缩小、恢复默认字号 |
| ← / → | 上一章 / 下一章 |
| Esc | 清除或退出搜索，阅读时返回书架 |

![深色书架](docs/dark-shelf.png)

## 使用

1. 打开 AwALegado.app。应用已做本机临时签名，未做 Developer ID 签名或 Apple 公证。运行时无需安装 Java 或 .NET。
2. 在 Legado Web 的「我的 → API Key」里创建一个密钥。已添加的文字书会出现在书架中。管理书源、导入 TXT 等操作仍在网页端完成。
3. 在应用填写服务地址，例如 `http://localhost:8955`。部署在子路径时保留该路径。也可以填写完整的 `/openapi/v1` 地址。公网连接建议使用 HTTPS。
4. 输入以 `lgd_` 开头的密钥，按回车或点「连接书架」。默认不保存。勾选「保存到系统钥匙串」后，下次启动会尝试重连。点「断开连接」可删除本机保存的密钥，服务端密钥仍然有效。

未部署服务时可以点「打开试读书架」。内置六篇原创短作，试读不联网，试读进度仅保留到退出试读书架。

## 阅读

- 书架支持书名或作者检索、网格和列表、最近阅读和书名排序，每页最多 36 本。
- 打开书籍时重新获取最新进度和目录。目录可搜索，每页最多 50 项，翻章会跳过卷名。
- 使用滚轮或触控板阅读。左右方向键切换章节，Page Up 和 Page Down 滚动正文，Esc 返回书架。点击顶部的目录、字号、字体和月亮图标调整排版。
- 更换章节并成功取到正文后立即保存。滚动停下 550 毫秒后保存章内位置。点「书架」会等待保存结束，失败可重试。直接关窗时最多等待 2 秒，无离线写入队列。其他设备的进度可通过刷新书架或重新打开书籍读取。
- 当前处理文字章节。封面按书籍编号在本地绘制，正文插图显示占位符。未接入 PDF、漫画、音频、视频、书源搜索、离线缓存或 SSE 实时跟读。

![阅读页](docs/reading.png)

## 在 macOS 构建

需要 .NET SDK 10.0.405、JDK 21 和 Xcode Command Line Tools。首次还原使用 NuGet.Config 中的 DotKt 自建源和 NuGet.org。脚本会优先使用 PATH 中的 dotnet，找不到时检查 ~/.dotnet。

```sh
./scripts/macos.sh --locked-mode
```

脚本依次还原解决方案、运行协议测试、执行 NativeAOT 发布、组装和签名应用、用发布后的程序做离屏交互测试，最后打包 ZIP。Apple Silicon 的输出在 `artifacts/AwALegado.app` 和 `artifacts/AwALegado-osx-arm64.zip`。仓库锁文件对应 osx-arm64。更换 RID 时去掉 `--locked-mode`，在对应系统上重新还原。Swift 仅用于重新绘制图标，常规打包直接读取 assets/AwALegado.icns。

详见[本版实测记录](docs/verification.md)。开发和快速检查可在工程根目录运行以下命令。

```sh
dotnet run --project Desktop
dotnet run --project Tests
mkdir -p artifacts/check
dotnet run --project Desktop -- --frames artifacts/check/dev
artifacts/AwALegado.app/Contents/MacOS/AwALegado --window-check
```

`--frames` 用 AwAUI Headless 生成实际界面截图，并测试搜索、翻章、进度恢复、排版和断开连接。参数为截图文件名前缀，可在后面附加宽和高。`--window-check` 短暂打开真实桌面窗口并自动关闭。这两种模式都不读取用户保存的密钥。

## 真实后端回归

本版对照 [legado-web 596d5e8 的路由](https://github.com/kukume/legado-web/blob/596d5e877514bf453ca7dcd0ad2a9c865b62d786/server/src/main/kotlin/io/legado/web/routes/OpenApiRoutes.kt) 和 [OpenAPI 定义](https://github.com/kukume/legado-web/blob/596d5e877514bf453ca7dcd0ad2a9c865b62d786/server/src/main/resources/openapi/openapi.yaml) 实现。进度沿用 [Legado](https://github.com/LegadoTeam/legado) 的字段名称，章内位置遵循 Web 服务定义的 0 至 10000 比例。请求头使用 X-API-Key 和本次连接的 X-Client-Id。遇到重定向会提示填写最终地址。

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | /openapi/v1/shelf | 认证和读取书架 |
| GET | /openapi/v1/books/{id} | 获取书籍、阅读进度和目录 |
| GET | /openapi/v1/books/{id}/content?index=N&saveProgress=false | 读取正文，不让下载动作改变进度 |
| PUT | /openapi/v1/books/{id}/progress | 串行写入 index、pos 和 title |

在 legado-web 源码目录用 JDK 25 执行 `sh gradlew :server:buildFatJar`。回到本工程，确认 PATH 中的 java 也是 25，运行以下命令。测试需要 Python 3，仅使用标准库。

```sh
python3 Tests/verify-live.py /path/to/legado-web/server/build/libs/legado-web.jar \
  artifacts/AwALegado.app/Contents/MacOS/AwALegado
```

脚本需要空闲的 127.0.0.1:18955。它创建一次性 SQLite 数据库、账号和密钥，导入两本 TXT，测试错误密钥、正常登录、搜索、刷新、章节跳转、滚动和回读，再从服务器独立确认进度。结束时关闭服务并清理临时库。测试日志和截图位于 `artifacts/check`。

## 项目结构与后续平台

| 模块 | 职责 |
| --- | --- |
| Core | .NET 10 类库。HttpClient、System.Text.Json 源生成、请求取消、进度写入和内置试读数据 |
| Reader | DotKt 与 kAwA。连接表单、书架、目录、阅读排版和交互。无桌面宿主依赖 |
| Host | Kotlin 桌面窗口、渲染和交互自测。使用 kAwA.Hosting |
| Desktop | NativeAOT 可识别的 C# 主入口、发布设置和 macOS 应用信息 |
| Tests | 协议与进度测试，以及真实 Ktor 后端回归脚本 |

已实测 Apple Silicon macOS 15.4。Windows 和 Linux 可从现有 Desktop 项目在对应系统试编译 `dotnet publish Desktop -c Release -r win-x64` 或 `dotnet publish Desktop -c Release -r linux-x64`，尚无验证过的安装包。iOS 和 Android 需要分别接入移动宿主、生命周期、触屏窄屏布局及签名工具链，能够复用 Core 和 Reader 中的协议及视图逻辑，当前没有移动端构建。

DotKt.Sdk 0.9.37、kAwA 0.1.0-preview.1 和 AwAUI 0.3.8 一起验证。DotKt 标准库在原生发布时仍有 IL2104、IL3053 分析警告。已将通用比较器的排序移至强类型 .NET 方法。更新工具链时请重新运行原生交互及真实后端测试。依赖许可证在 licenses 目录。
