"""计划分页排序的稳定性回归测试。"""

from sqlalchemy import select
from sqlalchemy.dialects import sqlite

from app.models.plan import Plan
from app.services.plan_service import _plan_ordering


def _compiled_order_by(sort_by: str, sort_order: str) -> str:
    statement = select(Plan.id).order_by(*_plan_ordering(sort_by, sort_order))
    return str(statement.compile(dialect=sqlite.dialect())).lower()


def test_plan_ordering_uses_id_as_ascending_tie_breaker() -> None:
    sql = _compiled_order_by("start_time", "asc")

    assert "order by plans.start_time asc, plans.id asc" in sql


def test_plan_ordering_uses_id_as_descending_tie_breaker() -> None:
    sql = _compiled_order_by("created_at", "desc")

    assert "order by plans.created_at desc, plans.id desc" in sql
