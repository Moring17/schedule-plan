"""Plan deletion semantics against a disposable MySQL database."""

import asyncio
import os
import uuid
from datetime import datetime

import pytest
from sqlalchemy import func, select
from sqlalchemy.engine import URL
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import get_settings
from app.database import Base
from app.models.daily_record import CompletionLog
from app.models.plan import Plan, plan_tag_cross
from app.models.tag import Tag
from app.routers import plans as plans_router
from app.services import plan_service


@pytest.fixture
def isolated_mysql():
    if os.getenv("RUN_MYSQL_SAFETY_TESTS") != "1":
        pytest.skip("Set RUN_MYSQL_SAFETY_TESTS=1 to use a disposable MySQL database")

    import pymysql

    settings = get_settings()
    name = "schedule_plan_test_" + uuid.uuid4().hex
    connection = pymysql.connect(
        host=settings.MYSQL_HOST,
        port=settings.MYSQL_PORT,
        user=settings.MYSQL_USER,
        password=settings.MYSQL_PASSWORD,
        connect_timeout=3,
        autocommit=True,
    )
    with connection.cursor() as cursor:
        cursor.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4")
    url = URL.create(
        "mysql+aiomysql",
        username=settings.MYSQL_USER,
        password=settings.MYSQL_PASSWORD,
        host=settings.MYSQL_HOST,
        port=settings.MYSQL_PORT,
        database=name,
    )
    try:
        yield url
    finally:
        assert name.startswith("schedule_plan_test_") and len(name) == 51
        with connection.cursor() as cursor:
            cursor.execute("DROP DATABASE " + name)
        connection.close()


def test_delete_is_physical_and_preserves_historical_filtering(isolated_mysql) -> None:
    async def scenario() -> None:
        engine = create_async_engine(isolated_mysql, echo=False)
        sessions = async_sessionmaker(engine, expire_on_commit=False)
        tables = [
            Tag.__table__,
            Plan.__table__,
            plan_tag_cross,
            CompletionLog.__table__,
        ]
        try:
            async with engine.begin() as connection:
                await connection.run_sync(
                    lambda sync_connection: Base.metadata.create_all(
                        sync_connection, tables=tables
                    )
                )
            async with sessions() as db:
                tag = Tag(name="synthetic tag")
                current = Plan(title="delete me", tags=[tag])
                historical = Plan(
                    title="historical soft delete",
                    deleted_at=datetime(2026, 9, 1),
                )
                db.add_all([current, historical])
                await db.flush()
                db.add(
                    CompletionLog(
                        plan_id=current.id,
                        completed_at=datetime(2026, 9, 12),
                    )
                )
                await db.commit()
                current_id = current.id
                historical_id = historical.id
                tag_id = tag.id

                visible, total = await plan_service.list_plans(db)
                assert [plan.id for plan in visible] == [current_id]
                assert total == 1

                response = await plans_router.delete_plan(current_id, db)
                assert response["code"] == 200
                assert response["message"] == "计划已删除"

            async with sessions() as db:
                assert await db.get(Plan, current_id) is None
                assert await db.get(Plan, historical_id) is not None
                assert await db.get(Tag, tag_id) is not None
                assert await db.scalar(select(func.count()).select_from(plan_tag_cross)) == 0
                assert await db.scalar(select(func.count(CompletionLog.id))) == 0
                visible, total = await plan_service.list_plans(db)
                assert visible == []
                assert total == 0
        finally:
            await engine.dispose()

    asyncio.run(scenario())
