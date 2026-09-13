# LoverConnect 源码核对记录

> **核对日期：** 2026-09-05　**更新日期：** 2026-09-11
> **关联文档：** [M8 与 MCP 功能扩展方案](M8与MCP功能扩展方案.md)
> **2026-09-06 决策更新：** 当前项目不安装、不依赖 LoverConnect。该仓库只作为手机能力需求参考；选中的能力使用 Android 公共 API 独立实现，不复制其源码。
> 范围为源码阅读与 Schedule Plan 接入设计，没有安装、构建或运行 LC。本记录中的接入取舍是建议，运行可靠性仍须真机验证。

## 1. 核对版本

默认分支为 main，当前核对 commit 为 [c7f64209fa3c15a6c2c9b935851c62740a7516d1](https://github.com/LoverConnect/LoverConnect/commit/c7f64209fa3c15a6c2c9b935851c62740a7516d1)，提交时间 2026-08-25。已重新按固定 commit 获取 McpService，并确认与本次 main 内容一致。包名/applicationId 为 `com.lover.connect`，minSdk 26、targetSdk 36。[构建配置](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/build.gradle.kts#L7-L16)

## 2. 连接方式与协议限制

源码 `PORT = 5000`，实际创建 `ServerSocket(PORT)`，没有显式限定 127.0.0.1；因此不能按 README 的访问地址推断只监听回环接口。HTTP 处理没有检查 Authorization、Origin、访问路径或 HTTP 方法，并设置通配 CORS。代码层面存在非回环接口暴露可能；局域网实际可达性还取决于设备、防火墙和网络，未实测。[端口及绑定](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L28-L30)、[请求处理](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L118-L160)

电脑后端请求自己的 127.0.0.1 不会访问手机。建议由 Schedule Plan App 请求手机本机 LC，再经项目现有后端连接传递调用结果。**App 只访问 localhost 并不能收窄 LC 自身监听范围。** 试用前应验证绑定并采取网络隔离，长期采用应要求上游限制回环及完善鉴权；不要将 LC 5000 端口开放到公网。

这里是手写 HTTP/JSON-RPC 服务：initialize 固定返回协议版本 2025-03-26；支持 notifications/initialized、tools/list、tools/call；没有 SDK 的完整协商实现。[分发](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L163-L227)

兼容验证必须覆盖：

- notifications/initialized 返回空字符串，但 HTTP 层仍统一 200 application/json；空请求体返回初始化结果，GET 也没有独立 SSE 处理。
- 请求体只做一次字符读取，按 Content-Length 分配字符数组；HTTP 长度本应按字节计，中文和部分读取可能出错。未实现 chunked 读取。
- 每次响应后关闭 socket；未看到 MCP session、协议版本请求头、Accept 校验或 SSE 流。
- 工具失败经常返回普通中文文本，未设置 isError；未知工具也走普通文本结果。适配层必须识别失败，不可因 HTTP 200 认定执行成功。

以上来自同一[HTTP/JSON-RPC 实现](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L131-L227)与[工具结果封装](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L369-L406)。不能仅因 README 写了 Streamable HTTP 就承诺任意标准客户端即插即用。

## 3. 实际工具与接入取舍

源码注册 17 个工具，而 README 只列出其中 10 个。[完整 schemas](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L228-L360)

| 工具 | 实际参数/行为与建议 |
|---|---|
| get_battery | 无参数；电量、充电状态、温度。首期可用。 |
| get_screen_time | 无参数；UsageStats 日级桶查询，查询范围默认近24小时或重置后的起点；返回总计及前10个 App，不等于只有总时长。首期按需启用，并向用户说明会包含 App 名称。 |
| get_app_timeline | 无参数；近24小时 ACTIVITY_RESUMED 事件，只有时间及 App 名，不是完整前后台时长记录；无分页/条数上限。默认关闭，授权后按需调用并截断输出。 |
| get_steps | 无参数；传感器累计值减服务启动后第一次观测值，未实现按自然日清零。虽标签称今日步数，不能视为可靠日步数，更不能并入 Gadgetbridge 健康统计。 |
| get_weather | 无参数；读取 LC 配置城市，再请求 wttr.in。可选，另有网络依赖。 |
| get_anniversary、save_memory、read_memory | LC 自有配置/本地 JSON。save_memory 需 key/value；read_memory 可选 key，不传返回全部。避免与项目既有纪念日和记忆库双写。 |
| send_notification、reset_screen_time | 前者需 message 并产生通知；后者改变后续统计起点。首期不注册。 |
| set_alarm、cancel_alarm、lock_screen | 前两者需 hour/minute，set_alarm 可选 message；后者无参数且强制锁屏。首期不注册，参数 schema 也未编码小时/分钟上下界。 |
| play_music、get_now_playing | 前者需 query，可选 platform；后者读取媒体状态。首期不注册。 |
| take_screenshot、read_eyes_log | 前者无参数，实际截图后调用视觉模型并可能发通知；后者可选 lines（默认20，schema无上下界）。首期不注册。 |

统计证据：[屏幕与时间线](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L428-L486)、[步数基线](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L105-L112)、[天气](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L544-L583)、[记忆与重置](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L612-L654)。注册时应使用人工维护的允许名单，不能将 tools/list 发现的全部能力直接开放给模型。

## 4. 小L主动循环与权限

确实存在第二套主动模型循环：服务启动调用 startEyesTimer；eyes_enabled 默认 false，默认间隔30分钟；开启后通过无障碍截屏，再将图片和提示词发送到用户配置的视觉 API，记录日记并执行 notify/popup。两种动作实际都调用同一通知方法。[定时器与调用](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L790-L916)、[动作执行](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L995-L1023)

因此 take_screenshot **不是纯截图读取**；它会进入同一模型分析和动作流程。建议 LC 只提供经选择的手机状态，保持小L关闭，主动建议、人格和通知调度继续由 Schedule Plan 统一管理。

LC 声明使用情况访问、活动识别、通知、前台服务、唤醒锁、精确闹钟等权限，并声明通知监听、无障碍和设备管理组件；具体能力取决于系统授权，不能由 Schedule Plan 静默授予。[Manifest](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/AndroidManifest.xml#L5-L98)

后台采用前台通知、PARTIAL_WAKE_LOCK、START_STICKY，并尝试在销毁/任务移除时用闹钟重启；这只是实现手段，不保证锁屏、重启、厂商省电策略下持续可用。[服务生命周期](https://github.com/LoverConnect/LoverConnect/blob/c7f64209fa3c15a6c2c9b935851c62740a7516d1/app/src/main/java/com/lover/connect/McpService.kt#L48-L103)

## 5. 验证边界与许可

尚未验证实际 APK 是否对应该 commit、客户端兼容、中文参数、锁屏/省电下连接、权限撤回后的返回、局域网可达性。接入原型至少应验证初始化与电量读取、屏幕权限缺失、超时断线恢复、工具失败识别、App在线桥接及直连模式各一次完整闭环。

本次仓库树未发现 LICENSE 文件，GitHub [仓库元数据](https://api.github.com/repos/LoverConnect/LoverConnect)的 license 为 null。这仅说明未识别到明确许可证，不能当作自由复制、修改及再分发授权。方案优先采用独立安装后的协议互操作；若要内嵌/分发其代码，应先核实作者授权。
