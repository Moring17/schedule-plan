# QQ移动管理使用说明

最近维护：2026-10-28（北京时间）。状态：后端桥接已增量部署，日用 review APK 已同签名覆盖安装；用户确认页面正常、能够读取配置。真实控制写入及QQ回复效果尚未验收。

## 入口与使用

入口：App → Partner → 左上角菜单 → QQ管理。手机先连接原有Tailscale，沿用App已保存的后端密钥；不输入QQ管理Bearer。

1. 点“刷新服务器状态”，分别核对App后端、QQ服务可达性和QQ账号状态。旧快照会标记并禁写；QQ账号离线不等于管理接口不可用。
2. 选择要管理的会话。全局能力影响所有QQ会话，“当前会话”只影响选中对象。
3. 修改后先形成草稿，点“核对并保存此组”，核对字段变化与影响范围，再确认提交。离开或切换会话时会提示未保存草稿。
4. 冲突、超时或回读失败时不自动重试。先刷新，再重新读取涉及的高级设置组；比较服务器值，显式放弃草稿并采用服务器值后，再重新修改确认。

Windows已实测Clash代理外网与Tailscale私网直连并存，私网维护请求绕过Clash代理。Android同一用户的普通VPN连接仍需切换；Windows共存结论不表示手机能够同时启用两个普通VPN。

## 各组控制范围

| 分组 | 控制内容 | 需要知道的影响 |
|---|---|---|
| 全局能力 | 暂停全部回复、事实候选提取、话题/想法/印象维护、图片与表情识别 | 影响全部QQ会话，无版本号保护 |
| 当前会话 | 名称、准入、暂停、触发历史条数 | 独立目标版本；暂停不删除聊天或记忆 |
| 智能互动 | 总开关、会话范围、会话记忆、人设记忆、群成员关系、自然接话 | 六项功能共用一份全局配置，只对选定范围生效；关系和自然接话仅用于群 |
| 旁观模式 | 关闭、影子预测、概率实发三选一 | 概率与影子互斥；影子命中只记录，不额外调用模型，正常直接呼叫仍走原链路 |
| 触发与预算 | 昵称/关键词、合并等待、续聊窗口、冷却、请求和Token上限 | 对智能互动范围共享，不是逐群独立预算 |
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
| PATCH | `/settings` | 全局四个布尔的变化子集，写后回读；无version |
| PATCH | `/upgrade` | 当前version与enabled/conversations/features/policy变化子集，回读完整配置 |
| PATCH | `/targets/{kind}/{id}` | private/group、5～12位数字ID，当前version与目标变化子集，回读目标 |
| GET/PATCH | `/group-auto` | 显式query conversation，必须为group；PATCH携带config.version，回读配置及目标新版本 |
| GET/PATCH | `/context` | 显式private/group conversation；PATCH只接受四种contextTokens，无version |
| GET | `/participation` | 显式group conversation；返回经过过滤的窗口及全部时间累计预算 |

共10个方法。作用域示例仅使用合成值`group:20001`。未知/重复query、非法作用域、未知字段、重复JSON键、null、空修改、仅version、非严格布尔/整数或超出范围均拒绝；JSON请求体最多64KiB。版本过期为409，App密钥错误401，QQ凭据或可达性问题503，上游超时504，畸形/超大响应502。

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

新增35项QQ桥接隔离测试与14项Android测试通过；既有9项生产配置候选测试结果另行保留。服务器实际验证健康/db、认证、capabilities/overview及未知query拒绝。用户在本次安装后确认“页面正常，能读取配置”，作为真机页面读取验收证据；未由代理翻查真实聊天或记忆。

真实控制写入、暂停/恢复闭环、QQ实际回复、窄屏/大字体/暗色专项和移动网络/异地复验尚未分别确认；不据页面读取正常扩大验收结论。QQ最近已知仍离线，后续由用户恢复接入后在验证群手动验证。
