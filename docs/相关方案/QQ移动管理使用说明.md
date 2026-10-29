# QQ移动管理使用说明

最近维护：2026-10-28 23:48:55（北京时间）。状态：两群760171968/770902593均开放并纳入upgrade v10五项实发范围，新群目标准入v9；原验证群/私聊/全局/features/policy未变。经QQ原生API两次PATCH/回读完成，不扩大App或手机写入验收。11方法桥接已部署，手机仍16:23旧安装版，新状态卡待安装，45后端/22Android及构建签名证据保留。

## 入口与使用

入口：App → Partner → 左上角菜单 → QQ管理。手机先连接原有Tailscale，沿用App已保存的后端密钥；不输入QQ管理Bearer。

1. 点“刷新服务器状态”，分别核对App后端、QQ服务可达性、网关事件连接和QQ账号状态。旧快照会标记并禁写；QQ账号离线不等于管理接口不可用。
2. 选择要管理的会话。“当前会话运行状态”读取该群/私聊的忙闲、回复错误、历史读取错误和记忆维护错误；切换时清空旧结果，晚到结果不覆盖新会话。全局能力影响所有QQ会话，“当前会话”只影响选中对象。
3. 修改后先形成草稿，点“核对并保存此组”，核对字段变化与影响范围，再确认提交。离开或切换会话时会提示未保存草稿。
4. 冲突、超时或回读失败时不自动重试。先刷新，再重新读取涉及的高级设置组；比较服务器值，显式放弃草稿并采用服务器值后，再重新修改确认。

以上分层连接与会话状态卡属于新版；两份QQ后端文件已发布，还需覆盖安装APK才可在手机使用。新App连接旧后端时会提示“服务器尚未部署会话状态接口”，已有有效配置仍可控制；不会把默认私聊状态显示为当前群结果。暂时读不到状态时，先刷新，不通过反复开关功能来诊断。

状态是采集时快照，在线、空闲或没有记录错误均不等于收发已验收。模型空响应/结果格式、额度、网关发送、历史读取、记忆维护分别解释；记忆错误与回复发送结果分别核对。仅显示安全错误码，不展示供应商原文、提示词、聊天或记忆正文。全局暂停/会话启用和暂停提示来自已保存服务器配置，本地草稿不代表已生效。

Windows已实测Clash代理外网与Tailscale私网直连并存，私网维护请求绕过Clash代理。Android同一用户的普通VPN连接仍需切换；Windows共存结论不表示手机能够同时启用两个普通VPN。

## 各组控制范围

| 分组 | 控制内容 | 需要知道的影响 |
|---|---|---|
| 全局能力 | 暂停全部回复、事实候选提取、话题/想法/印象维护、图片与表情识别 | 影响全部QQ会话，无版本号保护 |
| 当前会话 | 名称、准入、暂停、触发历史条数 | 独立目标版本；暂停不删除聊天或记忆 |
| 智能互动 | 总开关、会话范围、会话记忆、人设记忆、群成员关系、自然接话 | 六项功能共用一份全局配置，只对选定范围生效；关系和自然接话仅用于群 |
| 旁观模式 | 关闭、影子预测、概率实发三选一 | 概率与影子互斥；影子命中只记录，不额外调用模型，正常直接呼叫仍走原链路 |
| 触发与预算 | 昵称/关键词、合并等待、续聊窗口、冷却、请求和Token上限 | 参数数值为范围内会话共用；用量及小时/日额度按各会话账本独立累计 |
| 旧自动参与 | 旧群策略开关、关键词、门槛、冷却及预算 | 按需读取；读取会整理过期缓冲，修改可能立即评估已有消息、调用模型或发言；同时改变目标版本 |
| 上下文容量 | 32K、64K、128K、256K选项 | 无版本号保护；仍受实际单次输入/输出预算和供应商能力限制 |
| 参与统计 | 合并窗口、待处理计数和累计预算 | 预算覆盖全部时间，不是今日剩余额度；不展示聊天正文或候选作者 |

需要停止发言时使用全局`replyPaused=true`或目标`paused=true`。关闭智能互动或移除范围可能恢复旧自动参与，不能作为暂停回复的方法。

本页不提供QQ扫码、网关切换、服务重启、任意发消息、模型密钥、记忆正文审批或关系人工调分；QQ业务数据与App的计划、健康、伴侣记忆保持独立。

## 接口与保存规则

所有方法位于App后端前缀`/api/v1/qq-admin`，强制正确的`X-API-Key`，不因开发模式缺密钥而放行。成功体为`{code:200,message:"success",data:…}`。

| 方法 | 子路径 | 输入/返回 |
|---|---|---|
| GET | `/capabilities` | 返回schemaVersion、available和安全原因码，不连接QQ服务 |
| GET | `/overview` | 返回分层状态、快照时间、global、targets、upgrade及partial errors；失败部分为null，不伪装为false |
| GET | `/runtime` | 显式private/group conversation；先确认准入目标存在且未移除，再返回`conversation,observedAt,runtime`，runtime仅含gateway.connected/online、busy/globalBusy及三类安全错误 |
| PATCH | `/settings` | 全局四个布尔的变化子集，写后回读；无version |
| PATCH | `/upgrade` | 当前version与enabled/conversations/features/policy变化子集，回读完整配置 |
| PATCH | `/targets/{kind}/{id}` | private/group、5～12位数字ID，当前version与目标变化子集，回读目标 |
| GET/PATCH | `/group-auto` | 显式query conversation，必须为group；PATCH携带config.version，回读配置及目标新版本 |
| GET/PATCH | `/context` | 显式private/group conversation；PATCH只接受四种contextTokens，无version |
| GET | `/participation` | 显式group conversation；返回经过过滤的窗口及全部时间累计预算 |

源码与生产均为11个方法，runtime已通过验证群只读验收。作用域示例仅使用合成值`group:20001`。runtime不回落owner，未知或已移除目标404 NOT_FOUND，上游返回会话失配502 QQ_ADMIN_INVALID_RESPONSE；暂停/禁用目标仍可读，首次访问可能初始化已准入会话存储，不调用模型或发消息。observedAt为采集时间而非错误发生时间。未知/重复query、非法作用域、未知字段、重复JSON键、null、空修改、仅version、非严格布尔/整数或超出范围均拒绝；JSON请求体最多64KiB。版本过期为409，App密钥错误401，QQ凭据或可达性问题503，上游超时504，畸形/超大响应502。

`operationMayHaveApplied=true`表示可能已写入，不能当作回滚。Android只前台明确保存，不进入Room队列或Worker；独立OkHttp客户端关闭重定向和连接重试，并把控制请求体标为一次性，防止503 Retry-After:0隐式重发。设置和容量没有服务端CAS，避免多个管理端同时修改同字段。

源码：[后端路由](../../backend/app/routers/qq_admin.py)、[桥接](../../backend/app/services/qq_admin.py)、[字段模型](../../backend/app/schemas/qq_admin.py)、[页面](../../android/app/src/main/java/com/scheduleplan/ui/screens/qqadmin/QqAdminScreen.kt)、[状态层](../../android/app/src/main/java/com/scheduleplan/ui/screens/qqadmin/QqAdminViewModel.kt)。

## 部署与凭据

源码及`.env.example`默认`QQ_ADMIN_ENABLED=false`。正式后端已设true，`QQ_ADMIN_TOKEN_FILE=/etc/scheduleplan-qq-admin/admin-token`，令牌文件0600、scheduleplan专用，父目录root:scheduleplan 0750。QQ Bearer仅从服务器文件读取，不写APK、客户端URL或日志；轮换时需同步交付App服务文件。

桥接固定访问`http://127.0.0.1:13210`，不继承HTTP代理、不跟随重定向、不透传手机凭据、Host或Origin。没有开放新端口、放宽QQ监听限制、共享业务数据库或增加迁移。

正式部署仅新增三个QQ模块，并在远端main/config中插入注册及两个字段，保留正式原有逻辑。仅App后端重启；原健康/db、新接口认证读取和未知query门禁通过，QQ全局、准入、upgrade v8和策略前后未变，QQ/网关/MySQL未重启。其他尚未部署的后端候选修复及0010未随本功能发布。

私有回退点位于`/var/backups/scheduleplan-qq-admin/20261028-152342`，含原main/config/.env及固定输入，目录0700、文件0600，未做真实回退演练。回退只针对本次代码/配置，不恢复业务数据库或假定QQ开关已还原。

## 安装与验收边界

2026-10-28 16:23:41，PHU110的`com.scheduleplan.review`已通过`adb install -r --user 0`覆盖安装。新旧签名SHA-256一致，首次安装时间保持2026-09-27 18:13:00；未卸载、清数据、读取业务正文或迁移Room。已安装APK哈希与通过构建的候选完全一致：

```text
160921da17c1d657d52d302cad92f93566143e14bccb2efcd3a620be98e89be0
```

APK沿用正式HTTPS地址、BACKEND_ENABLED=true，focusSync/outcome/longitudinal=true，raw/计划创建幂等false。它来自当前工作区，也包含此前未安装的本地Android修复；未逐项复验这些旧修复。

当前重构验证：45项QQ桥接隔离测试、22项Android测试通过，review APK构建成功；覆盖显式群/私聊、认证/准入、错误过滤、会话失配、切换旧响应及旧后端404兼容。新APK路径仍为`android/app/build/outputs/apk/review/app-review.apk`，它已替换本机构建输出，不能据此认为手机已升级；当前构建哈希及本轮文件清单见[dsh-qq实施与使用方案](../../../dsh-qq/docs/方案/App移动端QQ管理页实施方案.md)。

首版服务器实际验证健康/db、认证、capabilities/overview及未知query拒绝，用户安装后确认“页面正常，能读取配置”；该旧证据不覆盖新增runtime。既有35项QQ桥接、9项生产配置候选及14项Android首版证据保留，不与本轮45/22重复计数。新版runtime已完成服务器回读及认证/query门禁验收，手机新版尚未安装，未由代理翻查真实聊天或记忆。

App真实控制写入、暂停恢复闭环、窄屏/大字体/暗色及手机异地专项仍未分别确认。QQ已由SnowLuma接入并确认验证群原生@正常回复；本轮QQ原生API将760171968加入五项实发范围并解除暂停，upgrade v10、该目标v9，两次写入及回读成功；原验证群、私聊、全局、功能组合和policy未变，无服务重启、测试QQ发送或代理直接模型请求。两群可按各会话原额度正常自动调用模型并回复/沉默，新群收发与各项效果不因开关开启就算通过。配置备份`E:\codex-resposity\dsh-qq\.local\second-group-enable-20261028-234552\before.json`。22:59后端两文件部署及代码备份证据保留，不把旧部署“QQ配置未变”理解为当前仍仅验证群开放。手机仍需同签名覆盖安装新APK并读取状态卡。
