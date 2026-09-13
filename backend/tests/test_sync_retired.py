"""The legacy full-replacement sync endpoint must stay retired."""

from fastapi.testclient import TestClient

from app.database import get_db
from app.main import app


class DatabaseAccessProbe:
    def __init__(self) -> None:
        self.calls = 0

    async def execute(self, *_args, **_kwargs):
        self.calls += 1
        raise AssertionError("retired sync must not access the database")

    async def rollback(self) -> None:
        self.calls += 1


def test_legacy_sync_returns_gone_without_database_access() -> None:
    probe = DatabaseAccessProbe()

    async def override_db():
        yield probe

    app.dependency_overrides[get_db] = override_db
    try:
        with TestClient(app) as client:
            response = client.post(
                "/api/v1/sync",
                json={"plans": [], "tags": [], "daily_records": []},
            )
    finally:
        app.dependency_overrides.pop(get_db, None)

    assert response.status_code == 410
    assert response.json()["detail"] == "全量同步接口已退役"
    assert probe.calls == 0
