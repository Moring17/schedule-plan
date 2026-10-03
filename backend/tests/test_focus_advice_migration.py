"""0008/0009 disposable-schema boundary preserves existing public sync facts."""
import asyncio
import httpx
from alembic import command
from alembic.config import Config
from sqlalchemy import text

from app.config import get_settings
from app.database import get_db
from tests.focus_support import focus_mysql, mysql_sessions, manifest_data
from tests.test_focus_api import application, HEADERS
from tests.test_focus_plan_outcome import attachment


def test_0008_0009_preserves_core_and_outcome_without_backfilling_advice(focus_mysql, monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)
    value = manifest_data(events=0)
    client_id = value["clientSessionId"]
    path = "/api/v1/focus/sessions/" + client_id

    async def read_or_seed(seed=False):
        engine, sessions = mysql_sessions(focus_mysql)
        app = application()
        async def database():
            async with sessions() as db:
                yield db
        app.dependency_overrides[get_db] = database
        try:
            async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
                if seed:
                    assert (await client.put(path, headers=HEADERS, json=value)).status_code == 200
                    assert (await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value))).status_code == 200
                status = await client.get(path + "/sync-status", headers=HEADERS)
                outcome = await client.get(path + "/plan-outcome", headers=HEADERS)
                assert status.status_code == outcome.status_code == 200
                return status.json(), outcome.json()
        finally:
            await engine.dispose()

    original = asyncio.run(read_or_seed(seed=True))
    command.downgrade(Config("alembic.ini"), "0008_focus_plan_outcome")
    assert asyncio.run(read_or_seed()) == original
    command.upgrade(Config("alembic.ini"), "head")
    assert asyncio.run(read_or_seed()) == original
    async def check_new_schema():
        engine, _ = mysql_sessions(focus_mysql)
        try:
            async with engine.connect() as connection:
                for name in ("focus_advice", "focus_advice_requests", "focus_advice_applications"):
                    assert await connection.scalar(text("SELECT COUNT(*) FROM " + name)) == 0
        finally:
            await engine.dispose()
    asyncio.run(check_new_schema())
