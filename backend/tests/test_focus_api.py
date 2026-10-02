"""Focus HTTP errors and real ingestion through the same router adapter."""

import hashlib
import json

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.config import get_settings
from app.database import get_db
from app.routers.focus import router, focus_error_handler, MAX_BODY_BYTES
from app.security import api_key_middleware
from app.services.focus_ingestion import FocusError
from tests.focus_support import focus_mysql, mysql_sessions, manifest_data, manifest, chunk_data, event, packet, window


def application():
    app = FastAPI()
    app.middleware("http")(api_key_middleware)
    app.include_router(router)
    app.add_exception_handler(FocusError, focus_error_handler)
    return app


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    return TestClient(application())


HEADERS = {"X-API-Key": "synthetic-focus-key"}


def test_key_fail_closed(client, monkeypatch):
    path = "/api/v1/focus/sessions/018f0000-0000-7000-8000-000000000001/sync-status"
    for headers in ({}, {"X-API-Key": "wrong"}):
        response = client.get(path, headers=headers)
        assert response.status_code == 401
        assert response.json()["detail"]["errorCode"] == "AUTH_REQUIRED"
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "")
    assert client.get(path).status_code == 401


@pytest.mark.parametrize("mutation,status,code", [
    (lambda d: d.update(contractVersion="v0"), 426, "UNSUPPORTED_CONTRACT_VERSION"),
    (lambda d: d.update(ownerId=1), 422, "INVALID_FIELD"),
    (lambda d: d["session"].update(planTitleSnapshot="sensitive synthetic marker", status="FOCUSING"), 422, "UNSUPPORTED_ENUM_VALUE"),
])
def test_safe_validation(client, mutation, status, code):
    data = manifest_data()
    mutation(data)
    response = client.put("/api/v1/focus/sessions/" + data["clientSessionId"], headers=HEADERS, json=data)
    assert response.status_code == status
    assert response.json()["detail"]["errorCode"] == code
    assert "sensitive synthetic marker" not in response.text


def test_payload_limit_before_json_parse(client):
    data = manifest_data()
    path = "/api/v1/focus/sessions/" + data["clientSessionId"]
    response = client.put(path, headers=HEADERS, content=b"x" * (MAX_BODY_BYTES + 1))
    assert response.status_code == 413
    assert response.json()["detail"]["errorCode"] == "PAYLOAD_TOO_LARGE"
    # No Content-Length: the streaming check still enforces the hard limit.
    response = client.put(path, headers=HEADERS,
                          content=iter([b"x" * MAX_BODY_BYTES, b"x"]))
    assert response.status_code == 413
    assert client.put(path, headers=HEADERS, content=b"x" * MAX_BODY_BYTES).status_code == 422


def test_duplicate_keys_nonfinite_and_path_mismatch(client):
    data = manifest_data()
    path = "/api/v1/focus/sessions/" + data["clientSessionId"]
    for body in ('{"contractVersion":"focus-session-sync.v1","contractVersion":"v0"}',
                 '{"number":NaN}', '{"number":Infinity}', '[]'):
        assert client.put(path, headers=HEADERS, content=body).status_code == 422
    other_path = "/api/v1/focus/sessions/018f0000-0000-7000-8000-000000000001"
    assert client.put(other_path, headers=HEADERS, json=data).status_code == 422


@pytest.mark.asyncio
async def test_real_api_roundtrip_and_errors(focus_mysql, monkeypatch):
    monkeypatch.setattr(get_settings(), "API_SHARED_KEY", "synthetic-focus-key")
    monkeypatch.setattr(get_settings(), "FOCUS_RAW_PHYSIOLOGY_ENABLED", False)
    engine, sessions = mysql_sessions(focus_mysql)
    app = application()

    async def db_override():
        async with sessions() as db:
            yield db

    app.dependency_overrides[get_db] = db_override
    data = manifest_data(events=1)
    value = manifest(events=1)
    # Use the same UUID for manifest and chunk.
    data = value.model_dump(mode="json", by_alias=True)
    path = "/api/v1/focus/sessions/" + value.client_session_id
    try:
        async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://synthetic") as client:
            response = await client.get(path + "/sync-status", headers=HEADERS)
            assert response.status_code == 404
            response = await client.put(path, headers=HEADERS, json=data)
            assert response.status_code == 200
            assert response.json()["code"] == 200
            response = await client.put(path + "/chunks/EVENTS/0", headers=HEADERS,
                                        json=chunk_data(value, "EVENTS", [event()]))
            assert response.status_code == 200
            assert response.json()["data"]["state"] == "COMPLETE"
            same = await client.get(path + "/sync-status", headers=HEADERS)
            assert same.json()["data"] == response.json()["data"]
            data["session"]["planTitleSnapshot"] = "new synthetic title"
            response = await client.put(path, headers=HEADERS, json=data)
            assert response.status_code == 409
            assert response.json()["detail"]["errorCode"] == "MANIFEST_DIGEST_CONFLICT"
            response = await client.put(path + "/chunks/SENSOR_PACKETS/0", headers=HEADERS,
                                        json=chunk_data(value, "SENSOR_PACKETS", [packet()]))
            assert response.status_code == 403
    finally:
        await engine.dispose()


def test_safe_retryable_error(client):
    from app.routers.focus import get_ingestion

    class UnavailableService:
        async def get_status(self, *_):
            raise FocusError("SERVER_UNAVAILABLE", 503, retryable=True)

    client.app.dependency_overrides[get_ingestion] = lambda: UnavailableService()
    response = client.get("/api/v1/focus/sessions/018f0000-0000-7000-8000-000000000001/sync-status", headers=HEADERS)
    assert response.status_code == 503
    assert response.json()["detail"]["retryable"] is True


def test_openapi_requests_and_status_are_documented(client):
    schema = client.get("/openapi.json").json()
    route = schema["paths"]["/api/v1/focus/sessions/{client_id}"]["put"]
    manifest_schema = route["requestBody"]["content"]["application/json"]["schema"]
    assert "physiologySummary" in manifest_schema["properties"]
    assert manifest_schema["additionalProperties"] is False
    assert "FocusSyncStatus" in schema["components"]["schemas"]


def test_android_numeric_digest_through_http(client):
    from app.routers.focus import get_ingestion

    class CaptureService:
        async def put_chunk(self, owner, value):
            assert value.records[0]["rmssdMillis"] == 0.00001
            raise FocusError("MANIFEST_NOT_FOUND", 404)

    client.app.dependency_overrides[get_ingestion] = lambda: CaptureService()
    value = manifest(2)
    record = window()
    record["rmssdMillis"] = 0.00001
    records_text = json.dumps([record], separators=(",", ":")).replace("1e-05", "1.0E-5")
    data = chunk_data(value, "HRV_WINDOWS", [record])
    data["recordsSha256"] = hashlib.sha256(records_text.encode()).hexdigest()
    body = json.dumps(data, separators=(",", ":")).replace("1e-05", "1.0E-5")
    response = client.put("/api/v1/focus/sessions/" + value.client_session_id + "/chunks/HRV_WINDOWS/0",
                          headers=HEADERS, content=body)
    assert response.status_code == 404  # Reached service; digest/schema accepted.
