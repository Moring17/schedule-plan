"""Deterministic summaries through the public module, using disposable MySQL."""

from datetime import datetime, timedelta, timezone

import pytest

from app.services.focus_ingestion import FocusError, FocusIngestionModule, OwnerContext
from app.services.focus_statistics import FocusStatisticsService
from app.schemas.focus import FocusSessionManifestV1, timestamp_text
from app.services.focus_retention import FocusRawRetentionModule
from tests.focus_support import focus_mysql, mysql_sessions, manifest, manifest_data, chunk, event, window, packet

OWNER = OwnerContext(1)
GENERATED_AT = datetime(2026, 10, 2, 3, 0, tzinfo=timezone.utc)


async def complete_manifest(db, value, records, *, raw_enabled=False):
    ingestion = FocusIngestionModule(db, raw_enabled=raw_enabled)
    status = await ingestion.put_manifest(OWNER, value)
    for domain, items in records.items():
        status = await ingestion.put_chunk(OWNER, chunk(value, domain, items))
    assert status["state"] == "COMPLETE"
    return status


@pytest.mark.asyncio
async def test_completed_session_preserves_android_facts_and_is_deterministic(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(events=1)
    try:
        async with sessions() as db:
            ingestion = FocusIngestionModule(db)
            await ingestion.put_manifest(OWNER, value)
            status = await ingestion.put_chunk(OWNER, chunk(value, "EVENTS", [event()]))
            service = FocusStatisticsService(db, clock=lambda: GENERATED_AT)
            result = await service.get_focus_session_summary(OWNER, status["serverSessionId"])
            summary = result.model_dump(mode="json", by_alias=True)
            assert summary["summaryVersion"] == "focus-session-summary.v1"
            assert summary["generatedAt"] == "2026-10-02T03:00:00.000Z"
            assert summary["behavior"] == value.model_dump(mode="json", by_alias=True)["behavior"]
            assert summary["session"]["targetAchieved"] is True
            assert summary["analysisVersions"] == {
                "behavior": "m8d-d1-behavior-v1", "hrv": "m8d-d1-v1", "trend": "m8d-d1-load-v1"}
            assert result == await service.get_focus_session_summary(OWNER, status["serverSessionId"])
            assert await ingestion.get_status(OWNER, value.client_session_id) == status
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_generated_time_is_converted_to_utc_not_relabelled(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(events=0)
    local_time = datetime(2026, 10, 2, 11, 0, 0, 123000, tzinfo=timezone(timedelta(hours=8)))
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, {})
            result = await FocusStatisticsService(db, clock=lambda: local_time).get_focus_session_summary(
                OWNER, status["serverSessionId"])
            assert result.model_dump(mode="json", by_alias=True)["generatedAt"] == "2026-10-02T03:00:00.123Z"
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("break_start,break_end,ended_with_session", [
    ("2026-09-30T02:10:00.000Z", "2026-09-30T02:15:00.000Z", False),
    ("2026-09-30T02:20:00.000Z", "2026-09-30T02:25:00.000Z", True),
])
async def test_rest_responses_are_facts_and_plan_completion_is_not_inferred(
    focus_mysql, break_start, break_end, ended_with_session,
):
    engine, sessions = mysql_sessions(focus_mysql)
    data = manifest_data(events=2, localSuggestions=3)
    # Same 5-minute neutral break / 100 score example as Android FocusBehaviorScoreTest.
    data["behavior"].update(evaluableDurationMillis=1200000, effectiveDurationMillis=1200000,
                            longestContinuousDurationMillis=1200000, targetAchievementRate=0.8)
    value = FocusSessionManifestV1.model_validate(data)
    rest_event = event("2", kind="SUGGESTED_BREAK", started=break_start)
    rest_event.update(source="LOCAL_ALGORITHM", endedAt=break_end,
                      reasonCode="LOCAL_REST_SUGGESTION", relatedWindowEndedAt=break_start)
    suggestions = [
        {"windowEndedAt": break_start, "durationMinutes": 5, "generatedAt": break_start,
         "status": "ACCEPTED", "respondedAt": break_start, "source": "LOCAL_ALGORITHM"},
        {"windowEndedAt": "2026-09-30T02:05:00.000Z", "durationMinutes": 5,
         "generatedAt": "2026-09-30T02:05:00.000Z", "status": "PENDING",
         "respondedAt": None, "source": "LOCAL_ALGORITHM"},
        {"windowEndedAt": "2026-09-30T02:02:00.000Z", "durationMinutes": 5,
         "generatedAt": "2026-09-30T02:02:00.000Z", "status": "IGNORED",
         "respondedAt": "2026-09-30T02:03:00.000Z", "source": "LOCAL_ALGORITHM"},
    ]
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, {"EVENTS": [event(), rest_event],
                                                       "LOCAL_SUGGESTIONS": suggestions})
            result = await FocusStatisticsService(db).get_focus_session_summary(OWNER, status["serverSessionId"])
            assert result.interruptions.suggested_break_count == 1
            assert result.interruptions.manual_pause_count == 0
            assert result.session.target_achieved is False
            assert result.behavior.total_score == 100.0
            assert result.session.result == "COMPLETED"
            assert result.plan_outcome.result is None
            assert result.plan_outcome.unavailable_reason == "NOT_CAPTURED_IN_SYNC_V1"
            assert [item.status for item in result.rest_suggestions] == ["IGNORED", "PENDING", "ACCEPTED"]
            assert result.rest_suggestions[1].break_ended_at is None
            assert result.rest_suggestions[1].ended_with_session is None
            assert result.rest_suggestions[2].break_ended_at.isoformat().startswith(break_end[:19])
            assert result.rest_suggestions[2].ended_with_session is ended_with_session
            assert result.data_sources.behavior == "ANDROID_SYNC_MANIFEST"
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_heart_rate_statistics_require_all_retained_packets(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=1, hrvWindows=1, sensorPackets=3)
    packets = [packet(i, received=f"2026-09-30T04:0{i+1}:00.000Z") for i in range(3)]
    for item, bpm in zip(packets, [72, 76, 80]):
        item["heartRateBpm"] = bpm
    records = {"EVENTS": [event(started="2026-09-30T04:00:00.000Z")],
               "HRV_WINDOWS": [window("2026-09-30T04:01:00.000Z", started="2026-09-30T04:00:00.000Z")],
               "SENSOR_PACKETS": packets}
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, records, raw_enabled=True)
            service = FocusStatisticsService(db)
            before = await service.get_focus_session_summary(OWNER, status["serverSessionId"])
            hr = before.physiology.heart_rate
            assert (hr.mean_bpm, hr.min_bpm, hr.max_bpm, hr.unavailable_reason) == (76.0, 72.0, 80.0, None)
            assert (hr.expected_packet_count, hr.retained_packet_count) == (3, 3)
            # Purge one synthetic packet via the real retention module, not direct SQL.
            await FocusRawRetentionModule(db).purge_expired(datetime(2026, 9, 30, 4, 2, tzinfo=timezone.utc))
            after = await service.get_focus_session_summary(OWNER, status["serverSessionId"])
            hr = after.physiology.heart_rate
            assert (hr.mean_bpm, hr.min_bpm, hr.max_bpm) == (None, None, None)
            assert (hr.retained_packet_count, hr.unavailable_reason) == (2, "RAW_SAMPLES_NOT_RETAINED")
            assert after.behavior == before.behavior
            assert after.physiology.latest_rmssd_millis == 28.1
            assert after.sync == before.sync
            assert "rrRaw1024" not in after.model_dump_json(by_alias=True)
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("index,capability", list(enumerate(["NONE", "BPM_ONLY", "RR_VALID", "RR_INSUFFICIENT"])))
async def test_four_capabilities_preserve_nulls_and_raw_disabled_is_not_no_sensor(focus_mysql, index, capability):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(index, events=1, hrvWindows=0 if index == 0 else 1)
    started = timestamp_text(value.session.started_at)
    records = {"EVENTS": [event(started=started)]}
    if index:
        record = window(timestamp_text(value.session.ended_at), started=started, sufficient=index == 2)
        record["qualityReasons"] = value.physiology_summary.latest_quality_reasons
        records["HRV_WINDOWS"] = [record]
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, records)
            result = await FocusStatisticsService(db).get_focus_session_summary(OWNER, status["serverSessionId"])
            summary = result.model_dump(mode="json", by_alias=True)
            physiology = summary["physiology"]
            for key, expected in value.model_dump(mode="json", by_alias=True)["physiologySummary"].items():
                assert physiology[key] == expected
            assert physiology["capability"] == capability
            assert physiology["heartRate"]["meanBpm"] is None
            assert physiology["heartRate"]["unavailableReason"] == ("NO_SENSOR_SAMPLES" if index == 0 else "RAW_DISABLED")
            assert summary["sync"]["domains"]["SENSOR_PACKETS"]["state"] == "RAW_DISABLED"
            assert physiology["windowQualityCounts"] == {
                "sufficient": 1 if index == 2 else 0,
                "insufficient": 1 if index in (1, 3) else 0}
            if index == 3:
                assert summary["behavior"]["totalScore"] is None
                assert physiology["latestTrendReasons"] == ["NOT_ENOUGH_BASELINE_WINDOWS"]
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_only_owner_can_read_fully_ingested_sessions(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(events=1)
    try:
        async with sessions() as db:
            ingestion = FocusIngestionModule(db)
            status = await ingestion.put_manifest(OWNER, value)
            service = FocusStatisticsService(db)
            sid = status["serverSessionId"]
            with pytest.raises(FocusError, match="SESSION_NOT_COMPLETE") as partial:
                await service.get_focus_session_summary(OWNER, sid)
            assert (partial.value.status, partial.value.retryable) == (409, True)
            for owner, session_id in ((OwnerContext(2), sid), (OWNER, 2**63 - 1)):
                with pytest.raises(FocusError, match="SESSION_NOT_FOUND") as missing:
                    await service.get_focus_session_summary(owner, session_id)
                assert missing.value.status == 404
            for invalid in (0, -1, True, "1", 2**63):
                with pytest.raises(FocusError, match="INVALID_FIELD"):
                    await service.get_focus_session_summary(OWNER, invalid)
            await ingestion.put_chunk(OWNER, chunk(value, "EVENTS", [event()]))
            assert (await service.get_focus_session_summary(OWNER, sid)).server_session_id == sid
    finally:
        await engine.dispose()


@pytest.mark.asyncio
@pytest.mark.parametrize("kind,total,effective,longest,abnormal_count,abnormal_duration,score", [
    ("ABNORMAL_EXIT", 1200000, 900000, 600000, 1, 300000, 69.5),
    ("MANUAL_PAUSE", 300000, 0, 0, 0, 0, 0.0),
])
async def test_android_d5_golden_scores_are_forwarded_not_recalculated(
    focus_mysql, kind, total, effective, longest, abnormal_count, abnormal_duration, score,
):
    engine, sessions = mysql_sessions(focus_mysql)
    data = manifest_data(events=1)
    start = datetime(2026, 9, 30, 2, tzinfo=timezone.utc)
    end = timestamp_text(start + timedelta(milliseconds=total))
    data["session"].update(endedAt=end, updatedAt=end, plannedStartAt=None)
    data["clientUpdatedAt"] = end
    data["behavior"].update(totalDurationMillis=total, evaluableDurationMillis=total,
                            effectiveDurationMillis=effective, longestContinuousDurationMillis=longest,
                            abnormalExitCount=abnormal_count, abnormalExitDurationMillis=abnormal_duration,
                            startDeviationMillis=None, targetAchievementRate=effective / 1500000,
                            effectiveRateScore=75.0 if kind == "ABNORMAL_EXIT" else 0.0,
                            continuityScore=66.66666666666666 if kind == "ABNORMAL_EXIT" else 0.0,
                            distractionControlScore=65.0 if kind == "ABNORMAL_EXIT" else 0.0, totalScore=score)
    value = FocusSessionManifestV1.model_validate(data)
    exclusion = event(kind=kind, started="2026-09-30T02:10:00.000Z" if kind == "ABNORMAL_EXIT" else timestamp_text(start))
    exclusion["endedAt"] = "2026-09-30T02:15:00.000Z" if kind == "ABNORMAL_EXIT" else end
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, {"EVENTS": [exclusion]})
            result = await FocusStatisticsService(db).get_focus_session_summary(OWNER, status["serverSessionId"])
            assert result.behavior.total_score == score
            assert result.behavior.effective_duration_millis == effective
            assert result.behavior.start_deviation_millis is None
            assert result.interruptions.abnormal_exit_count == abnormal_count
            assert result.interruptions.manual_pause_count == (1 if kind == "MANUAL_PAUSE" else 0)
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_latest_bad_window_does_not_fall_back_to_an_older_good_window(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    data = manifest_data(2, events=0, hrvWindows=2)
    data["physiologySummary"].update(
        latestQuality="INSUFFICIENT", latestQualityReasons=["COVERAGE_TOO_LOW", "TOO_FEW_VALID_RR"],
        latestRmssdMillis=None, latestSdnnMillis=None, latestLoadScore=None,
        latestTrend="WARMING_UP", baselineAvailable=False)
    value = FocusSessionManifestV1.model_validate(data)
    records = [window("2026-09-30T04:01:00.000Z", started="2026-09-30T04:00:00.000Z"),
               window("2026-09-30T04:02:00.000Z", started="2026-09-30T04:01:00.000Z", sufficient=False)]
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, {"HRV_WINDOWS": records})
            result = await FocusStatisticsService(db).get_focus_session_summary(OWNER, status["serverSessionId"])
            assert result.physiology.capability == "RR_VALID"
            assert result.physiology.latest_rmssd_millis is None
            assert result.physiology.latest_load_score is None
            assert result.physiology.latest_trend_reasons == ["NOT_ENOUGH_BASELINE_WINDOWS"]
            assert result.physiology.window_quality_counts.model_dump() == {"sufficient": 1, "insufficient": 1}
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_no_target_does_not_turn_unknown_achievement_into_false(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    data = manifest_data(events=0)
    data["session"]["targetDurationMillis"] = 0
    data["behavior"]["targetAchievementRate"] = None
    value = FocusSessionManifestV1.model_validate(data)
    try:
        async with sessions() as db:
            status = await complete_manifest(db, value, {})
            result = await FocusStatisticsService(db).get_focus_session_summary(OWNER, status["serverSessionId"])
            assert result.session.target_achieved is None
            assert result.behavior.target_achievement_rate is None
    finally:
        await engine.dispose()
