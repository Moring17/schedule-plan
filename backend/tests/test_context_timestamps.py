"""历史消息时间标注（context._msg_stamp）——间隔标注控制 token 增量。"""

from datetime import datetime

from app.ai.context import _msg_stamp


def _dt(s: str) -> datetime:
    return datetime.fromisoformat(s)


def test_first_message_always_stamped() -> None:
    ts = _dt("2026-08-31T01:22:31")
    assert _msg_stamp(ts, None, None) == "08-31 01:22"


def test_consecutive_same_day_no_stamp() -> None:
    prev = _dt("2026-08-31T01:22:31")
    same = _dt("2026-08-31T01:22:35")
    assert _msg_stamp(same, prev, prev.date()) is None


def test_cross_day_stamped_full() -> None:
    prev = _dt("2026-08-31T23:50:00")
    next_day = _dt("2026-09-01T00:10:00")
    assert _msg_stamp(next_day, prev, prev.date()) == "09-01 00:10"


def test_long_gap_same_day_hhmm_only() -> None:
    prev = _dt("2026-08-31T09:00:00")
    later = _dt("2026-08-31T14:05:00")  # 间隔 5 小时 > 60 分钟
    assert _msg_stamp(later, prev, prev.date()) == "14:05"


def test_gap_just_under_hour_no_stamp() -> None:
    prev = _dt("2026-08-31T09:00:00")
    later = _dt("2026-08-31T09:59:00")
    assert _msg_stamp(later, prev, prev.date()) is None
