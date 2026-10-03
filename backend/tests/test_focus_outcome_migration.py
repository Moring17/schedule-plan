"""Migration boundary: optional table roundtrip preserves the frozen sync v1."""
import asyncio
from alembic import command
from alembic.config import Config
from sqlalchemy import text
from app.schemas.focus_outcome import FocusPlanOutcomeV1
from app.services.focus_ingestion import FocusIngestionModule, OwnerContext
from app.services.focus_outcome import FocusPlanOutcomeService
from tests.focus_support import focus_mysql, mysql_sessions, manifest


def test_0007_0008_preserves_core_without_backfilling_old_results(focus_mysql):
    async def seed():
        engine, sessions = mysql_sessions(focus_mysql)
        try:
            async with sessions() as db:
                value = manifest(events=0)
                status = await FocusIngestionModule(db).put_manifest(OwnerContext(1), value)
                payload = {"outcomeVersion": "focus-plan-outcome.v1", "clientSessionId": value.client_session_id,
                    "clientUpdatedAt": value.model_dump(mode="json", by_alias=True)["clientUpdatedAt"],
                    "planServerId": 68, "observedAt": "2026-09-30T02:25:00.000Z", "result": "DONE",
                    "unavailableReason": None, "source": "ANDROID_TERMINAL_PLAN_SNAPSHOT", "mappingVersion": "plan-status.v1"}
                await FocusPlanOutcomeService(db).put(OwnerContext(1), FocusPlanOutcomeV1.model_validate(payload))
                return value.client_session_id, status
        finally:
            await engine.dispose()
    client_id, original = asyncio.run(seed())
    command.downgrade(Config("alembic.ini"), "0007_focus_sync_v1")
    async def check_old():
        engine, sessions = mysql_sessions(focus_mysql)
        try:
            async with sessions() as db:
                assert await FocusIngestionModule(db).get_status(OwnerContext(1), client_id) == original
                tables = (await db.execute(text("SHOW TABLES LIKE 'focus_plan_outcomes'"))).all()
                assert tables == []
        finally:
            await engine.dispose()
    asyncio.run(check_old())
    command.upgrade(Config("alembic.ini"), "head")
    async def check_new():
        engine, sessions = mysql_sessions(focus_mysql)
        try:
            async with sessions() as db:
                assert await FocusIngestionModule(db).get_status(OwnerContext(1), client_id) == original
                result = await FocusPlanOutcomeService(db).get(OwnerContext(1), client_id)
                assert result.result == "UNKNOWN"
                assert result.unavailable_reason == "NOT_CAPTURED_IN_SYNC_V1"
        finally:
            await engine.dispose()
    asyncio.run(check_new())
