"""记忆接口输出对历史损坏来源字段的兼容测试。"""

from datetime import datetime

import pytest

from app.models.ai import MemoryItem
from app.routers.ai import _memory_data


def _memory(source_message_ids: str) -> MemoryItem:
    moment = datetime(2026, 9, 12, 12, 0)
    return MemoryItem(
        id=7,
        title="title",
        type="event",
        content="content",
        importance=3,
        layer="L2",
        status="approved",
        injection_enabled=True,
        source_message_ids=source_message_ids,
        is_unresolved=False,
        ref_date=None,
        tags=None,
        created_at=moment,
        updated_at=moment,
    )


@pytest.mark.parametrize("raw", ["not-json", '"message-1"', "[1, true]"])
def test_memory_data_degrades_invalid_source_ids_to_empty_list(raw: str) -> None:
    assert _memory_data(_memory(raw))["source_message_ids"] == []


def test_memory_data_preserves_valid_source_ids() -> None:
    assert _memory_data(_memory("[1, 2]"))["source_message_ids"] == [1, 2]
