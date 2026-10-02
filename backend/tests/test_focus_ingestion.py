"""Transaction, idempotency and isolation tests on disposable MySQL."""

import asyncio

import pytest
from sqlalchemy import func, select

from app.models.focus import FocusSession, FocusEvent, FocusHrSample, FocusRrSample, FocusChunkReceipt
from app.schemas.focus import FocusSessionManifestV1
from app.services.focus_ingestion import FocusIngestionModule, FocusError, OwnerContext
from tests.focus_support import focus_mysql, mysql_sessions, manifest, event, packet, window, chunk

OWNER = OwnerContext(1)


@pytest.mark.asyncio
async def test_manifest_chunk_idempotency_and_out_of_order(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest()
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db)
            first = await service.put_manifest(OWNER, value)
            assert first == await service.put_manifest(OWNER, value)
            last = chunk(value, "EVENTS", [event("2")], 1, 2)
            status = await service.put_chunk(OWNER, last)
            assert status["state"] == "PARTIAL"
            assert status == await service.put_chunk(OWNER, last)
            status = await service.put_chunk(OWNER, chunk(value, "EVENTS", [event("1")], 0, 2))
            assert status["state"] == "COMPLETE"
            assert status == await service.get_status(OWNER, value.client_session_id)
            assert status == await service.put_manifest(OWNER, value)
            sid = first["serverSessionId"]
            assert await db.scalar(select(func.count(FocusEvent.id)).where(FocusEvent.focus_session_id == sid)) == 2
            assert await db.scalar(select(func.count(FocusChunkReceipt.id)).where(FocusChunkReceipt.focus_session_id == sid)) == 2
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_revision_replacement_and_finalization(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest()
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db)
            await service.put_manifest(OWNER, value)
            await service.put_chunk(OWNER, chunk(value, "EVENTS", [event("1")], 0, 2))
            data = value.model_dump(mode="json", by_alias=True)
            data["clientUpdatedAt"] = data["session"]["updatedAt"] = "2026-09-30T02:26:00.000Z"
            newer = FocusSessionManifestV1.model_validate(data)
            status = await service.put_manifest(OWNER, newer)
            assert status["domains"]["EVENTS"]["receivedRecords"] == 0
            with pytest.raises(FocusError, match="STALE_CLIENT_REVISION"):
                await service.put_manifest(OWNER, value)
            await service.put_chunk(OWNER, chunk(newer, "EVENTS", [event("1"), event("2")]))
            data["clientUpdatedAt"] = data["session"]["updatedAt"] = "2026-09-30T02:27:00.000Z"
            with pytest.raises(FocusError, match="FINALIZED_SESSION_IMMUTABLE"):
                await service.put_manifest(OWNER, FocusSessionManifestV1.model_validate(data))
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_digest_conflicts_counts_and_atomic_rollback(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest()
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db)
            await service.put_manifest(OWNER, value)
            data = value.model_dump(mode="json", by_alias=True)
            data["session"]["planTitleSnapshot"] = "different synthetic title"
            with pytest.raises(FocusError, match="MANIFEST_DIGEST_CONFLICT"):
                await service.put_manifest(OWNER, FocusSessionManifestV1.model_validate(data))
            with pytest.raises(FocusError, match="COUNT_MISMATCH"):
                await service.put_chunk(OWNER, chunk(value, "EVENTS", [event("1"), event("1")]))
            status = await service.get_status(OWNER, value.client_session_id)
            assert status["domains"]["EVENTS"]["receivedRecords"] == 0
            await service.put_chunk(OWNER, chunk(value, "EVENTS", [event("1")], 0, 2))
            changed = event("1")
            changed["source"] = "USER"
            with pytest.raises(FocusError, match="CHUNK_DIGEST_CONFLICT"):
                await service.put_chunk(OWNER, chunk(value, "EVENTS", [changed], 0, 2))
            with pytest.raises(FocusError, match="COUNT_MISMATCH"):
                await service.put_chunk(OWNER, chunk(value, "EVENTS", [event("2")], 1, 3))
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_owner_isolation_and_missing_manifest(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(events=0)
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db)
            first = await service.put_manifest(OWNER, value)
            with pytest.raises(FocusError, match="MANIFEST_NOT_FOUND"):
                await service.get_status(OwnerContext(2), value.client_session_id)
            with pytest.raises(FocusError, match="MANIFEST_NOT_FOUND"):
                await service.put_chunk(OwnerContext(2), chunk(value, "EVENTS", [event()]))
            second = await service.put_manifest(OwnerContext(2), value)
            assert first["serverSessionId"] != second["serverSessionId"]
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_concurrent_first_manifest_and_chunk(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(events=1)

    async def put_manifest():
        async with sessions() as db:
            return await FocusIngestionModule(db).put_manifest(OWNER, value)

    async def put_chunk():
        async with sessions() as db:
            return await FocusIngestionModule(db).put_chunk(OWNER, chunk(value, "EVENTS", [event()]))

    try:
        results = await asyncio.gather(put_manifest(), put_manifest())
        assert results[0] == results[1]
        results = await asyncio.gather(put_chunk(), put_chunk())
        assert results[0] == results[1]
        async with sessions() as db:
            assert await db.scalar(select(func.count(FocusEvent.id)).where(
                FocusEvent.focus_session_id == results[0]["serverSessionId"])) == 1
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_raw_policy_and_packet_expansion(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=0, hrvWindows=0)
    try:
        async with sessions() as db:
            disabled = FocusIngestionModule(db)
            result = await disabled.put_manifest(OWNER, value)
            assert result["state"] == "COMPLETE"
            assert result["domains"]["SENSOR_PACKETS"] == {
                "expectedRecords": 1, "requiredRecords": 0, "receivedRecords": 0,
                "receivedChunks": [], "state": "RAW_DISABLED"}
            with pytest.raises(FocusError, match="RAW_PHYSIOLOGY_DISABLED"):
                await disabled.put_chunk(OWNER, chunk(value, "SENSOR_PACKETS", [packet()]))
            value = manifest(2, events=0, hrvWindows=0)
            enabled = FocusIngestionModule(db, raw_enabled=True)
            result = await enabled.put_manifest(OWNER, value)
            assert result["state"] == "MANIFEST_ACCEPTED"
            result = await enabled.put_chunk(OWNER, chunk(value, "SENSOR_PACKETS", [packet(received="2026-09-30T04:01:00.123Z")]))
            assert result["state"] == "COMPLETE"
            sid = result["serverSessionId"]
            assert await db.scalar(select(func.count(FocusHrSample.id)).where(FocusHrSample.focus_session_id == sid)) == 1
            rr = list(await db.scalars(select(FocusRrSample.rr_raw_1024).where(
                FocusRrSample.focus_session_id == sid).order_by(FocusRrSample.rr_index)))
            assert rr == [800, 820]
    finally:
        await engine.dispose()


@pytest.mark.parametrize("index", range(4))
@pytest.mark.asyncio
async def test_four_capabilities_finish(focus_mysql, index):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(index)
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db, raw_enabled=True)
            await service.put_manifest(OWNER, value)
            start = value.model_dump(mode="json", by_alias=True)["session"]["startedAt"]
            hour = value.session.started_at.hour
            result = await service.put_chunk(OWNER, chunk(value, "EVENTS", [
                event(str(i), started=start) for i in range(value.expected_records.events)]))
            if value.expected_records.sensor_packets:
                result = await service.put_chunk(OWNER, chunk(value, "SENSOR_PACKETS", [
                    packet(rr=index != 1, received=f"2026-09-30T{hour:02d}:01:00.123Z")]))
            if value.expected_records.hrv_windows:
                records = [window(f"2026-09-30T{hour:02d}:{i+1:02d}:00.000Z", sufficient=index == 2, started=start)
                           for i in range(value.expected_records.hrv_windows)]
                result = await service.put_chunk(OWNER, chunk(value, "HRV_WINDOWS", records))
            assert result["state"] == "COMPLETE"
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_time_and_window_version_rollback(focus_mysql):
    engine, sessions = mysql_sessions(focus_mysql)
    value = manifest(2, events=0, sensorPackets=0, hrvWindows=1)
    try:
        async with sessions() as db:
            service = FocusIngestionModule(db)
            await service.put_manifest(OWNER, value)
            with pytest.raises(FocusError, match="INVALID_FIELD"):
                await service.put_chunk(OWNER, chunk(value, "HRV_WINDOWS", [window()]))
            record = window("2026-09-30T04:01:00.000Z", started="2026-09-30T04:00:00.000Z")
            record["hrvAlgorithmVersion"] = "different-algorithm"
            with pytest.raises(FocusError, match="INVALID_FIELD"):
                await service.put_chunk(OWNER, chunk(value, "HRV_WINDOWS", [record]))
            result = await service.get_status(OWNER, value.client_session_id)
            assert result["domains"]["HRV_WINDOWS"]["receivedRecords"] == 0
    finally:
        await engine.dispose()
