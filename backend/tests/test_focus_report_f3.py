"""F3 facts through the authenticated report seam and disposable real MySQL."""
import pytest
from datetime import datetime, timedelta
from app.config import get_settings
from tests.focus_support import focus_mysql
from tests.focus_support import window, chunk_data, event
from app.schemas.focus import FocusSessionManifestV1
from tests.test_focus_plan_outcome import outcome_client, attachment
from tests.test_focus_api import HEADERS
from tests.test_focus_tag_report import sample, ingest, QUERY

@pytest.fixture(autouse=True)
def enable_report(monkeypatch):
    monkeypatch.setattr(get_settings(), "FOCUS_LONGITUDINAL_ENABLED", True)

async def plan_session(client, day, score, plan_id, result, tag=201):
    value = sample(day, score, tag)
    value["session"]["planServerId"] = plan_id
    await ingest(client, value)
    if result is not None:
        body = attachment(value) | {"result": result}
        if result == "UNKNOWN":
            body["unavailableReason"] = "UNRECOGNIZED_PLAN_STATUS"
        saved = await client.put("/api/v1/focus/sessions/" + value["clientSessionId"] + "/plan-outcome", headers=HEADERS, json=body)
        assert saved.status_code == 200, saved.text
    return value

async def report(client, tag):
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": str(tag)})
    assert response.status_code == 200, response.text
    return response.json()["data"]

async def rr_session(client, day, heart_rate, tag=211, windows=None, events=None, gaps=None, version="m8d-d1-v1"):
    value = sample(day, 20 + day * 10, tag)
    start = datetime.fromisoformat(value["session"]["startedAt"].replace("Z", "+00:00"))
    def at(seconds):
        return (start + timedelta(seconds=seconds)).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    records = windows if windows is not None else [
        window(started=at(0), ended=at(60)), window(started=at(60), ended=at(120))]
    for record in records:
        record.setdefault("meanHeartRateBpm", heart_rate)
        record["hrvAlgorithmVersion"] = version
    if windows is None:
        for record in records:
            record.update(meanHeartRateBpm=heart_rate, lnRmssd=3.0 + day / 10,
                          rmssdMillis=20.0 + day, sdnnMillis=30.0 + day)
    value["analysisVersions"]["hrv"] = version
    value["expectedRecords"].update(hrvWindows=len(records), events=len(events or []), sensorGaps=len(gaps or []))
    value["physiologySummary"].update(capability="RR_VALID", unavailableReasons=[], latestQuality="SUFFICIENT",
        latestMeanHeartRateBpm=heart_rate, latestRmssdMillis=20.0, latestSdnnMillis=30.0,
        latestLoadScore=25.0, latestTrend="BASELINE_RANGE", baselineAvailable=True)
    server_id = await ingest(client, value)
    model = FocusSessionManifestV1.model_validate(value)
    for kind, rows in [("HRV_WINDOWS", records), ("EVENTS", events or []), ("SENSOR_GAPS", gaps or [])]:
        if rows:
            total = (len(rows) + 249) // 250
            for index in range(total):
                result = await client.put("/api/v1/focus/sessions/" + value["clientSessionId"] + "/chunks/" + kind + "/" + str(index),
                    headers=HEADERS, json=chunk_data(model, kind, rows[index * 250:(index + 1) * 250], index, total))
                assert result.status_code == 200, result.text
    return server_id, value

@pytest.mark.asyncio
async def test_repeated_plan_uses_latest_snapshot_and_one_paired_behavior_median(outcome_client):
    client, _, _ = outcome_client
    # Plan 801: 20 then 80 -> one paired median 50, latest TODO not first DONE.
    await plan_session(client, 0, 20, 801, "DONE")
    await plan_session(client, 1, 80, 801, "TODO")
    for plan_id, score, result in [(802, 30, "DONE"), (803, 70, "DONE"), (804, 10, "TODO")]:
        await plan_session(client, 2, score, plan_id, result)
    before = (await report(client, 201))["tags"][0]
    assert before["availability"]["behavior"] == "READY"
    assert before["availability"]["planAssociation"] == "ACCUMULATING"
    assert before["planAssociation"]["counts"]["paired"] == 4
    assert before["planAssociation"]["difference"] is None
    await plan_session(client, 3, 90, 805, "IN_PROGRESS")
    data = await report(client, 201)
    association = data["tags"][0]["planAssociation"]
    assert data["tags"][0]["availability"]["planAssociation"] == "READY"
    assert association["counts"]["paired"] == 5
    assert association["done"]["median"] == 50.0  # 30,70
    assert association["notDone"]["median"] == 50.0  # 10,50,90
    assert association["difference"] == 0.0
    assert association["basis"] == "TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL"


@pytest.mark.asyncio
async def test_rr_threshold_is_sessions_not_windows_and_reference_uses_only_past(outcome_client):
    client, _, _ = outcome_client
    for day, hr in enumerate([60, 70, 80, 90]):
        windows = None
        if day == 0:
            windows = [window(started=f"2026-09-30T02:{minute:02d}:00.000Z",
                              ended=f"2026-09-30T02:{minute + 1:02d}:00.000Z") | {"meanHeartRateBpm": 60.0}
                       for minute in range(10)]
        await rr_session(client, day, hr, windows=windows)
    four = (await report(client, 211))["tags"][0]
    assert four["counts"]["rrValid"] == 4
    assert four["availability"]["physiology"] == "ACCUMULATING"
    assert four["physiology"]["metrics"] is None
    await rr_session(client, 4, 100)
    five = await report(client, 211)
    tag = five["tags"][0]
    assert tag["counts"]["rrValid"] == 5
    assert tag["availability"]["physiology"] == "READY"
    assert tag["physiology"]["metrics"]["meanHeartRateBpm"]["median"] == 80.0
    assert tag["physiology"]["metrics"]["meanHeartRateBpm"]["n"] == 5
    assert tag["physiology"]["behaviorComparison"]["medianDifference"]["meanHeartRateBpm"] == 25.0
    sixth_id, _ = await rr_session(client, 5, 110)
    six = await report(client, 211)
    evidence = next(e for e in six["evidence"] if e["serverSessionId"] == sixth_id)
    reference = evidence["historicalReference"]
    assert reference["state"] == "READY" and reference["n"] == 5
    assert reference["metrics"]["meanHeartRateBpm"]["median"] == 80.0
    assert reference["difference"]["meanHeartRateBpm"] == 30.0
    first = next(e for e in six["evidence"] if e["endedAt"].startswith("2026-09-30"))
    assert first["historicalReference"]["state"] == "ACCUMULATING"
    assert first["historicalReference"]["n"] == 0
    await rr_session(client, 6, 120)
    future = await client.get("/api/v1/focus/tag-report", headers=HEADERS,
        params=QUERY | {"primary_tag_ids": "211", "date_to": "2026-10-08T00:00:00.000Z"})
    assert future.status_code == 200
    same_point = next(e for e in future.json()["data"]["evidence"] if e["serverSessionId"] == sixth_id)
    assert same_point["historicalReference"] == reference
    await rr_session(client, 5, 105)  # concurrent peer ends after the current session began
    overlapping = await client.get("/api/v1/focus/tag-report", headers=HEADERS,
        params=QUERY | {"primary_tag_ids": "211", "date_to": "2026-10-08T00:00:00.000Z"})
    assert next(e for e in overlapping.json()["data"]["evidence"] if e["serverSessionId"] == sixth_id)["historicalReference"] == reference


@pytest.mark.asyncio
async def test_unknown_cancelled_and_later_behavior_do_not_inflate_paired_plans(outcome_client):
    client, _, _ = outcome_client
    await plan_session(client, 0, 20, 821, "DONE", tag=221)
    await plan_session(client, 4, 100, 821, None, tag=221)  # behavior after selected observation is not paired
    await plan_session(client, 1, 90, 822, "CANCELLED", tag=221)
    await plan_session(client, 1, 80, 823, "UNKNOWN", tag=221)
    await plan_session(client, 2, 30, 824, None, tag=221)  # COMPLETED is not evidence of plan DONE
    await plan_session(client, 2, 40, 825, "TODO", tag=221)
    await plan_session(client, 3, 60, 826, "IN_PROGRESS", tag=221)
    await plan_session(client, 3, 80, 827, "DONE", tag=221)
    await plan_session(client, 3, 100, 828, "TODO", tag=221)
    tag = (await report(client, 221))["tags"][0]
    association = tag["planAssociation"]
    assert association["counts"]["paired"] == 5
    assert association["counts"]["cancelled"] == 1 and association["counts"]["unknown"] == 2
    assert association["done"]["median"] == 50.0  # 20 and 80, not (20+100)/2
    assert association["notDone"]["median"] == 60.0
    assert association["difference"] == -10.0


@pytest.mark.asyncio
@pytest.mark.parametrize("bad", ["overlap", "pause", "open_pause", "high_hr", "coverage", "rejection", "rr_count", "quality_reason", "sensor_gap", "window_duration"])
async def test_capability_does_not_override_window_quality_or_focus_timeline(outcome_client, bad):
    client, _, _ = outcome_client
    tag_id = 230 + ["overlap", "pause", "open_pause", "high_hr", "coverage", "rejection", "rr_count", "quality_reason", "sensor_gap", "window_duration"].index(bad)
    records = [window(started="2026-09-30T02:00:00.000Z", ended="2026-09-30T02:01:00.000Z"),
               window(started="2026-09-30T02:01:00.000Z", ended="2026-09-30T02:02:00.000Z")]
    events = None
    gaps = None
    if bad == "overlap":
        records[1].update(windowStartedAt="2026-09-30T02:00:30.000Z", windowEndedAt="2026-09-30T02:01:30.000Z")
    elif bad in {"pause", "open_pause"}:
        events = [event(kind="MANUAL_PAUSE", started="2026-09-30T02:01:00.000Z")]
        if bad == "pause":
            events[0]["endedAt"] = "2026-09-30T02:02:00.000Z"
    elif bad == "high_hr":
        records[1]["meanHeartRateBpm"] = 121.0
    elif bad == "coverage":
        records[1]["coverage"] = .69
    elif bad == "rejection":
        records[1]["rejectionRatio"] = .21
    elif bad == "rr_count":
        records[1]["validRrCount"] = 29
    elif bad == "quality_reason":
        records[1]["qualityReasons"] = ["SENSOR_GAP"]
    elif bad == "sensor_gap":
        gaps = [{"gapKey": "1", "startedAt": "2026-09-30T02:01:00.000Z", "endedAt": "2026-09-30T02:02:00.000Z", "reasonCode": "DISCONNECTED"}]
    else:
        records[1]["windowEndedAt"] = "2026-09-30T02:02:01.000Z"
    await rr_session(client, 0, 76, tag=tag_id, windows=records, events=events, gaps=gaps)
    tag = (await report(client, tag_id))["tags"][0]
    assert tag["counts"]["rrCapability"] == 1
    assert tag["counts"]["rrValid"] == 0
    assert tag["counts"]["behaviorValid"] == 1
    assert tag["physiology"]["metrics"] is None
    assert tag["physiology"]["reasonCounts"] == {"NEED_TWO_NONOVERLAPPING_WINDOWS": 1}
    assert sum(tag["physiology"]["windowExclusionCounts"].values()) == 1


@pytest.mark.asyncio
async def test_plan_no_result_variation_returns_specific_reason_not_difference(outcome_client):
    client, _, _ = outcome_client
    for day in range(5):
        await plan_session(client, day, 20 + day * 10, 850 + day, "DONE", tag=241)
    tag = (await report(client, 241))["tags"][0]
    assert tag["availability"]["planAssociation"] == "UNAVAILABLE"
    assert tag["planAssociation"]["unavailableReason"] == "NO_PLAN_RESULT_VARIATION"
    assert tag["planAssociation"]["difference"] is None


@pytest.mark.asyncio
async def test_small_plan_group_does_not_enable_association(outcome_client):
    client, _, _ = outcome_client
    for day in range(5):
        await plan_session(client, day, 20 + day * 10, 870 + day, "DONE" if day == 0 else "TODO", tag=242)
    tag = (await report(client, 242))["tags"][0]
    assert tag["availability"]["planAssociation"] == "ACCUMULATING"
    assert tag["planAssociation"]["unavailableReason"] == "NEED_TWO_PLANS_PER_GROUP"
    assert tag["planAssociation"]["done"] is None


@pytest.mark.asyncio
async def test_unsupported_rr_version_does_not_enter_supported_reference(outcome_client):
    client, _, _ = outcome_client
    for day in range(5):
        await rr_session(client, day, 80, tag=251, version="future-hrv-v2")
    await rr_session(client, 5, 90, tag=251)
    tag = (await report(client, 251))["tags"][0]
    assert tag["counts"]["behaviorValid"] == 6
    assert tag["counts"]["rrCapability"] == 6 and tag["counts"]["rrValid"] == 1
    assert tag["physiology"]["reasonCounts"] == {"UNSUPPORTED_HRV_VERSION": 5}
    assert tag["physiology"]["versionCounts"] == {"future-hrv-v2": 5, "m8d-d1-v1": 1}


@pytest.mark.asyncio
async def test_other_owner_and_tag_do_not_supply_historical_reference(outcome_client):
    from app.routers.focus import get_focus_owner
    from app.services.focus_ingestion import OwnerContext
    client, app, _ = outcome_client
    app.dependency_overrides[get_focus_owner] = lambda: OwnerContext(2)
    for day in range(5):
        await rr_session(client, day, 70, tag=261)
    app.dependency_overrides.pop(get_focus_owner)
    for day in range(5):
        await rr_session(client, day, 70, tag=262)
    current_id, _ = await rr_session(client, 5, 80, tag=261)
    data = await report(client, 261)
    assert data["tags"][0]["counts"]["rrValid"] == 1
    current = next(e for e in data["evidence"] if e["serverSessionId"] == current_id)
    assert current["historicalReference"]["n"] == 0
    assert current["historicalReference"]["metrics"] is None


@pytest.mark.asyncio
async def test_accumulating_rr_sessions_keep_individual_facts_in_large_behavior_cohort(outcome_client):
    client, _, _ = outcome_client
    for index in range(21):
        await ingest(client, sample(index % 3, tag=271))
    rr_ids = [(await rr_session(client, 4, 80, tag=271))[0] for _ in range(4)]
    data = await report(client, 271)
    assert data["tags"][0]["counts"]["rrValid"] == 4
    assert {e["serverSessionId"] for e in data["evidence"] if e["rrSummary"] is not None} == set(rr_ids)
    assert len(data["evidence"]) == 20 and data["evidenceOmitted"] == 5


@pytest.mark.asyncio
async def test_derived_read_budget_does_not_truncate_rr_success(outcome_client):
    client, _, _ = outcome_client
    events = [event(str(index), kind="MANUAL_PAUSE", started="2026-09-30T02:10:00.000Z") for index in range(20_001)]
    await rr_session(client, 0, 80, tag=281, events=events)
    response = await client.get("/api/v1/focus/tag-report", headers=HEADERS, params=QUERY | {"primary_tag_ids": "281"})
    assert response.status_code == 422
    assert response.json()["detail"]["errorCode"] == "RANGE_TOO_BROAD"
    assert "data" not in response.json()
