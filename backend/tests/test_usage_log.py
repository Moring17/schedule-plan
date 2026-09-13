"""AI token 用量日志的资源管理与轮转测试。"""

import logging
from pathlib import Path

from app.ai import chat


def test_append_usage_line_rotates_and_closes_file(tmp_path: Path) -> None:
    usage_log = tmp_path / "usage.log"

    chat._append_usage_line(usage_log, "first\n", max_bytes=12, backup_count=2)
    chat._append_usage_line(usage_log, "second\n", max_bytes=12, backup_count=2)

    assert usage_log.read_text(encoding="utf-8") == "second\n"
    assert usage_log.with_name("usage.log.1").read_text(encoding="utf-8") == "first\n"

    # Windows 上若仍持有文件句柄，此重命名会失败。
    usage_log.replace(tmp_path / "closed.log")


def test_log_usage_reports_write_failure_without_usage_data(monkeypatch, caplog) -> None:
    def fail_write(*_args, **_kwargs) -> None:
        raise OSError("disk full")

    monkeypatch.setattr(chat, "_append_usage_line", fail_write)
    usage = {"prompt_tokens": 123, "completion_tokens": 456}

    with caplog.at_level(logging.WARNING, logger=chat.__name__):
        chat._log_usage("private-session", usage)

    assert "AI usage log write failed" in caplog.text
    assert "private-session" not in caplog.text
    assert "prompt=123" not in caplog.text
