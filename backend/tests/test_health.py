"""基础健康检查测试。"""

from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health() -> None:
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json()["status"] == "ok"
    assert resp.json()["db"] is True


def test_openapi_docs() -> None:
    resp = client.get("/docs")
    assert resp.status_code == 200
