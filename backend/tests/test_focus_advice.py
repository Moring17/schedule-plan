"""F5 public report/user actions with disposable MySQL and synthetic facts."""
import uuid
import asyncio
from datetime import datetime, timedelta
import pytest

from app.config import get_settings
from app.routers.focus import get_focus_owner
from app.services.focus_ingestion import OwnerContext
from tests.focus_support import focus_mysql
from tests.test_focus_plan_outcome import outcome_client
from tests.test_focus_tag_report import sample, ingest, QUERY
from tests.test_focus_api import HEADERS


@pytest.fixture(autouse=True)
def enable_advice(monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)


def advice_sample(day, tag, *, continuous=50, target=60, exits=0, deviation=0):
    value = sample(day, tag=tag)
    start = datetime.fromisoformat(value["session"]["startedAt"].replace("Z", "+00:00"))
    ended = (start + timedelta(minutes=60)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    value["clientUpdatedAt"] = ended
    value["session"].update(endedAt=ended, updatedAt=ended, targetDurationMillis=target * 60000)
    value["behavior"].update(totalDurationMillis=3600000, evaluableDurationMillis=3600000,
        effectiveDurationMillis=3600000, longestContinuousDurationMillis=continuous * 60000,
        abnormalExitCount=exits, startDeviationMillis=deviation)
    return value


async def tag_report(client, tag):
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS,
                                params=QUERY | {"primary_tag_ids": str(tag)})
    assert response.status_code == 200, response.text
    return response.json()["data"]


@pytest.mark.asyncio
async def test_five_valid_sessions_offer_45_minutes_without_claiming_effect(outcome_client):
    client, _, _ = outcome_client
    for day in range(4):
        await ingest(client, advice_sample(day, 501))
    assert (await tag_report(client, 501))["candidates"] == []
    await ingest(client, advice_sample(4, 501))
    report = await tag_report(client, 501)
    assert len(report["candidates"]) == 1
    candidate = report["candidates"][0]
    assert candidate["kind"] == "TRY_TARGET_DURATION"
    assert candidate["parameter"] == 45 and candidate["unit"] == "MINUTES"
    assert candidate["evidenceRef"]["cohortDigest"] == report["cohortDigest"]
    assert candidate["evidenceRef"]["primaryTagId"] == 501
    assert candidate["evidenceRef"]["metrics"]["longestContinuousDurationMillis"]["median"] == 3000000
    assert "TRIAL_NOT_PROVEN_EFFECT" in candidate["limitations"]
    again = await tag_report(client, 501)
    assert again["candidates"] == report["candidates"]


@pytest.mark.asyncio
async def test_interruptions_and_late_starts_offer_only_optional_non_duration_actions(outcome_client):
    client, _, _ = outcome_client
    for day in range(5):
        await ingest(client, advice_sample(day, 502, exits=1, deviation=300000))
    candidates = (await tag_report(client, 502))["candidates"]
    assert [c["kind"] for c in candidates] == ["TRY_TARGET_DURATION", "REDUCE_INTERRUPTION", "PREPARE_START"]
    assert all(c["parameter"] is None and c["unit"] is None for c in candidates[1:])


def proposal(report, candidate=None):
    return {"requestId": str(uuid.uuid4()), "scope": report["scope"],
        "reportVersion": report["reportVersion"], "policyVersion": report["policyVersion"],
        "cohortDigest": report["cohortDigest"],
        "candidateId": (candidate or report["candidates"][0])["candidateId"]}


async def seed_proposal(client, tag):
    for day in range(5):
        await ingest(client, advice_sample(day, tag))
    return proposal(await tag_report(client, tag))


@pytest.mark.asyncio
async def test_user_can_save_one_verified_proposal_and_retry_without_duplicates(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 503)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    assert saved.status_code == 200, saved.text
    data = saved.json()["data"]
    assert data["state"] == "PROPOSED"
    assert data["candidate"]["parameter"] == 45
    assert data["cohortDigest"] == body["cohortDigest"]
    assert data["applications"] == [] and data["applicationCount"] == 0
    retry = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    assert retry.json() == saved.json()
    read = await client.get("/api/v1/focus/advice/" + str(data["id"]), headers=HEADERS)
    assert read.json() == saved.json()


@pytest.mark.asyncio
async def test_acceptance_is_a_user_action_not_an_application(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 504)
    original = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(original.json()["data"]["id"])
    action = {"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"}
    accepted = await client.post(path + "/decision", headers=HEADERS, json=action)
    assert accepted.status_code == 200, accepted.text
    data = accepted.json()["data"]
    assert data["state"] == "ACCEPTED" and data["decidedAt"] is not None
    assert data["applications"] == [] and data["applicationCount"] == 0
    assert (await client.post(path + "/decision", headers=HEADERS, json=action)).json() == accepted.json()
    assert (await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)).json() == original.json()
    assert (await client.get(path, headers=HEADERS)).json() == accepted.json()


@pytest.mark.asyncio
async def test_later_actual_session_records_application_and_separate_duration_fact(outcome_client, monkeypatch):
    client, _, _ = outcome_client
    clock = {"now": datetime(2026, 10, 6)}
    monkeypatch.setattr("app.services.focus_advice.utc_now", lambda: clock["now"])
    body = await seed_proposal(client, 505)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    accepted = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})
    assert accepted.status_code == 200
    value = advice_sample(7, 505, continuous=45, target=45)
    sid = await ingest(client, value)
    clock["now"] = datetime(2026, 10, 8)
    action = {"requestId": str(uuid.uuid4()), "serverSessionId": sid,
        "clientSessionId": value["clientSessionId"], "clientUpdatedAt": value["clientUpdatedAt"]}
    applied = await client.post(path + "/applications", headers=HEADERS, json=action)
    assert applied.status_code == 200, applied.text
    data = applied.json()["data"]
    assert data["state"] == "APPLIED" and data["applicationCount"] == 1
    assert data["candidate"]["parameter"] == 45
    assert data["applications"][0]["actualTargetDurationMillis"] == 2700000
    assert data["applications"][0]["serverSessionId"] == sid
    assert "APPLICATION_IS_NOT_PROVEN_EFFECT" in data["limitations"]
    assert (await client.post(path + "/applications", headers=HEADERS, json=action)).json() == applied.json()
    assert (await client.get(path, headers=HEADERS)).json() == applied.json()


@pytest.mark.asyncio
@pytest.mark.parametrize("continuous,target,expected", [(20, 60, None), (25, 60, 25),
    (44, 60, 25), (45, 60, 45), (59, 60, 45), (60, 480, 60), (60, 25, 25)])
async def test_duration_presets_never_exceed_both_observed_medians(outcome_client, continuous, target, expected):
    client, _, _ = outcome_client
    tag = 600 + continuous + target
    for day in range(5):
        await ingest(client, advice_sample(day, tag, continuous=continuous, target=target))
    values = (await tag_report(client, tag))["candidates"]
    assert [c["parameter"] for c in values] == ([] if expected is None else [expected])


@pytest.mark.asyncio
@pytest.mark.parametrize("deviations", [[None, None, None, None, 300000],
    [300000, 300000, 300000, 300000, None], [-600000] * 5, [299999] * 5])
async def test_prepare_start_needs_five_nonmissing_positive_late_observations(outcome_client, deviations):
    client, _, _ = outcome_client
    tag = 1200 + (0 if deviations[0] is None else 1 if deviations[-1] is None else 2 if deviations[0] < 0 else 3)
    for day, deviation in enumerate(deviations):
        await ingest(client, advice_sample(day, tag, continuous=20, deviation=deviation))
    assert (await tag_report(client, tag))["candidates"] == []


@pytest.mark.asyncio
async def test_report_keeps_at_most_three_candidates_with_stable_tag_order(outcome_client):
    client, _, _ = outcome_client
    for tag in (1301, 1302):
        for day in range(5):
            await ingest(client, advice_sample(day, tag, exits=1, deviation=300000))
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS,
        params=QUERY | {"primary_tag_ids": "1302,1301"})
    candidates = response.json()["data"]["candidates"]
    assert len(candidates) == 3
    assert [c["evidenceRef"]["primaryTagId"] for c in candidates] == [1301, 1301, 1301]


@pytest.mark.asyncio
async def test_new_facts_require_refresh_before_saving_or_accepting(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 506)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    await ingest(client, advice_sample(5, 506))
    stale = await client.post("/api/v1/focus/advice", headers=HEADERS,
        json=body | {"requestId": str(uuid.uuid4())})
    assert stale.status_code == 409 and stale.json()["detail"]["errorCode"] == "STALE_REPORT"
    rejected = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})
    assert rejected.json()["detail"]["errorCode"] == "STALE_REPORT"
    assert (await client.get(path, headers=HEADERS)).json()["data"]["state"] == "PROPOSED"
    # Ignoring stale advice makes no claim about its parameter/evidence validity.
    ignored = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "IGNORED"})
    assert ignored.json()["data"]["state"] == "IGNORED"
    assert ignored.json()["data"]["applications"] == []
    assert (await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)).json() == saved.json()


@pytest.mark.asyncio
async def test_candidate_identity_and_request_uuid_cannot_be_repurposed(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 507)
    forged = await client.post("/api/v1/focus/advice", headers=HEADERS,
        json=body | {"candidateId": "0" * 64})
    assert forged.json()["detail"]["errorCode"] == "CANDIDATE_NOT_FOUND"
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    changed = await client.post("/api/v1/focus/advice", headers=HEADERS,
        json=body | {"candidateId": "0" * 64})
    assert changed.json()["detail"]["errorCode"] == "REQUEST_CONFLICT"
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    reused = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": body["requestId"], "decision": "IGNORED"})
    assert reused.json()["detail"]["errorCode"] == "REQUEST_CONFLICT"


@pytest.mark.asyncio
async def test_concurrent_same_request_returns_one_proposal(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 508)
    first, second = await asyncio.gather(*[
        client.post("/api/v1/focus/advice", headers=HEADERS, json=body) for _ in range(2)])
    assert first.status_code == second.status_code == 200
    assert first.json() == second.json()


@pytest.mark.asyncio
@pytest.mark.parametrize("mode,expected", [
    ("not_accepted", "ADVICE_NOT_ACCEPTED"), ("old_session", "APPLICATION_NOT_SUBSEQUENT"),
    ("wrong_tag", "APPLICATION_TAG_MISMATCH"), ("wrong_revision", "APPLICATION_IDENTITY_MISMATCH"),
    ("wrong_client", "APPLICATION_IDENTITY_MISMATCH"), ("incomplete", "SESSION_NOT_COMPLETE"),
    ("wrong_duration", "ADVICE_DURATION_MISMATCH"), ("future", "SESSION_NOT_READY"),
    ("other_owner", "SESSION_NOT_FOUND"),
])
async def test_application_rejects_forged_early_or_unapplied_sessions(outcome_client, monkeypatch, mode, expected):
    client, app, _ = outcome_client
    tag = 1400 + ["not_accepted", "old_session", "wrong_tag", "wrong_revision", "wrong_client",
        "incomplete", "wrong_duration", "future", "other_owner"].index(mode)
    clock = {"now": datetime(2026, 10, 6)}
    monkeypatch.setattr("app.services.focus_advice.utc_now", lambda: clock["now"])
    body = await seed_proposal(client, tag)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    if mode != "not_accepted":
        assert (await client.post(path + "/decision", headers=HEADERS,
            json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})).status_code == 200
    value = advice_sample(0 if mode == "old_session" else 7,
        tag + 100 if mode == "wrong_tag" else tag, continuous=45,
        target=60 if mode == "wrong_duration" else 45)
    if mode == "incomplete":
        value["expectedRecords"]["events"] = 1
    if mode == "other_owner":
        app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    sid = await ingest(client, value)
    app.dependency_overrides.pop(get_focus_owner, None)
    clock["now"] = datetime(2026, 10, 6) if mode == "future" else datetime(2026, 10, 8)
    action = {"requestId": str(uuid.uuid4()), "serverSessionId": sid,
        "clientSessionId": str(uuid.uuid4()) if mode == "wrong_client" else value["clientSessionId"],
        "clientUpdatedAt": "2026-10-07T00:00:00.000Z" if mode == "wrong_revision" else value["clientUpdatedAt"]}
    result = await client.post(path + "/applications", headers=HEADERS, json=action)
    assert result.json()["detail"]["errorCode"] == expected
    assert (await client.get(path, headers=HEADERS)).json()["data"]["applicationCount"] == 0


@pytest.mark.asyncio
async def test_advice_reads_and_writes_fail_closed_and_are_owner_isolated(outcome_client, monkeypatch):
    client, app, _ = outcome_client
    body = await seed_proposal(client, 1501)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    assert (await client.post("/api/v1/focus/advice", json=body)).status_code == 401
    assert (await client.get(path)).status_code == 401
    app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    assert (await client.get(path, headers=HEADERS)).json()["detail"]["errorCode"] == "ADVICE_NOT_FOUND"
    hidden = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})
    assert hidden.json()["detail"]["errorCode"] == "ADVICE_NOT_FOUND"
    app.dependency_overrides.pop(get_focus_owner)
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", False)
    assert (await client.get(path, headers=HEADERS)).json()["detail"]["errorCode"] == "FEATURE_DISABLED"
    assert (await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)).status_code == 503


@pytest.mark.asyncio
@pytest.mark.parametrize("field,value", [("ownerId", 2), ("parameter", 120), ("state", "APPLIED"),
    ("candidate", {"kind": "forged"}), ("requestId", "1"), ("cohortDigest", "secret"),
    ("generatedAt", "2026-10-03T00:00:00.000Z")])
async def test_proposal_rejects_model_values_or_client_state(outcome_client, field, value):
    client, _, _ = outcome_client
    body = {"requestId": str(uuid.uuid4()), "scope": {"primaryTagIds": [3],
        "dateFrom": QUERY["date_from"], "dateTo": QUERY["date_to"]}, "reportVersion": "focus-tag-report.v1",
        "policyVersion": "m8f-f5-advice-v1", "cohortDigest": "0" * 64, "candidateId": "1" * 64}
    response = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body | {field: value})
    assert response.status_code == 422
    assert response.json()["detail"]["errorCode"] == "INVALID_FIELD"


@pytest.mark.asyncio
async def test_ignored_advice_cannot_be_applied_or_silently_reaccepted(outcome_client):
    client, _, _ = outcome_client
    body = await seed_proposal(client, 1502)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    ignored = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "IGNORED"})
    assert ignored.json()["data"]["state"] == "IGNORED"
    accepted = await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})
    assert accepted.json()["detail"]["errorCode"] == "ADVICE_STATE_CONFLICT"
    value = advice_sample(7, 1502, target=45)
    sid = await ingest(client, value)
    applied = await client.post(path + "/applications", headers=HEADERS, json={
        "requestId": str(uuid.uuid4()), "serverSessionId": sid, "clientSessionId": value["clientSessionId"],
        "clientUpdatedAt": value["clientUpdatedAt"]})
    assert applied.json()["detail"]["errorCode"] == "ADVICE_NOT_ACCEPTED"


@pytest.mark.asyncio
async def test_multiple_actual_applications_do_not_overwrite_each_other(outcome_client, monkeypatch):
    client, _, _ = outcome_client
    clock = {"now": datetime(2026, 10, 6)}
    monkeypatch.setattr("app.services.focus_advice.utc_now", lambda: clock["now"])
    body = await seed_proposal(client, 1503)
    saved = await client.post("/api/v1/focus/advice", headers=HEADERS, json=body)
    path = "/api/v1/focus/advice/" + str(saved.json()["data"]["id"])
    await client.post(path + "/decision", headers=HEADERS,
        json={"requestId": str(uuid.uuid4()), "decision": "ACCEPTED"})
    clock["now"] = datetime(2026, 10, 10)
    receipts = []
    ids = []
    for day in (7, 8):
        value = advice_sample(day, 1503, continuous=45, target=45)
        sid = await ingest(client, value)
        ids.append(sid)
        action = {"requestId": str(uuid.uuid4()), "serverSessionId": sid,
            "clientSessionId": value["clientSessionId"], "clientUpdatedAt": value["clientUpdatedAt"]}
        first, second = await asyncio.gather(*[
            client.post(path + "/applications", headers=HEADERS, json=action) for _ in range(2)])
        assert first.status_code == second.status_code == 200
        assert first.json() == second.json()
        # A fresh action UUID still cannot add the same session twice.
        repeat = await client.post(path + "/applications", headers=HEADERS,
            json=action | {"requestId": str(uuid.uuid4())})
        assert repeat.json() == first.json()
        receipts.append((action, first.json()))
    read = (await client.get(path, headers=HEADERS)).json()["data"]
    assert read["applicationCount"] == 2
    assert [a["serverSessionId"] for a in read["applications"]] == ids
    assert (await client.post(path + "/applications", headers=HEADERS, json=receipts[0][0])).json() == receipts[0][1]
