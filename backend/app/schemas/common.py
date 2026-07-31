"""统一响应结构与工具函数。"""

from typing import Any


def success(data: Any = None, message: str = "success") -> dict[str, Any]:
    """构造项目约定的统一成功响应。"""
    return {"code": 200, "message": message, "data": data}
