"""心跳纯函数测试：时间窗、夜晚归属（不依赖 DB / LLM）。"""

from datetime import date, datetime
from zoneinfo import ZoneInfo

from app.ai.heartbeat import is_heartbeat_window, night_id

TZ = ZoneInfo("Asia/Shanghai")


def _dt(hour: int, minute: int) -> datetime:
    return datetime(2026, 8, 29, hour, minute, tzinfo=TZ)


def test_window_boundaries() -> None:
    assert is_heartbeat_window(_dt(23, 30))
    assert is_heartbeat_window(_dt(0, 0))
    assert is_heartbeat_window(_dt(6, 30))
    assert not is_heartbeat_window(_dt(23, 29))
    assert not is_heartbeat_window(_dt(6, 31))
    assert not is_heartbeat_window(_dt(12, 0))


def test_night_id() -> None:
    assert night_id(_dt(23, 30)) == date(2026, 8, 29)
    assert night_id(_dt(23, 59)) == date(2026, 8, 29)
    assert night_id(_dt(0, 0)) == date(2026, 8, 28)
    assert night_id(_dt(6, 30)) == date(2026, 8, 28)
