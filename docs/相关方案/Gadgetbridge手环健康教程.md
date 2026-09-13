# Gadgetbridge 手环健康接入教程（小米 / 红米手表等小米系设备）

> **更新日期：** 2026-09-11
> **文档状态：** 有效（对外操作教程；随 App 手环健康功能与 GB 版本演进维护）
> **关联文档：** [项目计划说明书](项目计划说明书.md)、[健康页完善方案](健康页完善方案.md)、[AI 伴侣融合方案](AI伴侣融合方案.md)

> 目标：让 App 里的 Partner 通过 [Gadgetbridge](https://gadgetbridge.org) 读到你的小米 / 红米手表等小米系设备的健康数据
> （睡眠 / 步数 / 心率 / 血氧 / 压力），注入离线聊天上下文与 `get_health` 工具。
> 数据全程留在手机本地，不上传任何服务器。

---

## 1. 准备：安装两个 App

| App | 来源 | 用途 |
|-----|------|------|
| 小米运动健康（Mi Fitness） | 应用商店 | ①给手表激活/取配对密钥（之后可停用） |
| Gadgetbridge | [F-Droid](https://f-droid.org/packages/nodomain.freeyourgadget.gadgetbridge/) 或 [官方 Releases](https://codeberg.org/Freeyourgadget/Gadgetbridge/releases) | 真正常驻读表数据的开源 App |

> Gadgetbridge（下称 GB）对多数小米系设备（小米 / 红米手表等）的支持等级是 **Mostly supported**（睡眠/步数/心率/血氧/压力都有，个别功能缺失）。具体机型支持情况以 GB 官方机型列表为准。

---

## 2. 从「小米运动健康」取出配对密钥（一次性）

小米 / 红米手表等小米系设备是 Xiaomi protobuf 协议设备，GB 不能像普通蓝牙设备那样直接配，需要手表和小米云协商过的 **auth key**。

> ⚠️ **实测（2026-08，Mi Fitness 3.58.0）**：新版 App 的 **`XiaomiFit.device.log`** 里 key 已被打码/删除
> （`huamiAuthKey=null`、MAC 显示 `XX:XX`）。但 **`XiaomiFit.main.log`（主日志）里仍有明文**：
> 搜 `encryptKey`，在 `WearDeviceManager` 打印的设备 JSON 里能找到
> `"encryptKey": "...32位hex..."` / `"token"` / `"mac"`，字段齐全。
> **导出日志后优先搜 main.log；搜不到再走下面的降级法**（社区验证有效，见
> [Gadgetbridge issue #2991](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/2991)）。

**降级取 key 法（Aurora Store + 旧版小米运动健康）：**

1. 安装 [Aurora Store](https://f-droid.org/packages/com.aurora.store/)（F-Droid，匿名登录即可，不用 Google 账号）。
2. 在 Aurora Store 里搜 **Mi Fitness / 小米运动健康** → 右上角 ⋮ → **手动下载** → 输入版本代码 **`319000`**（约 3.19.x，最后一个把 key 明文写进日志的版本）。也可以从 APKPure 等市场直接下 3.19.x 的 APK。
3. 安装时**允许覆盖**当前版本（数据在小米云端，不会丢），装好后**务必关闭它的自动更新**。
4. 登录**同一个小米账号**，进入设备页让手表连上并同步一次（key 是账号+设备在云端登记的，不用重新配对手表）。
5. 「我的」→「关于本应用」→ **连点 logo 5 次** 导出调试日志，在
   `Android/data/<小米运动健康包名>/files/log/XiaomiFit.device.log` 里搜 `token` 或 `encryptKey`，
   会看到形如 `token=xxxx827xxxx...` 的 **32 位十六进制串**，复制下来（token 和 encryptKey 是同一个值）。
6. MAC 地址：日志里这行也有 `mac=54:2F:04:xx:xx:xx`；打码的话就用 GB 扫描页看到的完整 MAC，或手表 设置→关于 里查看。

> 装回新版 Mi Fitness 没问题（key 不变），只是取 key 的当下需要旧版。
> 备选方法：[mmk.pw/xiaomikey](https://mmk.pw/xiaomikey/) 网页工具（需手表当前未被 Mi Fitness 连接）；[官方取 key 说明](https://gadgetbridge.org/basics/pairing/huami-xiaomi-server/)。

---

## 3. 在 Gadgetbridge 里绑定手表

> ⚠️ **部分较新机型（如 Redmi Watch 6）的支持还没进 GB 正式版**（官方标注 Not yet released，仅 nightly 构建），
> 正式版里扫描「不支持」、手动添加列表没有它都是这个原因。**这类机型必须先装 nightly 版 GB**：
> - 直接下 APK：[nodomain.freeyourgadget.gadgetbridge.nightly_0.93.0-81399721f.apk](https://freeyourgadget.codeberg.page/fdroid/repo/nodomain.freeyourgadget.gadgetbridge.nightly_0.93.0-81399721f.apk)
>   （官方 nightly 仓库 [目录页](https://freeyourgadget.codeberg.page/fdroid/repo/)，取最新即可）
> - 或在 F-Droid 客户端添加官方 nightly 源：
>   `https://freeyourgadget.codeberg.page/fdroid/repo?fingerprint=CD381ECCC465AB324E21BCC335895615E07E70EE11E9FD1DF3C020C5194F00B2`
> nightly 包名带 `.nightly` 后缀，与正式版可共存；本 App 两种包名都兼容（检测/广播均已适配）。

> **扫描列表显示「未知设备 / 不支持」是正常的**：手表还和小米运动健康绑着时，广播里没有
> 机型识别数据，GB 认不出来（但能看到名字和 MAC——把 MAC 记下来）。**不要反复硬扫**，
> 直接走下面的「手动添加」。

1. **让手表脱离 Mi Fitness**：Mi Fitness 强停/停后台（**不要点删除设备**——删除会让手表解绑、已取的 key 作废）。需要时先开定位权限。
2. **手动添加设备**：GB 右上角菜单 → **Debug（调试）** → **Add test device manually（手动添加测试设备）** → 设备类型选对应机型（较新机型如 Redmi Watch 6 仅在 nightly 版可选）→ MAC 填扫描看到的地址（如 `E8:E6:09:1E:EC:03`）→ 添加。
3. **填 key**：回到主界面，点设备卡片 → **Authentication / 认证** 页 → 粘贴第二步拿到的 key → 保存。
4. **连接**：点亮手表屏幕，在 GB 里点连接。首次同步会拉历史数据，耐心等。
5. 连接失败兜底（官方文档给的路子）：手机系统蓝牙里先配对一次该手表；GB 设备设置 → Connection 页 → 强制连接方式为 **Bluetooth Classic**。还不行看第六节的坑表。

> 每次只能有一部手机/App 连手表。日常让 GB 独占连接，Mi Fitness 强停即可（卸载不影响已取出的 key，但**删除设备绑定会让 key 作废**）。

---

## 4. 打通「GB → 本 App」的健康数据通路（一次性）

原理：GB 把它的 SQLite 数据库**自动导出**到一个文件夹，本 App 读同一个文件夹。
（以下为 GB 中文界面实际显示的名称）

1. **GB：开启 Intent API**
   GB **设置 → 开发者选项 → 意图接口（Intent API）**，勾选两项：
   - **允许活动同步触发器**（触发手环同步用）
   - **允许数据库导出**（触发导出用）；顺手把同页的 **数据库导出时广播** 也勾上（导出完成后自动通知本 App 刷新）
   再进 设备特定设置（设备卡片 → 齿轮）→ 开发者设置 → 勾选允许同步 intent（设备级保险丝）。
2. **GB：设置自动导出目录**
   GB **设置 → 自动导出** → **启用自动导出** → **导出位置** 选一个好找的文件夹（例如 `下载/GadgetbridgeSync`），**导出间隔**可设 1-6 小时。
   （快捷验证：设置 → 数据管理 → 「立刻运行自动导出」）
3. **本 App：选同一个目录**
   我们的 App → 设置 → **手环健康（Gadgetbridge）** → 「选择导出目录」→ 选**同一个文件夹** → 点「**立即同步**」。
   （「立即同步」会广播让 GB 马上同步手表并导出，然后 App 自动读取。）

之后每次 GB 自动导出完成，会广播通知本 App 自动刷新；聊天里 Partner 就能通过【健康】上下文和 `get_health` 工具看到你的数据了。离线直连模式下同样可用。

---

## 5. 验证

- 设置页「手环健康」卡片会显示：`最近数据：X月X日，步数 N，睡眠 X小时X分`。
- 对 Partner 说「**我昨晚睡得怎么样**」「**看看我的健康数据**」——它会调 `get_health` 回答。
- 数据旧于 3 天会自动停止注入（防止 AI 拿过期数据当现状），此时点一次「立即同步」即可。

---

## 6. 关于「小米运动健康」：什么时候还需要它？

**日常完全不需要**——睡眠/步数/心率/血氧/压力、消息通知、闹钟、天气、找手表，GB 全包了（第三方 .rpk 表盘 GB 也能装）。

需要临时装回小米运动健康的场景：
- **手表固件升级**（最稳妥还是走官方 App；GB 虽有刷写能力但不建议日常用）
- **官方表盘商店**、NFC 交通卡/门禁、小爱同学等官方特性

用完的处理：直接**卸载**即可（它是用户应用，卸载=最干净的停用，不用 adb；账号和手表绑定在小米云端，重装登录同账号就回来）。⚠️ 重装后也**不要在里面点「删除设备」**，key 会作废。

### 用完小米运动健康后，GB 连不上手表怎么办（按顺序试）

1. **确认已卸载或强停**它（装回用过之后务必卸载；只强停会被蓝牙广播再次拉起）
2. **开关一次手机蓝牙**——最快的万能解法，强制断开手表上的旧链路，让它回到可连接状态
3. **点亮手表屏幕**（息屏中不接受连接），然后在 GB 里点设备卡片重连
4. 还不行：**重启手表**（长按侧键重启，清掉它的蓝牙状态机）
5. 极少用到的最后手段：手机 设置→蓝牙 里对手表「取消配对」→ GB 重新扫描配对（key 不用重填，认证信息在设备配置里）

> 平时 GB 连不上最常见的两个原因：手表被别的手机/App 连着；手表息屏。先亮屏、再开关蓝牙，九成能解决。

## 7. 常见坑

| 坑 | 处理 |
|----|------|
| GB 连不上/马上断 | 手表被 Mi Fitness 抢连——先断开/卸载厂商 App；手机蓝牙设置里忽略再重扫 |
| 认证失败 | key 复制带了空格/换行；重新复制 32 位 hex |
| **Mi Fitness 杀不掉，反复抢连** | 它监听蓝牙广播自启（实测：强停后一有蓝牙事件就把 KeepAliveService 拉起来重连手表）。彻底解决：`adb shell pm disable-user --user 0 com.mi.health` 停用整个 App（数据保留，恢复用 `pm enable com.mi.health`） |
| **扫描列表显示「未知设备/不支持」** | 与手表已绑定 Mi Fitness 有关（广播里无机型数据）；nightly 版 GB 能按名字识别出较新机型（如 Redmi Watch 6） |
| **GB 配对卡死在「已绑定/陪伴设备」循环** | 旧系统蓝牙绑定 + 旧陪伴设备关联会让 GB 的 Bonding 立即失败（GB 日志 `Bonding failed immediately!`）。走「手动添加测试设备」绕过配对流程；必要时先在系统蓝牙里取消配对再试 |
| 「立即同步」没反应 | GB 的 Intent API 没开或设备级没开；或导出目录和 App 选的不一致 |
| 数据一直是旧日期 | GB 后台被杀——给 GB 关电池优化、允许自启动（国产 ROM 必做）；或手动打开一次 GB 让它同步 |
| 取消自动导出后 | App 读到的永远是旧库，数据日期会超过 3 天被停用——保持自动导出开启 |

---

## 8. 参考

- [Gadgetbridge 官网](https://gadgetbridge.org) · [小米系设备支持说明](https://gadgetbridge.org/gadgets/wearables/xiaomi/)
- [Xiaomi protobuf 设备功能清单](https://gadgetbridge.org/basics/topics/xiaomi-protobuf/)
- [key 获取官方说明](https://gadgetbridge.org/basics/pairing/huami-xiaomi-server/) · [Mi Fitness 取 key 论坛帖](https://forum.mibandnotify.com/discussion/20139/how-to-get-your-xiaomi-auth-key-code)
- 本项目对应实现：`android/.../data/health/GadgetbridgeHealth.kt`，方案见《[AI 伴侣融合方案](AI伴侣融合方案.md)》§11.2、《[健康页完善方案](健康页完善方案.md)》。
