"""Restore safety tests use a uniquely named disposable MySQL database only."""
import asyncio
import json
import os
import uuid
from pathlib import Path

import pytest
from sqlalchemy import select
from sqlalchemy.engine import URL
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.config import get_settings
from app.database import Base
from app.models.ai import CalMood, Whisper
from app.services import backup


@pytest.fixture
def isolated_mysql(monkeypatch, tmp_path):
    if os.getenv("RUN_MYSQL_SAFETY_TESTS") != "1":
        pytest.skip("Set RUN_MYSQL_SAFETY_TESTS=1 to use a disposable MySQL database")
    import pymysql
    settings = get_settings()
    name = "schedule_plan_test_" + uuid.uuid4().hex
    conn = pymysql.connect(host=settings.MYSQL_HOST, port=settings.MYSQL_PORT,
                           user=settings.MYSQL_USER, password=settings.MYSQL_PASSWORD,
                           connect_timeout=3, autocommit=True)
    with conn.cursor() as cursor:
        cursor.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4")
    monkeypatch.setattr(backup, "backup_dir", lambda: tmp_path)
    url = URL.create("mysql+aiomysql", username=settings.MYSQL_USER,
                     password=settings.MYSQL_PASSWORD, host=settings.MYSQL_HOST,
                     port=settings.MYSQL_PORT, database=name)
    try:
        yield url, tmp_path
    finally:
        assert name.startswith("schedule_plan_test_") and len(name) == 51
        with conn.cursor() as cursor:
            cursor.execute("DROP DATABASE " + name)
        conn.close()


async def prepare(url):
    engine = create_async_engine(url, echo=False)
    async with engine.begin() as conn:
        await conn.run_sync(lambda c: Base.metadata.create_all(c, tables=[m.__table__ for m in backup.BACKUP_TABLES]))
    return engine, async_sessionmaker(engine, expire_on_commit=False)


def test_missing_table_is_rejected_and_existing_data_survives(isolated_mysql):
    url, directory = isolated_mysql
    async def scenario():
        engine, sessions = await prepare(url)
        try:
            async with sessions() as db:
                db.add(Whisper(who="her", text="keep this synthetic row"))
                await db.commit()
                path = directory / "incomplete.json"
                path.write_text(json.dumps({"version": 1, "tables": {}}), encoding="utf-8")
                result = await backup.restore_backup(db, path.name)
                assert result["ok"] is False
            async with sessions() as db:
                assert (await db.execute(select(Whisper.text))).scalars().all() == ["keep this synthetic row"]
        finally:
            await engine.dispose()
    asyncio.run(scenario())


def test_insert_failure_rolls_back_all_deletes(isolated_mysql):
    url, directory = isolated_mysql

    async def scenario():
        engine, sessions = await prepare(url)
        try:
            async with sessions() as db:
                db.add(Whisper(who="her", text="keep after failed restore"))
                await db.commit()
                tables = {model.__tablename__: [] for model in backup.BACKUP_TABLES}
                tables[CalMood.__tablename__] = [
                    {"id": 1, "date": "2026-09-11", "mood": "good"},
                    {
                        "id": 2,
                        "date": "2026-09-11",
                        "mood": "duplicate date",
                    },
                ]
                path = directory / "constraint-failure.json"
                path.write_text(
                    json.dumps({"version": 1, "tables": tables}), encoding="utf-8"
                )
                result = await backup.restore_backup(db, path.name)
                assert result["ok"] is False
            async with sessions() as db:
                texts = (await db.execute(select(Whisper.text))).scalars().all()
                assert texts == ["keep after failed restore"]
        finally:
            await engine.dispose()

    asyncio.run(scenario())


def test_invalid_row_is_rejected_before_pre_restore_backup(isolated_mysql):
    url, directory = isolated_mysql

    async def scenario():
        engine, sessions = await prepare(url)
        try:
            async with sessions() as db:
                db.add(Whisper(who="her", text="untouched"))
                await db.commit()
                tables = {model.__tablename__: [] for model in backup.BACKUP_TABLES}
                tables[Whisper.__tablename__] = [
                    {"id": 2, "text": "missing required who"}
                ]
                path = directory / "invalid-row.json"
                path.write_text(
                    json.dumps({"version": 1, "tables": tables}), encoding="utf-8"
                )
                result = await backup.restore_backup(db, path.name)
                assert result["ok"] is False
                assert "原数据未修改" in result["reason"]
                assert sorted(item.name for item in directory.iterdir()) == [
                    "invalid-row.json"
                ]
            async with sessions() as db:
                texts = (await db.execute(select(Whisper.text))).scalars().all()
                assert texts == ["untouched"]
        finally:
            await engine.dispose()

    asyncio.run(scenario())


def test_valid_snapshot_restores_expected_rows(isolated_mysql):
    url, _ = isolated_mysql

    async def scenario():
        engine, sessions = await prepare(url)
        try:
            async with sessions() as db:
                db.add(Whisper(who="her", text="snapshot value"))
                await db.commit()
                created = await backup.create_backup(db)
                assert created["ok"] is True

                current = (await db.execute(select(Whisper))).scalar_one()
                current.text = "later value"
                await db.commit()

                restored = await backup.restore_backup(db, created["file"])
                assert restored["ok"] is True
                assert restored["counts"][Whisper.__tablename__] == 1

            async with sessions() as db:
                texts = (await db.execute(select(Whisper.text))).scalars().all()
                assert texts == ["snapshot value"]
        finally:
            await engine.dispose()

    asyncio.run(scenario())



def test_concurrent_restores_do_not_overlap(isolated_mysql, monkeypatch):
    url, directory = isolated_mysql

    async def scenario():
        engine, sessions = await prepare(url)
        tables = {model.__tablename__: [] for model in backup.BACKUP_TABLES}
        for name in ("first.json", "second.json"):
            (directory / name).write_text(
                json.dumps({"version": 1, "tables": tables}), encoding="utf-8"
            )
        active = 0
        maximum = 0
        entered = asyncio.Event()
        release = asyncio.Event()

        async def paused_backup(_db, *, tag=""):
            nonlocal active, maximum
            active += 1
            maximum = max(maximum, active)
            entered.set()
            try:
                await release.wait()
            finally:
                active -= 1
            return {"ok": False, "reason": "test gate"}

        monkeypatch.setattr(backup, "create_backup", paused_backup)
        try:
            async with sessions() as first_db, sessions() as second_db:
                first = asyncio.create_task(backup.restore_backup(first_db, "first.json"))
                await entered.wait()
                second = asyncio.create_task(backup.restore_backup(second_db, "second.json"))
                await asyncio.sleep(0)
                observed = maximum
                release.set()
                await asyncio.gather(first, second)
                assert observed == 1
        finally:
            await engine.dispose()
    asyncio.run(scenario())
