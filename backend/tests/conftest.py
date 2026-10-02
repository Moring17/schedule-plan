"""pytest 全局配置。"""

import os

# 测试期间禁用后台心跳调度器，避免 90 秒任务在测试进程中真触发
os.environ.setdefault("HEARTBEAT_SCHEDULER", "false")
os.environ.setdefault("FOCUS_RAW_RETENTION_SCHEDULER", "false")
# 测试期间禁用真实推送通道（env 变量优先级高于 .env），防止心跳类测试真发 ntfy
os.environ.setdefault("PUSH_PROVIDER", "none")
