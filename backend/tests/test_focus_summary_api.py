"""The real summary HTTP adapter with synthetic authentication and disposable DB."""

import httpx
import pytest
from contextlib import asynccontextmanager
from sqlalchemy.exc import OperationalError

from app.config import get_settings
from app.database import get_db
from tests.focus_support import focus_mysql, mysql_sessions, manifest, chunk_data, event
from tests.test_focus_api import application, HEADERS


@pytest.mark.asyncio
async def test_summary_http_roundtrip_and_auth(focus_mysql, monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    monkeypatch.setattr(get_settings(), "FOCUS_RAW_PHYSIOLOGY_ENABLED", False)
    engine, sessions = mysql_sessions(focus_mysql)
    app = application()

    async def database():
        async with sessions() as db:
            yield db

    app.dependency_overrides[get_db] = database
    value = manifest(events=1)
    path = "/api/v1/focus/sessions/" + value.client_session_id
    try:
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            first = await client.put(path, headers=HEADERS, json=value.model_dump(mode="json", by_alias=True))
            sid = first.json()["data"]["serverSessionId"]
            summary_path = f"/api/v1/focus/sessions/{sid}/summary"
            partial = await client.get(summary_path, headers=HEADERS)
            assert partial.status_code == 409
            assert partial.json()["detail"]["errorCode"] == "SESSION_NOT_COMPLETE"
            await client.put(path + "/chunks/EVENTS/0", headers=HEADERS,
                             json=chunk_data(value, "EVENTS", [event()]))
            response = await client.get(summary_path, headers=HEADERS)
            assert response.status_code == 200
            result = response.json()["data"]
            assert result["behavior"]["totalScore"] == 100.0
            assert result["planOutcome"]["result"] is None
            assert result["physiology"]["latestRmssdMillis"] is None
            assert result["summaryVersion"] == "focus-session-summary.v1"
            assert result["clientSessionId"] == value.client_session_id
            assert result["sync"]["state"] == "COMPLETE"
            for forbidden in ("rrRaw1024", "ownerId", "manifestDigest", "recordsSha256"):
                assert forbidden not in response.text
            for headers in ({}, {"X-API-Key": "wrong"}):
                assert (await client.get(summary_path, headers=headers)).status_code == 401
            missing = await client.get("/api/v1/focus/sessions/9223372036854775807/summary", headers=HEADERS)
            assert missing.status_code == 404
            for invalid in ("0", "-1", "01", "1.0", "true", value.client_session_id, "9223372036854775808"):
                invalid_response = await client.get(f"/api/v1/focus/sessions/{invalid}/summary", headers=HEADERS)
                assert invalid_response.status_code == 422
                assert invalid_response.json()["detail"]["errorCode"] == "INVALID_FIELD"
            schema = (await client.get("/openapi.json")).json()
            assert "FocusSessionSummary" in schema["components"]["schemas"]
            assert "get" in schema["paths"]["/api/v1/focus/sessions/{server_session_id}/summary"]
            monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "")
            assert (await client.get(summary_path)).status_code == 401
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_database_failure_has_safe_retryable_response(monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    app = application()

    class UnavailableDatabase:
        @asynccontextmanager
        async def begin(self):
            yield

        async def scalar(self, statement):
            raise OperationalError("synthetic-private-sql", {}, Exception("synthetic-private-connection"))

    async def database():
        yield UnavailableDatabase()

    app.dependency_overrides[get_db] = database
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app, raise_app_exceptions=False),
                                 base_url="http://synthetic") as client:
        response = await client.get("/api/v1/focus/sessions/1/summary", headers=HEADERS)
        assert response.status_code == 503
        assert response.json()["detail"] == {"errorCode": "SERVER_UNAVAILABLE", "message": "SERVER_UNAVAILABLE",
                                              "retryable": True, "safeContext": {}}
        assert "synthetic-private" not in response.text
