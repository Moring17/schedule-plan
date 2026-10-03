"""Full migration roundtrip and constraints in a disposable MySQL schema."""

import asyncio

import pytest
from alembic import command
from alembic.config import Config
from sqlalchemy import inspect, select, text
from sqlalchemy.exc import DBAPIError

from app.database import Base
from app.models.focus import FocusSession, FocusHrSample
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from tests.focus_support import focus_mysql, mysql_sessions, manifest, packet, chunk


def test_0006_0007_roundtrip(focus_mysql):
    config = Config("alembic.ini")
    # Keep this historical proof scoped to 0007 despite later optional migrations.
    command.downgrade(config, "0007_focus_sync_v1")

    async def inspect_schema(expect_focus):
        engine, sessions = mysql_sessions(focus_mysql)
        try:
            async with engine.connect() as connection:
                tables = await connection.run_sync(lambda c: inspect(c).get_table_names())
                focus_tables = [t for t in tables if t.startswith("focus_")]
                assert len(focus_tables) == (9 if expect_focus else 0)
                version = await connection.scalar(text("SELECT version_num FROM alembic_version"))
                assert version == ("0007_focus_sync_v1" if expect_focus else "0006_memory_embedding")
                if expect_focus:
                    for name in focus_tables:
                        expected = Base.metadata.tables[name]
                        columns = await connection.run_sync(lambda c: inspect(c).get_columns(name))
                        assert {col["name"] for col in columns} == set(expected.columns.keys())
                        for column in columns:
                            assert column["nullable"] == expected.columns[column["name"]].nullable
                        indexes = await connection.run_sync(lambda c: inspect(c).get_indexes(name))
                        unique = await connection.run_sync(lambda c: inspect(c).get_unique_constraints(name))
                        expected_unique = {c.name for c in expected.constraints if c.__class__.__name__ == "UniqueConstraint"}
                        assert {i["name"] for i in indexes} == {i.name for i in expected.indexes} | expected_unique
                        assert {i["name"] for i in unique} == expected_unique
                        foreign = await connection.run_sync(lambda c: inspect(c).get_foreign_keys(name))
                        assert len(foreign) == len(expected.foreign_key_constraints)
                        for column in columns:
                            if column["name"].endswith("_at"):
                                assert column["type"].fsp == 3
            async with sessions() as db:
                if expect_focus:
                    value = manifest(events=0)
                    result = await FocusIngestionModule(db).put_manifest(OwnerContext(1), value)
                    with pytest.raises(DBAPIError) as failure:
                        async with db.begin():
                            current = await db.get(FocusSession, result["serverSessionId"])
                            current.target_duration_millis = -1
                            await db.flush()
                    assert failure.value.orig.args[0] == 3819  # MySQL CHECK violation
        finally:
            await engine.dispose()

    asyncio.run(inspect_schema(True))  # empty base -> head already ran in fixture
    command.downgrade(config, "0006_memory_embedding")
    asyncio.run(inspect_schema(False))
    command.upgrade(config, "0007_focus_sync_v1")
    asyncio.run(inspect_schema(True))
    # Strict-fail recovery: pre-existing partial objects must never be silently accepted.
    command.downgrade(config, "0006_memory_embedding")

    async def partial_schema(action):
        engine, _ = mysql_sessions(focus_mysql)
        try:
            async with engine.begin() as connection:
                await connection.execute(text(action))
        finally:
            await engine.dispose()

    asyncio.run(partial_schema("CREATE TABLE focus_sessions (id BIGINT PRIMARY KEY)"))
    with pytest.raises(Exception):
        command.upgrade(config, "0007_focus_sync_v1")
    asyncio.run(partial_schema("DROP TABLE focus_sessions"))
    command.upgrade(config, "0007_focus_sync_v1")
    asyncio.run(inspect_schema(True))
    command.upgrade(config, "head")
