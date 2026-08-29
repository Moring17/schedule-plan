"""pytest 全局配置。"""

import os

# 测试期间禁用后台心跳调度器，避免 90 秒任务在测试进程中真触发
os.environ.setdefault("HEARTBEAT_SCHEDULER", "false")
