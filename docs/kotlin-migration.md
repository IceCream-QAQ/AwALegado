# Kotlin 迁移与 C# 保留决策

本文按实际编译单元记录这次迁移。维护入口、协议或移动端时，可以先查对应文件，再用末尾的复现步骤判断是否还有保留 C# 的必要。

## 结果和边界

基线为 [af060f7](https://github.com/IceCream-QAQ/AwALegado/commit/af060f77646abb580d8df475100b5dbd90e7c562)。主要变更见 [754b628](https://github.com/IceCream-QAQ/AwALegado/commit/754b62868b466e51076558f9ec3edd510e55c46d)，iOS 构建适配见 [ba51f30](https://github.com/IceCream-QAQ/AwALegado/commit/ba51f3002a0317a28c876cc8e0875c88a8a3d711)，Android 生命周期回调迁移见 [eea7096](https://github.com/IceCream-QAQ/AwALegado/commit/eea70965c6a189a5d099d45e350d267f3bb1dc47)。

| 版本 | Kotlin 文件 | Kotlin 行 | C# 文件 | C# 行 | Kotlin 行数占比 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 迁移前 | 13 | 3,734 | 25 | 2,744 | 57.6% |
| 迁移后 | 43 | 6,409 | 4 | 49 | 99.2% |

统计 Git 跟踪的 `.kt` 和 `.cs`，含空行、注释和测试。排除生成代码、第三方文件、构建脚本及配置。项目文件沿用 `.csproj` 后缀，实际编译器看根元素的 `Sdk`。DotKt 把 Kotlin 编译成 .NET 程序集，再由对应平台的 NativeAOT 工具链发布。应用不依赖 JVM。

| 原职责 | 现在的位置 | 保留的行为 |
| --- | --- | --- |
| 数据模型与阅读规则 | [Models](../Models) | 图书排序、章节跳过卷名、进度换算、可空字段、章评段评模型 |
| 网络和会话 | [Core](../Core) | 账号、API Key、后台任务、取消、会话恢复、串行写进度、评论游标、段落编号、试读 |
| 分页和交互 | [Paging](../Paging) | 按真实行高分页、翻页绘制、滚动、点击、音量键、评论面板与滚动交接 |
| 验证和桌面凭据 | [Verification](../Verification) | 原站导航边界、用户授权后的会话读取、Cap 校验、计时器、资源释放和系统安全存储 |
| UI 与宿主配置 | [Reader](../Reader)、[Host](../Host) | kAwA 视图、窗口、菜单、桌面 WebView 注册及离屏回归 |
| Android 平台实现 | [Android Runtime](../Mobile/Android/Runtime) | Gboard、Surface 生命周期、系统返回、音量键、私有偏好和 Android Keystore |
| iOS 平台实现 | [iOS Runtime](../Mobile/iOS/Runtime) | 启动配置、手势、输出音量观察、生命周期、偏好和 Keychain |
| 协议与持久化测试 | [Tests](../Tests) | 模拟 HTTP、错误响应、任务轮询、登录存取、并发写入。真实后端的进程编排继续使用原有 Python 脚本 |

模型独立为 Kotlin 程序集，依赖方向为 `Core → Wire → Models`。Roslyn 读取已编译的模型元数据并生成序列化实现，Kotlin 客户端再使用这些实现。这样不需要复制一套 C# DTO，也没有循环引用。`Reader` 引用 `Core`、`Paging` 和 `Verification`。移动平台库各自引用 `Reader`，避免桌面构建要求 Android 或 Apple 工作负载。

## 迁移时保留的四个 C# 文件

| 文件 | 行数 | 保留的接口 | 主要原因 |
| --- | ---: | --- | --- |
| [Desktop/Program.cs](../Desktop/Program.cs) | 5 | `[STAThread] Main(string[])` | DotKt 0.9.37 的可执行文件在 NativeAOT 入口识别阶段失败，已复现 |
| [Mobile/iOS/Program.cs](../Mobile/iOS/Program.cs) | 6 | `Main(string[])` | 采用与桌面一致的原生入口，并让 Apple SDK 处理应用目标 |
| [Mobile/Android/MainActivity.cs](../Mobile/Android/MainActivity.cs) | 15 | 空的 Activity 子类、清单特性 | Kotlin 注解参数的常量限制与 Android 启动注册 |
| [Wire/Bindings.cs](../Wire/Bindings.cs) | 23 | JSON 上下文、正则源生成声明、定位嵌入资源 | 保留 Roslyn 源生成和现有程序集资源机制 |

### 桌面入口

桌面入口只把参数交给 `awalegado.Launcher.run`。Windows 所需的单线程单元标记放在入口上。WebView 注册、窗口创建、命令行分支和关闭流程全部在 [Host/Main.kt](../Host/Main.kt)。

实测 Kotlin 可以发出 `STAThreadAttribute`，托管入口可以启动。直接用 `DotKt.Sdk/0.9.37` 构建桌面可执行程序时，.NET 10 NativeAOT 链接器报 `No entrypoint module`。本机同时观察到 Kotlin 入口程序集 PE 的 `IMAGE_FILE_DLL` 标记仍在，C# 入口对照样例没有此标记。这里记录现象，未断言该标记是唯一原因。没有通过改写 PE 或关闭裁剪来绕过错误。

**退出条件**　升级 DotKt 后，先通过下文最小复现，再验证 Windows 启动和 WebView、macOS 窗口、两种 Linux AppImage 的启动与原生回归。

### iOS 和 iPadOS

`Program.Main` 只调用 [IosHost.run](../Mobile/iOS/Runtime/IosHost.kt)。参数原样传入，UIKit 视图、边缘手势、Keychain 及音量监听均已迁移。iOS 使用独立的应用工程处理设备清单、图标、设备架构和原生链接。这里沿用了在 macOS 上验证过的入口方案。没有把桌面的实验外推成所有 Apple 目标都不支持 Kotlin 入口的结论。

[首轮 iOS 日志](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52069450114/job/161000648445) 在生成 IPA 前报 `MSB4019`。微软 iOS SDK 26.0.11017 的 `Xamarin.Shared.Sdk.targets` 从 `$(Language)` 派生目标名，试图加载不存在的 `Xamarin.iOS.Kotlin.targets`。可对照 [Apple 工作负载的目标选择逻辑](https://github.com/dotnet/macios/blob/main/dotnet/targets/Xamarin.Shared.Sdk.targets)。

[iOS Runtime 工程](../Mobile/iOS/Runtime/AwALegado.iOS.Runtime.csproj) 保存 DotKt 的 `LanguageTargets`。本地的 [Apple.Language.targets](../Mobile/iOS/Runtime/Apple.Language.targets) 先导入该文件，保留 DotKt 的 Kotlin 编译任务，再让平台构建选中现成的 `Xamarin.iOS.CSharp.targets`。该目标导入公共的 iOS 类库构建规则。此设置只作用于 iOS Runtime 项目，无需改动已安装的 SDK。

**退出条件**　如果 Apple 工作负载可直接处理 Kotlin 语言标识，先去掉兼容导入。要移除 C# 入口，还须验证 Kotlin 可执行程序集能完成 iOS NativeAOT 发布和设备启动。两项可分别解决。

### Android

[MainActivity](../Mobile/Android/MainActivity.cs) 只声明一个带 `Activity` 特性的空子类，保留已发布应用的命名空间、类名和程序集。`SingleTask` 使重新点击图标时能恢复后台任务。`AdjustResize` 和 `ConfigurationChanges` 控制软键盘、旋转、窗口尺寸、字体和系统外观变化时的行为。

直接迁移类上的注解时，下面的最小表达式在 DotKt 0.9.37 中被拒绝，报 `annotation argument must be a compile-time constant`。

```kotlin
@ActivityAttribute(
    ConfigurationChanges = ConfigChanges.Orientation or ConfigChanges.ScreenSize
)
```

Kotlin 要求注解参数为编译期常量。DotKt 可以在方法中对导入的 CLR 标志枚举执行 `or` 运算，但这里未得到注解所需的常量。将实际的七个标志改成魔法数字或在两处手写合并同一条清单记录，会给升级和配置核对带来额外风险。现有 C# 编译器能直接折叠具名标志，保留空子类还让 Android 工作负载继续从应用工程生成原有 Java 对等类和清单。

[ReaderActivity](../Mobile/Android/Runtime/ReaderActivity.kt) 完全由 Kotlin 实现，包含四处系统回调。

| 回调 | 负责的行为 |
| --- | --- |
| `Configure` | 主题、WebView、样式和 Gboard 密码输入处理 |
| `CreateMainView` | 根视图、登录存储、偏好、音量和返回监听 |
| `DispatchKeyEvent` | 方向、按下与释放配对、焦点及长按去重。未消费的事件交还基类 |
| `OnDestroy` | 先解除监听，调用基类销毁方法，再释放对 Surface 的强引用 |

**退出条件**　当 DotKt 能在注解中折叠这组 CLR 枚举，或有等效的单一清单声明方式时，再尝试移除空子类。需要确认 [Android 工作负载](https://learn.microsoft.com/en-us/dotnet/android/building-apps/build-properties) 在 NativeAOT APK 中保留原有启动组件，且从后台恢复、系统返回、旋转、输入法和音量键均正常。此前曾发生 [CS0234 命名冲突](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52064023786/job/160983393303)，验证时必须包含正式应用的资源生成步骤。

### 源生成与嵌入资源

[Wire 工程](../Wire/AwALegado.Wire.csproj) 中仅有以下三个接口。

1. `Wire : JsonSerializerContext` 列出协议根类型。JSON 源生成器在构建时生成类型信息。模型定义、校验、请求和错误映射都由 Kotlin 完成。保留 [System.Text.Json 源生成](https://learn.microsoft.com/en-us/dotnet/standard/serialization/system-text-json/source-generation) 后，测试仍可关闭反射序列化。
2. `InlineMarkup.Tags()` 是 [GeneratedRegex](https://learn.microsoft.com/en-us/dotnet/standard/base-types/regular-expression-source-generators) 所需的分部方法。保留原有表达式、文化无关选项和 1 秒超时。分段、编号、处理图片和换行的逻辑在 [Core/Text.kt](../Core/Text.kt)。改用运行时正则也是备选方案，但会改变已有的源生成路径。
3. `Wire.OpenResource` 通过 `typeof(Wire).Assembly` 定位资源。`ReaderVersion.txt`、`Samples.txt`、Cap 的脚本和 WASM、许可证由该工程嵌入。资源读取和流的释放在 [Core/Resources.kt](../Core/Resources.kt)。本机实验中，DotKt 项目里显式声明的普通 `EmbeddedResource` 未出现在程序集清单中。

**退出条件**　资源可在 DotKt 项目稳定嵌入并由原生包读取后，先移走资源入口。JSON 与正则两项分别需要可供 DotKt 使用的源生成方案，或通过协议兼容、超时和 NativeAOT 测试的替代实现。无需为了移除少量声明而引入动态反射。

### 本地图书和笔记功能新增的原生声明

[Sqlite.cs](../Wire/Sqlite.cs) 是迁移后增加的第五个 C# 文件。它声明 SQLite 的打开、超时、预编译、参数绑定、执行、读取和释放方法，并为 Windows 和 Linux 选择系统库。用 `LibraryImport` 的原因是需要在构建阶段生成 UTF-8 字符串封送与原生调用代码，让 NativeAOT 继续使用各系统自带的 SQLite，Windows 仍能发布单个 EXE。`AllowUnsafeBlocks` 供源生成器生成的封送代码使用。

Kotlin 没有 C# 的 `partial` 方法语法，DotKt 0.9.37 的 Kotlin 编译阶段也不执行 Roslyn 的 `LibraryImportGenerator`。这是所选互操作方式的边界，不能据此断言 Kotlin 无法调用 SQLite。SQL、连接生命周期、数据模型、序列化调度、文件解析、合并与重试均在 Kotlin 中。Android 直接通过 [AndroidLibraryStorage.kt](../Mobile/Android/Runtime/AndroidLibraryStorage.kt) 使用平台的 SQLiteDatabase。新增的 JSON 类型继续在 [Bindings.cs](../Wire/Bindings.cs) 注册，模型仍然只在 Kotlin 中定义。

**退出条件**　若 DotKt 提供等效的 AOT 原生声明与 UTF-8 封送，或有兼容各目标平台且不改变单文件交付的 Kotlin 绑定，可以替换这组声明。替换时需要验证 Windows 系统 SQLite、Linux glibc 与 musl、Apple 平台的原生链接，以及临时数据库的中文和表情往返。

## Kotlin 语言、DotKt 和平台 SDK 各自的约束

本次实验固定使用 [DotKt 0.9.37 对应的源码](https://github.com/tmyt/dotkt/tree/6ed5f06aca8823d487132f63b6a65fe3133c94f0)、Kotlin 前端 2.4.21、kAwA 0.1.0-preview.1、AwAUI 0.3.8。桌面为 .NET SDK 10.0.405，Android 用 11.0.101。下表区分问题归属，工具链升级后需重新验证。

| 归属 | 实际观察 | 处理方式 |
| --- | --- | --- |
| Kotlin 语言 | Kotlin 没有 C# 的 `partial class` 和 `partial method` 语法。扩展函数不能参与另一个编译器生成的分部类合并 | 在 Wire 中保留 Roslyn 需要的声明，其他模型和处理逻辑放在 Kotlin |
| Kotlin 类型系统与 .NET 数据边界 | 非空属性的 setter 可能在执行函数体前就拒绝 JSON 的显式 `null`。仅在 setter 内调用 `orEmpty()` 仍会抛出空引用异常 | 作者、来源、内嵌回复等按真实数据声明可空，在使用处补默认值。数组也按可能含空元素校验 |
| Kotlin 语言与 CLR 互操作 | Kotlin 没有原生的 C# `ref/out` 调用语法，CLR 引用参数还要求存储类型匹配 | [DotKt 的 byref](https://github.com/tmyt/dotkt/blob/main/docs/user/using-dotnet-from-kotlin.md) 足以处理页面录制、矩阵、视觉属性和 Keychain 查询。iOS `SetActive` 要求 `ClrRef<NSError>` 而局部变量为 `NSError?`，改用返回 `NSError?` 的重载 |
| DotKt 0.9.37 产物 | 托管入口存在，但本机 NativeAOT 无法识别入口模块。另有显式嵌入资源未进入清单的问题 | 保留应用入口和资源所属的 SDK 工程，见下方最小复现 |
| DotKt SDK 与 Roslyn | DotKt 的 `CoreCompile` 由 Kotlin 编译链接管。给该项目添加 `.cs` 或声明生成特性不能替代 Roslyn 的分部类型生成 | `Models` 生成公开 CLR 属性，`Wire` 引用模型，向上层暴露强类型 JSON 元数据 |
| DotKt 标准库与 NativeAOT | 发布仍报告 `DotKt.Stdlib` 的 `IL2104`、`IL3053`。此前的通用 `sortedWith` 路径涉及动态泛型投影 | [图书排序](../Models/Library.kt) 在 Kotlin 中直接调用明确类型参数的 LINQ 重载，保留按书名排序时的文化和大小写规则。保留警告并跑原生测试 |
| 平台工具链 | iOS 的语言目标选择、Android 的清单与 Java 注册由各自工作负载处理 | 入口、构建适配与 Kotlin 平台逻辑分开。只在真实平台打包后才能确认这一层的集成 |

### 迁移时保留的运行约束

- [HTTP 传输](../Core/Protocol.kt) 使用同一套 `HttpClient` 规则。禁止自动重定向和 Cookie，区分匿名、API Key 和 Bearer。后台任务只接受受限的任务标识，后续请求使用 GET 并共享超时。登录失败不会把原始密码或票据回显到界面。
- [异步请求](../Core/Async.kt) 用 Kotlin `suspend` 和 [.NET await 桥接](https://github.com/tmyt/dotkt/blob/main/docs/coroutine-abi.md)。从 CLR 线程池启动，回到 UI 队列后再次检查取消状态。摘要、评论详情和阅读请求分别持有取消源。进度使用独立的 [ProgressWriter](../Core/Session.kt)，等待前一笔写入完成后再发送下一笔，退出时可提前结束防抖等待。
- [登录记录](../Core/LoginStore.kt) 沿用 `AwALegado.OpenAPI.v1`，按连接逐对保存地址与凭据，兼容旧版单条 API Key 和带 `jwt:` 前缀的会话。Android 保留原密钥别名、密文格式和免备份目录。iOS 保留服务名、账户名和访问级别。读取、写入、删除都有结果核验。
- [分页](../Paging/PageLayout.kt) 根据实际行高裁切，评论编号在清理标记前计算。手势结束、组件销毁或模式切换时关闭帧订阅。移动端切换前后台时解除不再需要的事件和音量观察。
- [网页登录](../Verification/SiteLoginView.kt) 保留源站与路径限制。只有明确点击连接书架时才确认当前网页会话，并在读取后检查页面代次。Cap 的脚本、WASM 和内容安全策略仍来自同一套资源。

## 最小复现和升级验证

在仓库下的临时目录使用项目原有的 `NuGet.Config`、`global.json` 和 JDK 21，创建以下两个文件，并放入任意非空的 `probe.txt`。

`Min.csproj`

```xml
<Project Sdk="DotKt.Sdk/0.9.37">
  <PropertyGroup>
    <TargetFramework>net10.0</TargetFramework>
    <OutputType>Exe</OutputType>
  </PropertyGroup>
  <ItemGroup>
    <EmbeddedResource Include="probe.txt" LogicalName="probe.txt" />
  </ItemGroup>
</Project>
```

`Program.kt`

```kotlin
import System.Reflection.Assembly

@System.STAThreadAttribute
fun main(args: Array<String>) {
    val assembly = Assembly.GetExecutingAssembly()
    println("entry=" + assembly.EntryPoint?.Name)
    println("resources=" + assembly.GetManifestResourceNames().joinToString())
}
```

在 Apple Silicon 上运行以下命令。

```sh
dotnet run -c Release
dotnet publish -c Release -r osx-arm64 -p:PublishAot=true
```

本次托管运行输出 `entry=Main` 和空的 `resources=`。原生发布进入 `Generating native code` 后报 `No entrypoint module`。工程不依赖 AwAUI、kAwA 或 AwALegado，适合在升级 DotKt 时复测。若新版本能输出 `resources=probe.txt`，且原生文件可启动，分别重新评估对应的保留项。

## 回归方法

在仓库根目录按 [构建说明](build.md) 准备环境。桌面项目使用 JDK 21，运行真实服务前将 Java 切换到对应服务所需的 JDK 25。

```sh
dotnet restore AwALegado.slnx -r osx-arm64 --locked-mode -p:Configuration=Release
dotnet run --project Tests -c Release --no-restore
./scripts/macos.sh --locked-mode
python3 Tests/verify-live.py /path/to/legado-web.jar Desktop/bin/Release/net10.0/osx-arm64/native/AwALegado
python3 Tests/verify-live.py /path/to/legado-web.jar Desktop/bin/Release/net10.0/osx-arm64/native/AwALegado --size 390 844
```

CI 使用 [NativeAOT packages](../.github/workflows/native.yml)。变更移动库时，分别验证 `python3 scripts/build.py android-arm64` 和 `python3 scripts/build.py ios-arm64`，不能只构建桌面解决方案。查看 C# 保留项和行数可运行以下命令。

```sh
git ls-files '*.cs'
git ls-files -z '*.cs' | xargs -0 wc -l
git ls-files -z '*.kt' | xargs -0 wc -l
```

## 已验证范围

- [第一阶段](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52069450114) 发现 iOS SDK 的语言目标选择问题。[兼容性修正后的构建](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52070014795) 在 Windows x64、Linux x64、Linux arm64、macOS arm64、Android arm64 和 iOS arm64 上全部通过。
- 本机从 `754b628` 导出干净源码，按锁文件运行 macOS arm64 NativeAOT 构建。通过协议与存储测试、桌面及手机和平板宽度的阅读测试、DMG 校验与只读挂载核对。使用临时 Legado Web 分别在桌面和 390 × 844 窗口验证账号和 API Key、保存与恢复、评论和进度回读。
- 迁移分页层后，29 张托管离屏图像均与基线一致。全部共享逻辑合并后，28 张逐字节一致。剩下的豆绿阅读页差异只在 4 像素宽的滚动条区域，正文和阅读位置一致。
- 对第一阶段构建的正式 APK 核对 SHA-256 和调试签名，在独立 Android 14 arm64 模拟器中试读、查看段评、系统返回、使用音量键双向翻页。设置暖纸、仿真和音量键后强制停止，再次启动仍保留选项。用临时后端账号验证勾选记住登录后冷启动恢复书架，断开后冷启动回到登录页。
- [最终代码 eea7096 的完整构建](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52071731354) 六项均成功。已核对七个产物对应的源码提交，包括 Windows EXE、两个 Linux AppImage、macOS DMG 与 APP.TAR、Android APK 和 iOS / iPadOS IPA。后续纯文档提交由工作流的路径过滤规则跳过。
- [最终 Android 任务](https://github.com/IceCream-QAQ/AwALegado/actions/runs/52071731354/job/161007893186) 产出的 APK 已核对 GitHub 摘要、调试证书、arm64 架构和原启动组件名。将生命周期移入 Kotlin 基类后，再次在独立模拟器中实测冷启动、试读、段评、返回书架、音量键双向翻页、阅读偏好持久化、临时账号登录和进程退出后恢复书架。APK 的 SHA-256 为 `5c34c6ba4795f90a135e6198cdf02a57f96fbc30be1c53f8afffc34d73795210`，仅对应这次运行。
- IPA 是未签名设备包。构建通过只能说明打包及结构校验成功，未覆盖 Apple 真机 Keychain、音量观察和边缘手势。此次未对外部站点执行真实人机验证。Android 模拟器只覆盖一个系统版本，不能代表所有厂商输入法和生命周期行为。
