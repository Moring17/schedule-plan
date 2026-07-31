"""基础健康检查测试（不依赖数据库）。"""

from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health() -> None:
    resp = client.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


def test_openapi_docs() -> None:
    resp = client.get("/docs")
    assert resp.status_code == 200
