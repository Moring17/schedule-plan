"""Frozen v1 fixtures and invalid transport semantics."""

import hashlib
import json

import pytest
from pydantic import ValidationError

from app.schemas.focus import (
    FocusSessionManifestV1, FocusChunkV1, SensorPacketRecord, HrvWindowRecord,
    SensorGapRecord, LocalSuggestionRecord, records_digest, JsonFloat,
)
from tests.focus_support import SAMPLES, manifest, manifest_data, event, packet, window, chunk_data


@pytest.mark.parametrize("data", SAMPLES)
def test_all_frozen_samples_roundtrip(data):
    value = FocusSessionManifestV1.model_validate(data)
    assert value.model_dump(mode="json", by_alias=True) == data
    assert value.client_updated_at.microsecond % 1000 == 0


@pytest.mark.parametrize("mutation", [
    lambda d: d.update(ownerId=1),
    lambda d: d.update(serverSessionId=123),
    lambda d: d.update(clientSessionId=d["clientSessionId"].upper()),
    lambda d: d.update(clientUpdatedAt="2026-09-30T02:25:00Z"),
    lambda d: d["session"].update(status="FOCUSING"),
    lambda d: d["session"].update(endedAt="2026-09-29T02:25:00.000Z"),
    lambda d: d["behavior"].update(totalScore=float("nan")),
    lambda d: d["behavior"].update(totalDurationMillis=True),
    lambda d: d["behavior"].update(totalScore=101),
    lambda d: d["behavior"].update(scoreStatus="INSUFFICIENT_DURATION"),
    lambda d: d["behavior"].update(effectiveDurationMillis=2000000),
    lambda d: d["physiologySummary"].update(latestRmssdMillis=1.0),
    lambda d: d["physiologySummary"].update(unavailableReasons=["UNKNOWN"]),
])
def test_invalid_manifest(mutation):
    data = manifest_data()
    mutation(data)
    with pytest.raises(ValidationError):
        FocusSessionManifestV1.model_validate(data)


def test_packet_and_window_null_rules():
    data = packet()
    data["rrSource"] = "ABSENT"
    with pytest.raises(ValidationError):
        SensorPacketRecord.model_validate(data)
    data = window(sufficient=False)
    data["rmssdMillis"] = 3.0
    with pytest.raises(ValidationError):
        HrvWindowRecord.model_validate(data)
    with pytest.raises(ValidationError):
        SensorGapRecord.model_validate({"gapKey": "1", "startedAt": "2026-09-30T02:00:00.000Z",
                                       "endedAt": None, "reasonCode": "OTHER"})
    with pytest.raises(ValidationError):
        LocalSuggestionRecord.model_validate({"windowEndedAt": "2026-09-30T02:01:00.000Z",
            "durationMinutes": 5, "generatedAt": "2026-09-30T02:01:00.000Z",
            "status": "ACCEPTED", "respondedAt": None, "source": "LOCAL_ALGORITHM"})


def test_chunk_digest_and_limits():
    value = manifest()
    records = [event(str(i)) for i in range(250)]
    data = chunk_data(value, "EVENTS", records)
    assert FocusChunkV1.model_validate(data).record_count == 250
    data["records"][0]["source"] = "USER"
    with pytest.raises(ValidationError):
        FocusChunkV1.model_validate(data)
    data = chunk_data(value, "EVENTS", [event(str(i)) for i in range(251)])
    with pytest.raises(ValidationError):
        FocusChunkV1.model_validate(data)


def test_digest_is_independent_of_object_key_order():
    record = packet()
    reversed_record = dict(reversed(list(record.items())))
    assert records_digest("SENSOR_PACKETS", [record]) == records_digest("SENSOR_PACKETS", [reversed_record])
    assert records_digest("SENSOR_PACKETS", [record]) == "8139dd91f71480bf6e646259c635b4ba08d2a9b760631397b5f979c34da1549a"


def test_android_float_wire_tokens_preserved():
    record = window()
    record["rmssdMillis"] = 0.00001
    body = json.dumps([record], separators=(",", ":")).replace("1e-05", "1.0E-5")
    parsed = json.loads(body, parse_float=JsonFloat)
    assert records_digest("HRV_WINDOWS", parsed) == hashlib.sha256(body.encode()).hexdigest()
    HrvWindowRecord.model_validate(parsed[0])
