from fastapi.testclient import TestClient
from app.main import app
from app.services import ai_provider


def test_chat_openrouter_mocked(monkeypatch):
    async def fake_chat_completion(messages, **kwargs):
        return {"reply": "Përshëndetje! Jam gati të ndihmoj.", "provider": "openrouter", "model": "openrouter/free"}

    monkeypatch.setattr("app.routers.chat.chat_completion", fake_chat_completion)
    client = TestClient(app)
    payload = {
        "messages": [{"role": "user", "content": "Pershendetje"}],
        "provider": "openrouter",
        "model": "openrouter/free",
        "language": "sq",
    }
    r = client.post("/api/v1/chat", json=payload)
    assert r.status_code == 200
    data = r.json()
    assert data["provider"] == "openrouter"
    assert data["language"] == "sq"
    assert "reply" in data and len(data["reply"]) > 0


def test_chat_rejects_unsupported_provider(monkeypatch):
    client = TestClient(app)
    payload = {
        "messages": [{"role": "user", "content": "hi"}],
        "provider": "badprovider",
        "language": "en",
    }
    r = client.post("/api/v1/chat", json=payload)
    assert r.status_code == 400
