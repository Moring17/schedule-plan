"""趋势统计 SQL 的跨方言回归测试。"""

from datetime import datetime

from sqlalchemy import create_engine
from sqlalchemy.dialects import mysql, sqlite

from app.models.plan import Plan, PlanStatus
from app.services.stats_service import _trend_counts_statement


def test_trend_counts_statement_runs_on_sqlite_and_compiles_for_mysql() -> None:
    engine = create_engine("sqlite://")
    Plan.__table__.create(engine)
    start = datetime(2026, 9, 12, 0, 0)
    end = datetime(2026, 9, 12, 23, 59, 59)

    with engine.begin() as connection:
        connection.execute(
            Plan.__table__.insert(),
            [
                {
                    "id": 1,
                    "title": "done",
                    "start_time": start,
                    "status": PlanStatus.DONE.value,
                    "deleted_at": None,
                },
                {
                    "id": 2,
                    "title": "todo",
                    "start_time": start,
                    "status": PlanStatus.TODO.value,
                    "deleted_at": None,
                },
                {
                    "id": 3,
                    "title": "deleted",
                    "start_time": start,
                    "status": PlanStatus.DONE.value,
                    "deleted_at": start,
                },
            ],
        )
        rows = connection.execute(_trend_counts_statement(start, end)).all()

    assert [(str(row.day), row.total, row.completed) for row in rows] == [
        ("2026-09-12", 2, 1)
    ]
    statement = _trend_counts_statement(start, end)
    sqlite_sql = str(statement.compile(dialect=sqlite.dialect())).lower()
    mysql_sql = str(statement.compile(dialect=mysql.dialect())).lower()
    assert "case when" in sqlite_sql
    assert "case when" in mysql_sql
    assert "if(" not in sqlite_sql
    assert "if(" not in mysql_sql
