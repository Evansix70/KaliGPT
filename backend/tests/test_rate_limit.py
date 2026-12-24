import time

from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.rate_limit import SlidingWindowLimiter


BAD_CHAT_PAYLOAD = {
    "messages": [{"role": "user", "content": "hi"}],
    "provider": "badprovider",
}


def test_sliding_window_expiry():
    limiter = SlidingWindowLimiter(max_requests=2, window_seconds=0.05)
    assert limiter.allow("client-a") == (True, 0.0)
    assert limiter.allow("client-a") == (True, 0.0)
    allowed, retry_after = limiter.allow("client-a")
    assert allowed is False and retry_after > 0
    time.sleep(0.06)
    assert limiter.allow("client-a") == (True, 0.0)


def test_rate_limit_enforces_429_with_retry_after(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 2)
    monkeypatch.setattr(settings, "rate_limit_general", 20)
    client = TestClient(create_app())

    assert client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD).status_code == 400
    assert client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD).status_code == 400
    r = client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD)
    assert r.status_code == 429
    assert int(r.headers["retry-after"]) >= 1
    assert "rate limit" in r.json()["detail"].lower()


def test_health_exempt_and_keys_isolated(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    monkeypatch.setattr(settings, "rate_limit_general", 20)
    client = TestClient(create_app())

    for _ in range(5):
        assert client.get("/health").status_code == 200

    assert client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD).status_code == 400
    assert client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD).status_code == 429
    # A different X-API-Key gets its own bucket (never stored in cleartext).
    assert client.post(
        "/api/v1/chat", json=BAD_CHAT_PAYLOAD, headers={"X-API-Key": "other-client-key"}
    ).status_code == 400


def test_rate_limit_can_be_disabled(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", False)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    client = TestClient(create_app())
    for _ in range(4):
        assert client.post("/api/v1/chat", json=BAD_CHAT_PAYLOAD).status_code == 400
