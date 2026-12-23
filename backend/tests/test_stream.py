from fastapi.testclient import TestClient
from app.main import app


def test_chat_stream_mocked(monkeypatch):
    async def fake_stream(messages, **kwargs):
        for chunk in ["Hello", " world"]:
            yield chunk

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", fake_stream)
    client = TestClient(app)
    payload = {
        "messages": [{"role": "user", "content": "hi"}],
        "provider": "openrouter",
        "model": "openrouter/free",
        "language": "en",
    }
    with client.stream("POST", "/api/v1/chat/stream", json=payload) as r:
        assert r.status_code == 200
        body = "".join(list(r.iter_text()))
    assert "Hello" in body
    assert '"done": true' in body
