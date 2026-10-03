"""Public report behavior over authenticated HTTP and real isolated MySQL."""
from datetime import datetime, timedelta
import pytest
from app.config import get_settings
from tests.focus_support import focus_mysql, manifest_data
from tests.focus_support import chunk, event
from app.schemas.focus import FocusSessionManifestV1
from app.services.focus_ingestion import FocusIngestionModule
from tests.test_focus_plan_outcome import outcome_client
from tests.test_focus_api import HEADERS
from tests.test_focus_plan_outcome import attachment
from app.routers.focus import get_focus_owner
from app.services.focus_ingestion import OwnerContext
from app.models.focus import FocusSession
from uuid import uuid4

@pytest.fixture(autouse=True)
def enable_local_report(monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)

QUERY = {"primary_tag_ids": "3", "date_from": "2026-09-30T00:00:00.000Z",
         "date_to": "2026-10-06T00:00:00.000Z"}

def sample(day, score=100, tag=3):
    value = manifest_data(events=0)
    def shifted(text):
        return (datetime.fromisoformat(text.replace("Z", "+00:00")) + timedelta(days=day)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    value["clientUpdatedAt"] = shifted(value["clientUpdatedAt"])
    for name in ("startedAt", "endedAt", "createdAt", "updatedAt", "plannedStartAt"):
        value["session"][name] = shifted(value["session"][name])
    value["session"]["mainTagServerId"] = tag
    for name in ("totalScore", "effectiveRateScore", "continuityScore", "distractionControlScore"):
        value["behavior"][name] = score
    return value

async def ingest(client, value):
    result = await client.put("/api/v1/focus/sessions/" + value["clientSessionId"], headers=HEADERS, json=value)
    assert result.status_code == 200, result.text
    return result.json()["data"]["serverSessionId"]

@pytest.mark.asyncio
async def test_four_accumulates_five_exposes_observation_not_prediction(outcome_client, monkeypatch):
    client, _, _ = outcome_client
    # This is an explicit local rollout; production remains opt-in.
    for day, score in enumerate([20, 40, 60, 80]):
        await ingest(client, sample(day, score))
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY)
    assert result.status_code == 200
    tag = result.json()["data"]["tags"][0]
    assert tag["availability"]["behavior"] == "ACCUMULATING"
    assert tag["counts"]["behaviorValid"] == 4
    assert tag["behavior"]["metrics"] is None
    assert tag["behavior"]["comparison"] is None
    assert result.json()["data"]["candidates"] == []
    fifth = sample(4, 100)
    await ingest(client, fifth)
    await ingest(client, fifth)  # idempotent upload is not an extra observation
    ready = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY)
    assert ready.status_code == 200
    data = ready.json()["data"]
    tag = data["tags"][0]
    assert tag["counts"]["total"] == 5
    assert tag["availability"]["behavior"] == "READY"
    assert tag["behavior"]["metrics"]["totalScore"] == {"n": 5, "missing": 0, "median": 60.0, "min": 20.0, "max": 100.0}
    comparison = tag["behavior"]["comparison"]
    assert comparison["earlier"]["n"] == 2
    assert comparison["later"]["n"] == 3
    assert comparison["medianDifference"]["totalScore"] == 50.0
    assert tag["availability"]["planAssociation"] == "UNAVAILABLE"
    assert tag["availability"]["physiology"] == "UNAVAILABLE"
    assert tag["counts"]["rrValid"] == 0  # No qualifying RR facts; behavior remains ready.
    assert "owner" not in ready.text and "planTitle" not in ready.text and "rrRaw" not in ready.text


@pytest.mark.asyncio
async def test_stable_tag_ids_owner_complete_and_half_open_end_time(outcome_client):
    client, app, _ = outcome_client
    values = []
    for tag in (31, 32):
        for day in range(2):
            value = sample(day, tag=tag)
            value["session"]["mainTagNameSnapshot"] = "same name"
            await ingest(client, value)
            values.append(value)
    renamed = sample(2, tag=31)
    renamed["session"]["mainTagNameSnapshot"] = "renamed"
    await ingest(client, renamed)
    pending = sample(3, tag=31)
    pending["expectedRecords"]["events"] = 1
    await ingest(client, pending)
    app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    await ingest(client, sample(0, tag=31))
    app.dependency_overrides.pop(get_focus_owner)
    query = QUERY | {"primary_tag_ids": "32,31", "date_from": "2026-09-30T02:25:00.000Z",
                      "date_to": "2026-10-01T02:25:00.000Z"}
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=query)
    assert response.status_code == 200
    assert [(t["primaryTagId"], t["counts"]["total"]) for t in response.json()["data"]["tags"]] == [(31, 1), (32, 1)]
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "31,32"})
    tags = response.json()["data"]["tags"]
    assert [(t["primaryTagId"], t["label"], t["counts"]["total"]) for t in tags] == [(31, "renamed", 3), (32, "same name", 2)]
    assert (await client.get("/api/v1/focus/tag-report", params=query)).status_code == 401


@pytest.mark.asyncio
async def test_early_end_is_valid_null_is_not_zero_and_versions_do_not_mix(outcome_client):
    client, _, _ = outcome_client
    for day, deviation in enumerate([-60_000, None, 0, 60_000, 120_000]):
        value = sample(day, tag=41)
        value["session"].update(status="ENDED", result="ENDED_EARLY")
        value["behavior"].update(sessionResult="ENDED_EARLY", startDeviationMillis=deviation)
        await ingest(client, value)
    unsupported = sample(0, tag=41)
    unsupported["analysisVersions"]["behavior"] = "future-v2"
    await ingest(client, unsupported)
    insufficient = sample(1, tag=41)
    insufficient["behavior"].update(scoreStatus="INSUFFICIENT_DURATION", totalScore=None,
        effectiveRateScore=None, continuityScore=None, distractionControlScore=None)
    await ingest(client, insufficient)
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "41,42"})
    assert result.status_code == 200
    tag, empty = result.json()["data"]["tags"]
    assert tag["counts"]["behaviorValid"] == 5
    assert tag["counts"]["excluded"] == 2
    assert tag["counts"]["reasonCounts"] == {"NOT_SCORED": 1, "UNSUPPORTED_BEHAVIOR_VERSION": 1}
    assert tag["behavior"]["metrics"]["startDeviationMillis"] == {"n": 4, "missing": 1, "median": 30_000.0, "min": -60_000.0, "max": 120_000.0}
    assert empty["counts"]["total"] == 0 and empty["behavior"]["metrics"] is None


@pytest.mark.asyncio
async def test_plan_snapshot_counts_and_digest_change_independently_of_behavior(outcome_client):
    client, _, _ = outcome_client
    value = sample(0, tag=51)
    await ingest(client, value)
    query = QUERY | {"primary_tag_ids": "51"}
    before = (await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=query)).json()["data"]
    assert before["tags"][0]["counts"]["independentPlans"] == 1
    assert before["tags"][0]["counts"]["unknownPlanOutcomes"] == 1
    result = await client.put("/api/v1/focus/sessions/" + value["clientSessionId"] + "/plan-outcome", headers=HEADERS, json=attachment(value))
    assert result.status_code == 200
    after = (await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=query)).json()["data"]
    assert after["tags"][0]["counts"]["knownPlanOutcomes"] == 1
    assert after["evidence"][0]["planResult"] == "DONE"
    assert before["cohortDigest"] != after["cohortDigest"]
    assert before["tags"][0]["behavior"] == after["tags"][0]["behavior"]


@pytest.mark.asyncio
@pytest.mark.parametrize("change", [
    {"primary_tag_ids": "3,3"}, {"primary_tag_ids": "0"}, {"primary_tag_ids": "1,2,3,4,5,6"},
    {"primary_tag_ids": "9223372036854775808"}, {"date_to": "2026-09-30T00:00:00.000Z"},
    {"date_to": "2027-10-01T00:00:00.000Z"}, {"date_from": "2026-09-30"},
    {"owner_id": "2"}, {"date_from": "2026-09-30T00:00:00+08:00"},
])
async def test_strict_bounded_query(outcome_client, change):
    client, _, _ = outcome_client
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | change)
    assert result.status_code == 422
    assert result.json()["detail"]["errorCode"] == "INVALID_FIELD"


@pytest.mark.asyncio
async def test_feature_disabled_and_repeated_query_rejected(outcome_client, monkeypatch):
    client, _, _ = outcome_client
    repeated = list(QUERY.items()) + [("primary_tag_ids", "3")]
    assert (await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=repeated)).status_code == 422
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", False)
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY)
    assert result.status_code == 503
    assert result.json()["detail"]["errorCode"] == "FEATURE_DISABLED"


@pytest.mark.asyncio
async def test_evidence_is_bounded_and_digest_stable_with_changed_tag_order(outcome_client):
    client, _, _ = outcome_client
    for day in range(21):
        await ingest(client, sample(day % 5, tag=61))
    query = QUERY | {"primary_tag_ids": "62,61"}
    first = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=query)
    assert first.status_code == 200
    data = first.json()["data"]
    assert len(data["evidence"]) == 20
    assert data["evidenceOmitted"] == 1
    second = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=query | {"primary_tag_ids": "61,62"})
    assert second.json()["data"]["cohortDigest"] == data["cohortDigest"]
    assert len(first.content) < 64 * 1024


@pytest.mark.asyncio
async def test_scan_budget_returns_error_not_truncated_success(outcome_client):
    client, _, sessions = outcome_client
    server_id = await ingest(client, sample(0, tag=71))
    # Fixture setup at the external DB boundary: one bulk insert, not 5,000 HTTP calls.
    async with sessions() as db:
        async with db.begin():
            seed = await db.get(FocusSession, server_id)
            values = {column.name: getattr(seed, column.name) for column in FocusSession.__table__.columns if column.name != "id"}
            db.add_all(FocusSession(**(values | {"client_session_id": str(uuid4())})) for _ in range(5000))
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "71"})
    assert result.status_code == 422
    assert result.json()["detail"]["errorCode"] == "RANGE_TOO_BROAD"
    assert "data" not in result.json()


@pytest.mark.asyncio
async def test_invalid_target_denominator_is_excluded_and_pause_facts_are_saved_counts(outcome_client):
    client, _, sessions = outcome_client
    for day in range(5):
        await ingest(client, sample(day, tag=91))
    bad = sample(0, tag=91)
    bad["session"]["targetDurationMillis"] = 0
    bad["behavior"]["targetAchievementRate"] = None
    await ingest(client, bad)
    paused = sample(1, tag=91)
    paused["expectedRecords"]["events"] = 1
    paused["behavior"]["targetAchievementRate"] = None
    value = FocusSessionManifestV1.model_validate(paused)
    async with sessions() as db:
        service = FocusIngestionModule(db)
        await service.put_manifest(OwnerContext(1), value)
        await service.put_chunk(OwnerContext(1), chunk(value, "EVENTS", [event(kind="MANUAL_PAUSE", started="2026-10-01T02:01:00.000Z")]))
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "91"})
    assert result.status_code == 200
    tag = result.json()["data"]["tags"][0]
    assert tag["counts"]["behaviorValid"] == 6
    assert tag["counts"]["reasonCounts"] == {"INVALID_EVALUABLE_DURATION": 1}
    assert tag["behavior"]["metrics"]["manualPauseCount"] == {"n": 6, "missing": 0, "median": 0.0, "min": 0.0, "max": 1.0}
    assert tag["behavior"]["metrics"]["targetAchievementRate"]["missing"] == 1


@pytest.mark.asyncio
async def test_small_tag_keeps_individual_facts_when_large_tag_fills_evidence_budget(outcome_client):
    client, _, _ = outcome_client
    for index in range(21):
        await ingest(client, sample(index % 3, tag=101))
    small_ids = [await ingest(client, sample(4, tag=102)) for _ in range(4)]
    result = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "101,102"})
    assert result.status_code == 200
    data = result.json()["data"]
    assert data["tags"][1]["availability"]["behavior"] == "ACCUMULATING"
    assert {e["serverSessionId"] for e in data["evidence"] if e["primaryTagId"] == 102} == set(small_ids)
    assert len(data["evidence"]) == 20 and data["evidenceOmitted"] == 5
