"""Terminal plan facts are independent, immutable attachments to completed sync."""
import httpx
import asyncio
import pytest
from app.config import get_settings
from app.database import get_db
from tests.focus_support import focus_mysql, mysql_sessions, manifest_data
from tests.test_focus_api import application, HEADERS
from app.routers.focus import get_focus_owner
from app.services.focus_ingestion import OwnerContext


@pytest.fixture
async def outcome_client(focus_mysql, monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    engine, sessions = mysql_sessions(focus_mysql)
    app = application()
    async def database():
        async with sessions() as db:
            yield db
    app.dependency_overrides[get_db] = database
    try:
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            yield client, app, sessions
    finally:
        await engine.dispose()


def attachment(value):
    return {"outcomeVersion": "focus-plan-outcome.v1", "clientSessionId": value["clientSessionId"],
            "clientUpdatedAt": value["clientUpdatedAt"], "planServerId": value["session"]["planServerId"],
            "observedAt": value["session"]["endedAt"], "result": "DONE",
            "unavailableReason": None, "source": "ANDROID_TERMINAL_PLAN_SNAPSHOT",
            "mappingVersion": "plan-status.v1"}


@pytest.mark.asyncio
async def test_ended_early_session_can_have_done_plan_and_legacy_stays_unknown(outcome_client):
    client, _, _ = outcome_client
    value = manifest_data(events=0)
    value["session"].update(status="ENDED", result="ENDED_EARLY", planServerId=71)
    value["behavior"]["sessionResult"] = "ENDED_EARLY"
    path = "/api/v1/focus/sessions/" + value["clientSessionId"]
    synced = await client.put(path, headers=HEADERS, json=value)
    assert synced.status_code == 200
    before = await client.get(path + "/plan-outcome", headers=HEADERS)
    assert before.status_code == 200
    assert before.json()["data"]["result"] == "UNKNOWN"
    assert before.json()["data"]["unavailableReason"] == "NOT_CAPTURED_IN_SYNC_V1"
    body = attachment(value)
    response = await client.put(path + "/plan-outcome", headers=HEADERS, json=body)
    assert response.status_code == 200
    assert response.json()["data"]["result"] == "DONE"
    assert (await client.put(path + "/plan-outcome", headers=HEADERS, json=body)).json() == response.json()
    assert (await client.get(path + "/plan-outcome", headers=HEADERS)).json() == response.json()
    assert (await client.get(path + "/sync-status", headers=HEADERS)).json() == synced.json()


@pytest.mark.asyncio
@pytest.mark.parametrize("change,code", [
    ({"clientUpdatedAt": "2026-09-30T02:25:00.001Z"}, "OUTCOME_REVISION_MISMATCH"),
    ({"observedAt": "2026-09-30T02:25:00.001Z"}, "OUTCOME_OBSERVATION_MISMATCH"),
    ({"planServerId": 72}, "OUTCOME_PLAN_MISMATCH"),
])
async def test_attachment_rejects_different_identity_without_changing_core(outcome_client, change, code):
    client, _, _ = outcome_client
    value = manifest_data(events=0)
    path = "/api/v1/focus/sessions/" + value["clientSessionId"]
    before = await client.put(path, headers=HEADERS, json=value)
    result = await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value) | change)
    assert result.status_code == 409
    assert result.json()["detail"]["errorCode"] == code
    assert (await client.get(path + "/sync-status", headers=HEADERS)).json() == before.json()
    assert (await client.get(path + "/plan-outcome", headers=HEADERS)).json()["data"]["result"] == "UNKNOWN"


@pytest.mark.asyncio
async def test_missing_plan_identity_stays_unknown_and_is_immutable(outcome_client):
    client, _, _ = outcome_client
    value = manifest_data(events=0)
    path = "/api/v1/focus/sessions/" + value["clientSessionId"]
    await client.put(path, headers=HEADERS, json=value)
    body = attachment(value) | {"result": "UNKNOWN", "planServerId": None, "unavailableReason": "PLAN_ID_UNAVAILABLE"}
    saved = await client.put(path + "/plan-outcome", headers=HEADERS, json=body)
    assert saved.status_code == 200
    assert saved.json()["data"]["planServerId"] is None
    changed = await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value))
    assert changed.status_code == 409
    assert changed.json()["detail"]["errorCode"] == "OUTCOME_CONFLICT"
    assert (await client.get(path + "/plan-outcome", headers=HEADERS)).json() == saved.json()


@pytest.mark.asyncio
async def test_attachment_waits_for_core_and_does_not_cross_owner(outcome_client):
    client, app, _ = outcome_client
    value = manifest_data(events=1)
    path = "/api/v1/focus/sessions/" + value["clientSessionId"]
    await client.put(path, headers=HEADERS, json=value)
    result = await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value))
    assert result.status_code == 409
    assert result.json()["detail"]["errorCode"] == "SESSION_NOT_COMPLETE"
    assert result.json()["detail"]["retryable"] is True
    assert (await client.get(path + "/plan-outcome")).status_code == 401
    app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    result = await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value))
    assert result.status_code == 404
    assert result.json()["detail"]["errorCode"] == "SESSION_NOT_FOUND"


@pytest.mark.asyncio
async def test_simultaneous_identical_uploads_converge_conflicting_content_rejected(outcome_client):
    client, _, _ = outcome_client
    value = manifest_data(events=0)
    path = "/api/v1/focus/sessions/" + value["clientSessionId"]
    await client.put(path, headers=HEADERS, json=value)
    same = await asyncio.gather(*(client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value)) for _ in range(2)))
    assert [r.status_code for r in same] == [200, 200]
    assert same[0].json() == same[1].json()
    conflict = await client.put(path + "/plan-outcome", headers=HEADERS, json=attachment(value) | {"result": "TODO"})
    assert conflict.status_code == 409
    assert conflict.json()["detail"]["errorCode"] == "OUTCOME_CONFLICT"
