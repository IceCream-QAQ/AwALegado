# AwALegado

用 Kotlin 和 [kAwA](https://github.com/IceCream-QAQ/kAwA) 写的文字阅读器。可以离线导入图书，也可以连接 [kukume/legado-web](https://github.com/kukume/legado-web) 的账号接口或 OpenAPI v1。桌面和移动端共用 Reader，使用 [DotKt](https://github.com/tmyt/dotkt) 编译并通过 .NET NativeAOT 发布。

## 本地书架

登录页点「本地书架」即可离线使用。已连接 Legado Web 时，点书架工具栏的书本图标切到本地，退出本地书架可回到原来的连接。

- 点「导入」，用系统文件选择器打开 TXT、EPUB 或 Markdown。导入后保留应用内副本，原文件可以移走。本地书籍、进度和批注不上传到 Legado Web。
- TXT 支持 UTF-8、带字节顺序标记的 UTF-16，以及按 GB18030 回退解码。按常见章节标题分章。Markdown 按纯文本显示，并识别标题。无标题或超长的章节会分段加载。
- EPUB 按书中指定的阅读顺序提取文字，读取书名和作者。适用于未加密的文字书，不还原原书的 CSS、插图和固定版式。
- 相同文件改名后再次导入会保留原书和阅读位置。点「管理」可移除应用内副本和进度。书签、划线和笔记保留，再次导入内容完全相同的文件即可找回。

## 书签、划线和笔记

阅读时点工具栏的书签图标，可在当前位置添加书签或写笔记。鼠标拖选或触屏长按选择正文后，底部会出现「划线」「笔记」「书签」。可以选择同一章的多段文字，在笔记编辑器里更换颜色。每条摘录和笔记各限 2000 个 UTF-16 代码单元。

在「书签与笔记」中按类型筛选，点「定位」回到原文，点铅笔修改笔记或颜色。删除需要再次确认。划线会用摘录内容核对位置，正文发生变化时尝试在原位置附近重新定位。

连接 Legado Web 后，应用会在后台分批读取全书架的书签和划线。阅读中的书优先同步。添加、编辑、删除先写入本机，断网后保留待同步操作。可在面板点刷新重试。两端都改了同一条笔记时，本地改动会保留成冲突副本，确认后可编辑保存或删除。

账号和网页登录使用网页接口。API Key 同步需要服务器包含 [legado-web PR #6](https://github.com/kukume/legado-web/pull/6)。旧版缺少接口时仍可本地使用。不同站点、账号和密钥隔离缓存。更换 API Key 后会从服务器重新拉取，请先用旧密钥完成未同步的改动。详见[数据保存和同步](docs/annotations.md)。

## 下载与构建

在 [GitHub Releases](https://github.com/IceCream-QAQ/AwALegado/releases) 下载版本安装包、更新日志和 `SHA256SUMS`。开发版可在 [GitHub Actions](https://github.com/IceCream-QAQ/AwALegado/actions/workflows/native.yml) 的成功运行记录中按平台下载。推送新版本标签会自动发版，详见[标签发版](docs/build.md#标签发版)。

| 平台 | 文件 | 使用说明 |
| --- | --- | --- |
| Windows amd64 | `AwALegado-windows-amd64.exe` | 单个 EXE，网页登录使用系统 WebView2 |
| Linux glibc | `AwALegado-linux-{amd64,aarch64}-{glibc228,glibc234,glibc239}` | 每档均提供 AppImage 和 RPM。DEB 只提供 glibc228。详见 [Linux 选包与安装](docs/build.md#linux-运行环境) |
| Linux musl | `AwALegado-linux-amd64-musl.AppImage`、`AwALegado-linux-aarch64-musl.AppImage` | Alpine 等 musl 系统，使用系统图形库 |
| macOS arm64 | `AwALegado-macos-arm64.dmg`、`AwALegado-macos-arm64.app.tar` | 两种格式包含相同的未签名应用，运行前需要本地签名 |
| Android arm64 | `AwALegado-android-arm64-release.apk` | 正式版和预发布版使用同一张发布证书。开发构建提供 `-debug.apk`。NativeAOT 仍属[实验性功能](https://learn.microsoft.com/dotnet/android/messages/xa1040) |
| iOS / iPadOS arm64 | `AwALegado-ios-arm64-unsigned.ipa` | iPhone 与 iPad 通用的未签名真机包，需自行签名及配置描述文件后安装 |

首次发布标签前需要配置 [Android 发布签名](docs/build.md#android-发布签名)。日常构建无需发布密钥，其他平台的签名方式保持不变。详见[构建和平台说明](docs/build.md)。

## 检查更新

Windows、macOS、Android 和 Linux 会在启动或回到前台时检查 [GitHub 最新正式版](https://github.com/IceCream-QAQ/AwALegado/releases/latest)，自动检查间隔为 24 小时。也可以在登录页下方或书架侧栏点「检查更新」。检查使用独立的匿名请求，不附带 Legado Web 的登录凭据。阅读正文和网页登录期间不弹出公告。iOS 和 iPadOS 不检查更新，也不显示入口。

同一提交可以从开发构建直接发布为 RC 和正式版，包内显示的版本可能早于发布标签。应用通过提交 SHA 识别同一份构建，再用构建号比较新旧，同一提交不重复提示安装。旧版公告没有构建标记时，沿用版本号比较。

更新公告显示 Release 正文。点「查看发布页」会在系统浏览器中打开该版本。「暂不更新」关闭本次提示。「忽略此版本」只停止对该版本的自动提醒，手动检查仍可查看，后续新版本也会照常提示。

| 平台 | 点「立即更新」后的操作 |
| --- | --- |
| Windows amd64 | 下载单文件 EXE 到用户目录下的 `Downloads` |
| macOS arm64 | 下载 DMG 到用户目录下的 `Downloads` |
| Android arm64 | 下载正式签名 APK。Android 10 及以上保存到系统下载目录，较早版本通过系统文件选择器指定保存位置 |
| Linux | 只提示更新，不显示「立即更新」。请在发布页选择对应架构、系统库和包格式 |

下载前会核对安装包名称和地址，下载后验证文件大小与 Release 提供的 SHA-256。校验失败会清理临时文件。下载完成后点「查看下载」即可手动安装或替换，应用不会自动运行安装包。缺少匹配的附件或校验信息时，可通过「查看发布页」获取版本详情。

## 0.5.1 系统返回

Android 的系统返回键和返回手势、桌面 Esc、鼠标后退键、⌘[ 和 Alt+← 共用一套返回逻辑。iOS / iPadOS 从屏幕左侧边缘向右滑动时，优先收起整个评论面板，其他页面沿用相同的返回逻辑。输入框中的 Alt+← 保留给文字编辑。

- 阅读时先退出当前层。返回键先收起最近展开的回复，再关闭评论面板。目录有搜索词时先清空搜索，固定侧栏不会单独占用一次返回。
- 从正文返回书架会等待进度保存。重复按返回不会跳过保存，失败后可选择重试或直接返回。
- 书架上可关闭资料库、取消加载、退出搜索、回到第一页或全部图书。试读书架可以退回登录页。Android 在已连接的书架首页和登录首页退到后台，保留当前连接。
- 登录时可取消正在进行的请求或人机验证、收起 API Key 说明、退出密码输入步骤。原站网页有可用历史时优先在网页内返回，工具栏返回键可直接离开网页。

## 自适应布局

在 macOS 上拖动窗口边缘即可体验，最小内容区为 320 × 320。布局按扣除系统安全区后的可用宽高计算，横屏、分屏或恢复大窗口时自动重排。

通过 PlayCover 运行 iPad 版时，请在 AwALegado 的「图像设置」里将分辨率选为「Resizable」（可调整大小），宽高比选「Free」（自由），然后重新打开应用。若选择「自动（基于显示器分辨率）」，应用可能收到大于窗口的画布，导致右侧插图和底部按钮被裁切。

| 区域 | 窄屏 | 空间增加后 |
| --- | --- | --- |
| 登录 | 单栏表单可滚动，输入框聚焦时保持可见 | 高屏增加书页插图，宽屏将插图移到右侧 |
| 书架 | 左上角打开资料库，可筛选、切换外观或断开连接。点右上角切换网格和列表 | 搜索框移入工具栏，资料库可常驻。网格按剩余空间显示 2 至 10 列 |
| 阅读 | 顶部列表图标打开目录，点 Aa 调整字号、字体和深浅色。底部可翻章 | 目录和评论可停靠两侧。正文居中，限制行宽 |
| 评论 | 段评、章评和回复从底部展开，下拉或点遮罩收起 | 触屏平板保留底部面板。桌面宽窗口可停靠在右侧，宽度达到 1280 且高度达到 510 时，目录、正文和评论可同时显示 |

| 手机书架 | 手机阅读 | 段评 |
| --- | --- | --- |
| ![手机书架](docs/phone-shelf.png) | ![手机阅读](docs/phone-reading.png) | ![手机段评](docs/phone-comments.png) |

![宽屏阅读与评论](docs/wide-reviews.png)

## 阅读设置与翻页

在正文页点右上角 **Aa**，桌面宽窗口点工具栏的齿轮。设置保存在本机。

宽屏下的章节目录栏默认展开。手动收起或展开后，重新打开图书、换书和重启应用都会沿用上次的选择。查找章节时临时打开目录、窄屏下打开或关闭浮动目录，都不会改变这个偏好。

**手机阅读时锁定竖屏** 在 iPhone 和 Android 上默认开启。进入正文时，如果全屏短边小于 600 个逻辑单位（Android 的 dp、iOS 的 pt），且长边至少为短边的 1.6 倍，应用会向系统请求正向竖屏。关闭开关或返回书架即解除请求，登录页和书架跟随系统方向。切换横竖屏不改变判定，键盘和安全区也不参与计算。

Android 分屏、折叠屏展开后的宽屏、iPad 和桌面窗口继续自适应。折叠后回到符合条件的外屏时，正文会按已保存的偏好重新申请竖屏。系统拒绝方向请求时仍按实际窗口排版。

**正文背景** 提供纯白、暖纸、豆绿、浅蓝、雾灰和夜间六套配色。每套都有对应的正文和评论字色，点击色块立即生效，阅读位置保持不变。配色参考 [legado-web 的阅读主题](https://github.com/kukume/legado-web/blob/596d5e877514bf453ca7dcd0ad2a9c865b62d786/web/src/stores/reader.ts#L49-L56)。

默认「跟随外观」以应用的明暗模式切换纯白和夜间。手动选择色块后只改变阅读页，点太阳或月亮可在最近使用的浅色和深色背景之间切换。点「跟随外观」可恢复自动切换。

**翻页方式** 切换时按当前阅读位置重新排版。

| 方式 | 操作与效果 |
| --- | --- |
| 仿真 | 横向拖动书页，纸背和折痕随手指移动。短距离拖回可以取消 |
| 左右 | 横滑揭开下一页，反向滑动将上一页盖回来 |
| 上下（默认） | 连续滚动，向上接上一章，向下接下一章 |
| 平移 | 横滑时相邻两页一起移动 |

- **点击屏幕翻页**默认开启。点击正文左侧 35% 回到上一页，右侧 35% 前进一页。中间区域、段评按钮和文字选择保留原有操作。关闭后仍能滑动翻页。
- **音量键翻页**默认关闭。开启后，音量加翻到上一页，音量减翻到下一页。Android 在正文阅读时接管按键。iOS 监听系统输出音量变化，系统音量仍会改变，到达上限或下限后继续按同方向无法翻页，其他来源的音量变化也可能触发翻页。
- 键盘 `Page Up`、`Page Down` 在四种方式下均可翻页。左右方向键在上下模式中切章，在其余模式中翻页。底部的左右按钮始终用于翻章。

**旋转与窗口缩放** 切换横竖屏、展开折叠屏或调整窗口大小时，阅读器会记住顶部第一行完整正文的行首字符。重新换行后，上下滚动模式尽量保留这个字符所在行距顶部的距离，其他三种模式用这一行作为新页的开头。连续调整窗口时会沿用同一个字符，直到继续滚动或翻页。没有完整正文行时沿用章内进度，跨设备同步格式保持不变。

## 封面和头像

书架网格与列表优先显示 Legado Web 的自定义封面（`customCoverUrl`）。未设置或加载失败时使用书源封面（`coverUrl`），两者都不可用时显示本地绘制的书名封面。段评、章评、回复预览和展开的二级回复使用作者头像（`avatar`），缺失或加载失败时显示昵称首字。

- 账号或网页登录通过当前服务器的图片代理加载，支持书源设置的请求头和服务器导入的本地图书封面。
- API Key 登录可以显示可公开访问的 HTTP(S) 图片和内嵌图片。外部请求不带 API Key、账号令牌、Cookie 或客户端标识。OpenAPI 暂未提供图片代理，依赖书源专用鉴权、解密或服务器本地封面接口的图片可能无法显示。
- 图片接近可见区域时才会加载。封面缩略图最长边为 576 像素，头像为 96 像素。同一评论列表中相同地址的头像共享加载结果。每个会话最多在内存中缓存 8 MiB 的编码数据，磁盘缓存按服务器、账号或 API Key 隔离，合计最多 64 MiB、1024 个文件，7 天过期。图片地址变化后重新取图。

## 连续阅读

在「上下」模式中，从章首继续向上滚可以读到上一章末尾，滚过「本章完」可以继续读下一章。从目录、书签或上次进度直接打开中间章节后也可以双向滚动。

![连续阅读](docs/continuous.png)

- 正文区最多保留上一章、当前章和下一章。切章后释放范围外的正文、评论和媒体资源，并补齐另一侧的相邻章节。目录和本地书籍文件不受影响。
- 两侧独立预加载，跳过卷名。相邻章节加载失败时仍可阅读当前章，在对应的章首或章末点「重试」即可。最后一章显示「已是最后一章」。
- 预加载不改变进度。跨过视口上方的阅读位置时，目录高亮、底栏和进度一起切换。增删上方的正文时，阅读器会补偿高度变化，保持正在阅读的内容在原位。

## 登录与评论

修复了 HTTPS 登录页在首屏加载后变白的问题。加载状态变化时保留同一个网页视图，HTTP 连接的安全提示改在地址下方常驻。

初次启动默认检测登录方式，已有的 API Key 可继续使用。桌面应用运行时无需额外安装 Java、Node.js 或 .NET。

| 方式 | 操作 | 能力 |
| --- | --- | --- |
| 账号登录 | 输入服务地址，点「继续」。检测到 Cap 会打开原站登录页，其他情况下显示原生账号密码表单 | 书架、阅读进度、支持评论的书源 |
| 网页登录 | 直接打开站点登录页。完成登录并看到书架后，点右上角「连接书架」 | 与账号登录相同 |
| API Key | 在 Legado Web 的「我的 → API Key」创建密钥，切到「API Key」输入密钥 | 书架、阅读和进度，支持新版 OpenAPI 的服务器还可读取评论和同步批注 |
| 试读 | 点「打开试读书架」，打开《湖心邮局》 | 六篇离线短作，第一本包含本地示例评论，退出试读后重置进度 |

服务地址填写网页版根地址，例如 `http://localhost:8955`，反向代理需保留子路径。也接受原来的 `/openapi/v1` 后缀。公网请用 HTTPS，明文 HTTP 不会加密密码和凭据。应用不会自动跟随重定向发送登录信息。

**启用 Cap 的站点**　请确认顶部显示的是你的 Legado Web 服务地址。在应用内的原站网页中完成验证和登录，看到网页版书架后点右上角「连接书架」。这一步只会使用当前应用内网页、同一服务下的登录状态。应用通过 `/api/auth/me` 确认会话后加载原生书架。返回登录页时关闭网页视图。Android 系统 WebView 可能保留站点登录信息。不会读取 Safari 或其他浏览器的会话。

如果部署只有 API、没有网页前端，可从网页工具栏点「改用内置登录」。内置组件遇到 `instr_timeout` 表示浏览器检查超时，此时还没到登录验票阶段。请使用「网页登录」。在反向代理中应填写最终的公开服务入口，跨站单点登录和依赖代理额外 Cookie 的部署可能无法接续会话。

### 0.5.2 记住登录

保存登录默认关闭。登录前勾选「记住登录状态」或「记住 API Key」。账号和网页登录保存服务器地址与 JWT，下次启动用 `/api/auth/me` 验证会话。API Key 模式保存服务器地址与密钥，用书架接口验证。应用不保存密码或验证码。试读不会覆盖已保存的连接。

| 平台 | 本机保存方式 |
| --- | --- |
| Android | Android Keystore 管理应用密钥，用 AES-GCM 加密整个连接记录，密文放在应用私有的免备份目录 |
| iOS / iPadOS | 系统钥匙串，仅在本机解锁时可访问，不随备份迁移到其他设备 |
| macOS | 系统钥匙串 |
| Windows | Windows 凭据管理器 |
| Linux | AwAUI 用户配置目录下的 `secrets.json`，权限为 `0600`，文件内容未加密。共享系统账号时请勿勾选 |

所有方式共用一个连接。点「断开连接」或「忘记连接」删除本机记录，服务器上的 API Key 仍然有效。暂时断网时保留记录，服务器明确拒绝已保存的凭据时清除记录并提示重新登录。网页自身存储的 Cookie 与应用保存的登录相互独立。

旧版 Android 和 iOS 没有写入持久记录，升级后需要重新登录并勾选一次。Android 从调试签名包切换到发布签名包时，通常需要卸载旧包。请先确认阅读进度已同步，卸载会清除本地登录状态和设置。后续同签名的新版本可直接覆盖安装。

![登录页](docs/connect.png)

![网页登录入口](docs/web.png)

### 阅读评论

打开有评论规则的文字书，点击标题旁的章评、段落旁的数字或章末的入口。评论面板可切换章评、章末评论和作家说评论。点「展开 N 条回复」即可在原评论下方阅读回复。多条评论可同时展开，分别加载更多回复或重试。点「收起回复」可折叠该条，再展开时保留已加载的内容。切换评论区或关闭面板时清除展开状态。

正文区域宽度小于 540 个逻辑像素时，段评图标和数量跟在段落末尾，行尾空间不足时一起换行。宽度达到 540 时，段评入口在正文右侧独立对齐。

手机和平板上，拖动顶部横条可以随时向下收起评论。直接下拉列表时，先滚回列表顶部，再下拉可关闭。轻拉后松手会回弹。点面板外、点关闭按钮、在面板内右滑，或从 iOS 屏幕左缘向右滑动，都能直接回到原来的正文位置。

段评、章评和回复可显示书源提供的配图、文中图片和表情。点配图可放大，再点图片或使用系统返回键即可回到原来的评论。加载失败时可点「重试」。为控制内存占用，客户端只加载可见评论及上下各一屏的图片，单张上限为 8 MiB 和 1200 万像素。动图显示首帧。远程图片代理需要账号或网页登录，API Key 模式可以显示内嵌图片。

只有书籍详情返回 `hasReview` 才请求评论，实际内容由书源提供。API Key 读取评论需要服务器包含 [legado-web PR #4](https://github.com/kukume/legado-web/pull/4)。本地导入和不支持评论的书源不显示评论入口。服务端当前只提供评论读取接口，可查看点赞数，不能发评、发回复或点赞。

### 评论语音

段评、章评和楼中楼回复带有 `audioUrl` 时，点「语音」播放，再点可暂停和继续。播放时显示进度和时长。打开回复列表会保留预览中正在播放的语音。切换语音、收起正在播放的回复、关闭评论、退出阅读或进入后台都会停止对应播放。加载时可取消，失败后可以点按重试。

点按后才从音频地址下载，单条上限 12 MiB，下载超时 25 秒。只接受 HTTP 和 HTTPS 短音频直链，请求不附加 Legado Web 的账号凭据或 Cookie。需要站点登录态的音频、播放列表和系统缺少解码器的格式可能无法播放。各平台的音频后端见[构建说明](docs/build.md#评论语音播放)。

语音诊断默认关闭。启动时设置环境变量 `AWALEGADO_VOICE_DIAGNOSTICS=1`，可在标准错误输出中查看以 `[Voice]` 开头的事件。每次下载使用独立随机编号，记录请求耗时、HTTP 状态、重定向前后的地址是否一致、音频格式及播放器状态。不会记录域名、路径、查询参数值、Cookie 内容、响应正文或评论内容。最多跟随三次跳转，拒绝从 HTTPS 降级到 HTTP。

![阅读段落评论](docs/comments.png)

![章评和回复](docs/replies.png)

## 界面

窗口和菜单参考 [Apple 为 macOS 设计的指南](https://developer.apple.com/design/human-interface-guidelines/designing-for-macos) 及[工具栏指南](https://developer.apple.com/design/human-interface-guidelines/toolbars)。控件参考 [shadcn/ui Nova](https://ui.shadcn.com/docs/changelog/2025-12-shadcn-create) 的紧凑间距和 [Neutral 主题](https://ui.shadcn.com/docs/theming)。窗口与菜单栏接入 macOS，页面控件由 kAwA 和 AwAUI 绘制。

- 外观默认跟随系统。连接页左上区域、书架侧栏底部和菜单栏的「显示 → 外观」可切换浅色、深色或跟随系统。阅读工具栏的月亮或太阳会切换整个应用的外观。
- 账号登录先确认地址，按回车进入相应表单。焦点框包住整行，在密钥显示或清除按钮上改用底色提示键盘位置。
- 资料库可以按全部、正在阅读、未读筛选。网格会随窗口和侧栏宽度变化。
- macOS 菜单栏提供「文件」「编辑」「显示」以及随页面切换的「书架」或「阅读」。可从菜单查询相应的键盘快捷键。

| 快捷键 | 作用 |
| --- | --- |
| ⌘F | 书架中查找图书，阅读时打开目录并查找章节 |
| ⌃⌘S | 显示或隐藏资料库侧栏或章节目录 |
| ⌘1 / ⌘2 | 网格视图 / 列表视图 |
| ⌘R | 刷新书架 |
| ⌘= / ⌘− / ⌘0 | 放大、缩小、恢复默认字号 |
| ← / → | 上一章 / 下一章 |
| Esc / ⌘[ / Alt+← | 按当前页面逐层返回 |

![深色书架](docs/dark-shelf.png)

![试读书架](docs/shelf.png)

## 阅读

- 书架支持书名或作者检索、网格和列表、最近阅读和书名排序，每页最多 36 本。
- 打开书籍时重新获取最新进度和目录。目录可搜索，每页最多 50 项，翻章会跳过卷名。
- 使用滚轮或触控板阅读。Esc 逐层关闭浮窗或返回书架。点击顶部的目录、字号、字体和月亮图标调整排版。
- 实际跨章或手动跳到另一章后立即保存。滚动停下 550 毫秒后保存章内位置。点「书架」会等待保存结束，失败可重试。直接关窗时最多等待 2 秒，无离线写入队列。其他设备的进度可通过刷新书架或重新打开书籍读取。
- 当前处理文字章节。直接导入客户端的本地图书使用书名封面，正文插图显示占位符。未接入 PDF、漫画、音频、视频、书源搜索、整书离线缓存或 SSE 实时跟读。

![阅读页](docs/reading.png)

## 在 macOS 构建

需要 .NET SDK 10.0.405、Python 3.9 或更高版本（含 pip）、JDK 21 和 Xcode Command Line Tools。首次还原使用 NuGet.Config 中的 DotKt 自建源和 NuGet.org。打包时会从 PyPI 获取固定版本的 DMG 工具，安装到本次构建的临时目录。脚本会优先使用 PATH 中的 dotnet，找不到时检查 ~/.dotnet。

```sh
./scripts/macos.sh --locked-mode
```

脚本调用 `python3 scripts/build.py osx-arm64`，运行协议和离屏界面测试后，在 `artifacts/packages/osx-arm64` 生成未签名的 DMG 和 TAR。仓库中的 NuGet 锁文件对应 osx-arm64，其他目标的锁文件写在各项目的 obj 目录。如果本地已通过其他 RID 更新过锁文件，先运行 `dotnet restore AwALegado.slnx -r osx-arm64`。

详见[本版实测记录](docs/verification.md)。开发和快速检查可在工程根目录运行以下命令。

```sh
dotnet run --project Desktop
dotnet run --project Tests
mkdir -p artifacts/check
dotnet run --project Desktop -- --frames artifacts/check/dev
dotnet run --project Desktop -- --frames artifacts/check/phone 390 844
dotnet run --project Desktop -- --frames artifacts/check/landscape 844 390
dotnet run --project Desktop -- --window-check
```

`--frames` 用 AwAUI Headless 生成实际界面截图，并测试搜索、翻章、进度恢复、排版和断开连接。参数为截图文件名前缀，可在后面附加逻辑宽和高。省略宽高时还会在同一窗口中测试触摸、安全区、输入框和跨尺寸切换。打包脚本会依次测试桌面、手机和平板布局。`--window-check` 短暂打开真实桌面窗口并自动关闭。以上检查均不读取个人密钥。

## 真实后端回归

本版对照 [legado-web 596d5e8 的路由](https://github.com/kukume/legado-web/blob/596d5e877514bf453ca7dcd0ad2a9c865b62d786/server/src/main/kotlin/io/legado/web/routes/OpenApiRoutes.kt) 和 [OpenAPI 定义](https://github.com/kukume/legado-web/blob/596d5e877514bf453ca7dcd0ad2a9c865b62d786/server/src/main/resources/openapi/openapi.yaml) 实现。进度沿用 [Legado](https://github.com/LegadoTeam/legado) 的字段名称，章内位置遵循 Web 服务定义的 0 至 10000 比例。账号模式使用 Bearer JWT，开放接口使用 X-API-Key。两者分别发送本次连接的 X-Client-Id。遇到重定向会提示填写最终地址。

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | /api/auth/config | 读取可选的人机验证配置 |
| POST | /api/auth/login | 提交用户名、密码和可选的 captchaToken |
| GET | /api/auth/me | 检查已保存的登录状态 |
| GET | /api/shelf、/api/shelf/{id}、/api/shelf/{id}/chapters | 账号书架、书籍详情、目录 |
| GET | /api/shelf/{id}/content/{index}、/api/jobs/{id} | 正文、带 `background=true` 的后台预取和耗时任务轮询 |
| PUT | /api/shelf/{id}/progress | 同步账号阅读进度 |
| GET | /api/shelf/{id}/review/{index}/summary | 统计和段落数据。正文从 1 计数，标题、章末、作家说分别是 -1、-2、-3 |
| GET | /api/shelf/{id}/review/{index}/detail、/replies | 评论和回复。透传段落数据、页码和游标或评论 ID |
| GET | /api/proxy/image | 书源封面、自定义封面、头像和评论配图。按书籍 ID 使用书源的请求头，登录凭据仅在发给当前服务器的请求头中传递。内嵌的 Base64 图片由客户端解码 |
| GET | /api/shelf/{id}/local/cover | 账号模式下读取服务器导入的本地图书封面 |
| GET | /openapi/v1/shelf | 认证和读取书架 |
| GET | /openapi/v1/books/{id} | 获取书籍、阅读进度和目录 |
| GET | /openapi/v1/books/{id}/content?index=N&saveProgress=false | 读取正文，不让下载动作改变进度 |
| GET | /openapi/v1/books/{id}/review/{index}/summary、/detail、/replies | 评论统计、段评或章评、二级回复，语音地址来自 `audioUrl` |
| PUT | /openapi/v1/books/{id}/progress | 串行写入 index、pos 和 title |

在 legado-web 源码目录用 JDK 25 执行 `sh gradlew :server:buildFatJar`。回到本工程，确认 PATH 中的 java 也是 25，运行以下命令。测试需要 Python 3，仅使用标准库。

```sh
python3 Tests/verify-live.py /path/to/legado-web/server/build/libs/legado-web.jar \
  Desktop/bin/Release/net10.0/osx-arm64/native/AwALegado
```

脚本需要空闲的 127.0.0.1:18955。它创建一次性 SQLite 数据库、账号和密钥，导入一本 TXT、一本带封面的 EPUB 和一个只返回本地测试数据的 JS 书源。仅在临时服务中允许图片代理访问 127.0.0.1，验证两种登录下的封面、头像、搜索、跨章滚动、进度、评论和回复。测试书《十二座桥》含有卷名、不可用章节及损坏的自定义封面，用于检验跳过、重试和图片回退。该脚本只做接口和离屏阅读回归，不会打开网页登录或验证窗口。结束时关闭服务并清理临时库。测试日志和截图位于 `artifacts/check`。在命令末尾加 `--size 390 844` 可验证手机布局，结果位于 `artifacts/check/390x844`。

语音测试使用独立的回环 HTTP 服务返回两秒静音 WAV，检查按需下载、请求头隔离、预览与展开回复之间的播放状态、暂停、重试、切换及后台释放。默认使用可控制播放时间的 AwAUI 测试后端。追加 `--native-audio` 可验证系统音频后端，macOS 下会启动应用主事件循环。

## 项目结构

各模块的职责、保留 C# 的原因、DotKt 和 Kotlin 的限制及复现方法见 [Kotlin 迁移与 C# 保留决策](docs/kotlin-migration.md)。

| 模块 | 职责 |
| --- | --- |
| Models | Kotlin 协议模型、进度换算和章节导航规则 |
| Wire | System.Text.Json 与正则源生成，嵌入资源 |
| Core | Kotlin 协程、HttpClient、登录、评论、请求取消、进度写入和内置试读数据 |
| Reader | DotKt 与 kAwA。账号和 API Key 表单、书架、目录、阅读及评论面板 |
| Paging | 根据正文实际行高分页，处理页面手势、翻页绘制、阅读偏好和移动端音量事件 |
| Verification | AwAUI.WebView 原站会话确认和内置验证组件。由各平台入口注册原生 WebView 后端 |
| Host | Kotlin 桌面窗口、渲染和交互自测。使用 kAwA.Hosting |
| Desktop | NativeAOT 可识别的 C# 主入口、发布设置和 macOS 应用信息 |
| Mobile/Android、Mobile/iOS | 应用入口及各自的 Kotlin Runtime，负责平台生命周期、凭据、手势和按键 |
| Tests | 协议与进度测试，以及真实 Ktor 后端回归脚本 |

验证页使用 [Cap 官方组件](https://capjs.js.org/guide/widget.html) 的交互式验证事件。Verification/vendor 包含与本次 legado-web 锁文件一致的 cap-widget 0.1.69 与 @cap.js/wasm 0.0.8 的原始发布文件，构建无需运行 npm。来源和完整性信息在 Verification/package-lock.json。

DotKt.Sdk 0.9.37、kAwA 0.1.0-preview.1 和 AwAUI 0.3.8 一起验证。DotKt 标准库在原生发布时仍有 IL2104、IL3053 分析警告。书架排序由 Kotlin 直接调用指定了泛型参数的 LINQ 方法。更新工具链时请重新运行原生交互及真实后端测试。依赖许可证在 licenses 目录。
