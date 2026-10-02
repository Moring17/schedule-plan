"""Synthetic focus fixtures and explicitly disposable local MySQL databases."""

import copy
import json
import os
import re
import uuid
from pathlib import Path

import pytest
from alembic import command
from alembic.config import Config
from sqlalchemy.engine import URL
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine
from sqlalchemy.pool import NullPool

from app.config import get_settings
from app.schemas.focus import FocusChunkV1, FocusSessionManifestV1, records_digest

SAMPLES = json.loads((Path(__file__).parent / "fixtures/focus_manifests.json").read_text(encoding="utf-8"))


def manifest_data(index=0, **counts):
    data = copy.deepcopy(SAMPLES[index])
    data["clientSessionId"] = str(uuid.uuid4())
    data["expectedRecords"].update(counts)
    return data


def manifest(index=0, **counts):
    return FocusSessionManifestV1.model_validate(manifest_data(index, **counts))


def event(key="1", *, kind="SESSION_STARTED", started="2026-09-30T02:00:00.000Z"):
    return {"eventKey": key, "type": kind, "source": "APP", "startedAt": started,
            "endedAt": None, "reasonCode": None, "relatedWindowEndedAt": None}


def packet(sequence=0, *, rr=True, received="2026-09-30T02:01:00.123Z"):
    return {"connectionGeneration": 1, "sequenceNo": sequence, "receivedAt": received,
            "heartRateBpm": 76, "rrSource": "DEVICE" if rr else "ABSENT",
            "rrRaw1024": [800, 820] if rr else [], "energyExpended": None, "sensorContact": "DETECTED"}


def window(ended="2026-09-30T02:01:00.000Z", *, sufficient=True, started="2026-09-30T02:00:00.000Z"):
    return {"windowStartedAt": started, "windowEndedAt": ended,
            "meanHeartRateBpm": 76.0, "validRrCount": 60 if sufficient else 1, "totalRrCount": 60,
            "coverage": 1.0 if sufficient else 0.1, "rejectionRatio": 0.0,
            "quality": "SUFFICIENT" if sufficient else "INSUFFICIENT",
            "qualityReasons": [] if sufficient else ["COVERAGE_TOO_LOW", "TOO_FEW_VALID_RR"],
            "rmssdMillis": 28.1 if sufficient else None, "lnRmssd": 3.3358 if sufficient else None,
            "sdnnMillis": 31.2 if sufficient else None, "hrvAlgorithmVersion": "m8d-d1-v1",
            "baselineMeanHeartRateBpm": 76.0 if sufficient else None,
            "baselineLnRmssd": 3.33 if sufficient else None,
            "currentLoadScore": 25.0 if sufficient else None,
            "trend": "BASELINE_RANGE" if sufficient else "WARMING_UP",
            "trendReasons": [] if sufficient else ["NOT_ENOUGH_BASELINE_WINDOWS"],
            "trendAlgorithmVersion": "m8d-d1-load-v1"}


def chunk_data(value, kind, records, index=0, total=1):
    return {"contractVersion": "focus-session-sync.v1", "clientSessionId": value.client_session_id,
            "clientUpdatedAt": value.model_dump(mode="json", by_alias=True)["clientUpdatedAt"],
            "dataType": kind, "chunkIndex": index, "totalChunks": total,
            "recordCount": len(records), "recordsSha256": records_digest(kind, records), "records": records}


def chunk(value, kind, records, index=0, total=1):
    return FocusChunkV1.model_validate(chunk_data(value, kind, records, index, total))


@pytest.fixture(scope="module")
def focus_mysql():
    if os.getenv("RUN_MYSQL_SAFETY_TESTS") != "1":
        pytest.skip("RUN_MYSQL_SAFETY_TESTS=1 required for disposable MySQL")
    import pymysql
    settings = get_settings()
    if settings.MYSQL_HOST not in {"127.0.0.1", "localhost"}:
        pytest.fail("focus safety tests are restricted to local MySQL")
    name = "schedule_plan_test_focus_" + uuid.uuid4().hex
    connection = pymysql.connect(host=settings.MYSQL_HOST, port=settings.MYSQL_PORT,
                                 user=settings.MYSQL_USER, password=settings.MYSQL_PASSWORD,
                                 connect_timeout=3, autocommit=True)
    patch = pytest.MonkeyPatch()
    created = False
    try:
        with connection.cursor() as cursor:
            cursor.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4")
        created = True
        patch.setattr(settings, "MYSQL_DATABASE", name)
        patch.setattr(settings, "DEBUG", False)
        patch.setattr(settings, "HEARTBEAT_SCHEDULER", False)
        patch.setattr(settings, "FOCUS_RAW_RETENTION_SCHEDULER", False)
        command.upgrade(Config("alembic.ini"), "head")
        yield URL.create("mysql+aiomysql", username=settings.MYSQL_USER, password=settings.MYSQL_PASSWORD,
                         host=settings.MYSQL_HOST, port=settings.MYSQL_PORT, database=name)
    finally:
        patch.undo()
        if created:
            assert re.fullmatch(r"schedule_plan_test_focus_[0-9a-f]{32}", name)
            with connection.cursor() as cursor:
                cursor.execute("DROP DATABASE " + name)
        connection.close()


def mysql_sessions(url):
    engine = create_async_engine(url, echo=False, hide_parameters=True, poolclass=NullPool)
    return engine, async_sessionmaker(engine, expire_on_commit=False)
