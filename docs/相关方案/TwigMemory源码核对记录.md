# Twig Memory 源码核对记录

> **核对仓库：** [qimingjiu/twig-memory](https://github.com/qimingjiu/twig-memory)
> **核对基线：** `89a7881324c7b96077192e2974ce71ca7e74187a`（2026-08-26）
> **核对日期：** 2026-09-06　**更新日期：** 2026-09-11
> **关联文档：** [M8 与 MCP 功能扩展方案](M8与MCP功能扩展方案.md)

## 1. 仓库实际提供的能力

Twig Memory 是 Node.js 实现的叙事记忆服务，提供 HTTP API、stdio MCP、远程 Streamable HTTP MCP 和旧版 SSE 接入，并有独立的“记忆书”前端。仓库使用 MIT License。

它的核心对象是：

- Fragment：带时间和情感信息的原始事件；
- Thread：持续跟踪的未闭合问题；
- Claim：对用户形成的、带证据与置信度的可修订理解。

对话前返回的 Context Packet 包含未闭合 Thread、活跃 Claim、近期 Fragment 和可直接注入的文本。`reflect` 会尝试形成或重写 Claim、搜索反证并处理合并/拆分；用户可以 contest Claim，也可以为原始记录追加纠正。

仓库还实现了漂移审计、干预记录和对照窗口。这些机制用于降低模型长期自我强化，但需要更多模型调用和更复杂的产品交互。

来源：

- [仓库 README（固定版本）](https://github.com/qimingjiu/twig-memory/blob/89a7881324c7b96077192e2974ce71ca7e74187a/README.md)
- [服务端 API 与 MCP 文档（固定版本）](https://github.com/qimingjiu/twig-memory/blob/89a7881324c7b96077192e2974ce71ca7e74187a/server/README.md)
- [服务端核心实现（固定版本）](https://github.com/qimingjiu/twig-memory/blob/89a7881324c7b96077192e2974ce71ca7e74187a/server/core.ts)
- [MIT License](https://github.com/qimingjiu/twig-memory/blob/89a7881324c7b96077192e2974ce71ca7e74187a/LICENSE)

## 2. 与当前 App 的重合和差异

当前 App 已经有：

- MySQL 持久化、Android Room 缓存和离线队列；
- 记忆 CRUD、审核、启停和备份恢复；
- L1/L2/L3 重要度、来源消息字段、未解决标记；
- 关键词与向量混合检索、去重、重要度/时间/访问次数评分；
- 会话滚动摘要。

Twig 更强的部分是语义结构和生命周期：它明确分开原始事件、开放问题和模型推断，并让推断携带证据、反证、置信度和版本。当前 App 的 L1/L2/L3 是重要度维度，不能对应 Twig 的三层。

当前最值得优先修复的缺口是 `extract_memories` 尚未完成，以及 `source_message_ids` 没有形成面向用户的稳定证据链。在这两个问题解决前引入复杂 Claim 自动演化，会扩大不可追溯的 AI 判断。

## 3. 是否直接接入

不建议把 Twig Memory 作为第二套生产记忆服务：

- 它会与当前 MySQL 记忆表形成双写和双真相；
- JSON 文件存储、Node 服务和当前 Python 后端带来额外部署与恢复路径；
- App 已经有记忆管理、备份和离线同步，替换成本高；
- Twig 的完整叙事机制超出当前 M8 目标。

建议只吸收四个概念：来源证据、事实与推断分离、可质疑的 Claim、可关闭的 Thread。具体落地继续使用当前 Python/MySQL/Room 架构。

## 4. 建议采用与延期的部分

立即采用：

- AI 生成记忆必须带来源；
- 用户纠错保留修订历史；
- 事实、偏好、事件、推断分型；
- 推断需审核，受质疑后停止默认注入；
- 上下文按事实、线索、推断分别限额。

第二阶段采用：

- Claim 的证据、反证、置信度和边界；
- Thread 的持续更新、关闭原因和来源；
- 按消息范围幂等的反思任务。

延期：

- 盲推导漂移审计；
- 对照窗口和干预效果评估；
- 自动 Merge/Split、复杂冷却和重开规则；
- 情感衰减以及完整“记忆书”界面。

## 5. 结论

Twig Memory 对当前 App 的记忆库有明显帮助，但帮助集中在领域模型与治理方式。最合理的路线是保留现有存储和检索链路，先补来源、纠错和事实/推断边界，再小步加入 Claim 与 Thread。无需安装 Twig，也无需让 App 连接它的 MCP。

> 落地计划与工作包见《[M8 与 MCP 功能扩展方案](M8与MCP功能扩展方案.md)》§4「Twig Memory 启示：增强现有记忆库」及 M9-A…D。
