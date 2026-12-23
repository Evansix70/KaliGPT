from fastapi.testclient import TestClient
from app.main import app
from app.config import settings


def test_backend_api_key_enforced(monkeypatch):
    monkeypatch.setattr(settings, "app_api_key", "secret123")
    client = TestClient(app)

    # missing key
    r = client.get("/api/v1/reports")
    assert r.status_code == 401

    # wrong key
    r = client.get("/api/v1/reports", headers={"X-API-Key": "wrong"})
    assert r.status_code == 401

    # correct key
    r = client.get("/api/v1/reports", headers={"X-API-Key": "secret123"})
    assert r.status_code == 200
