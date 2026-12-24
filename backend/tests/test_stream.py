import json

from fastapi.testclient import TestClient
from app.main import app


def _sse_events(body: str) -> list[dict]:
    events = []
    for line in body.splitlines():
        if line.startswith("data:"):
            events.append(json.loads(line[5:].strip()))
    return events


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


def test_chat_stream_done_reports_resolved_provider_and_model(monkeypatch):
    seen = {}

    async def fake_stream(messages, **kwargs):
        seen.update(kwargs)
        yield "ok"

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", fake_stream)
    client = TestClient(app)
    r = client.post(
        "/api/v1/chat/stream",
        json={"messages": [{"role": "user", "content": "hi"}], "provider": "openai"},
    )
    assert r.status_code == 200
    events = _sse_events(r.text)
    assert events[-1]["done"] is True
    assert events[-1]["provider"] == "openai"
    assert events[-1]["model"] == "gpt-4o-mini"
    assert seen["provider"] == "openai"
    assert seen["model"] == "gpt-4o-mini"


def test_chat_stream_rejects_invalid_model_before_streaming():
    client = TestClient(app)
    r = client.post(
        "/api/v1/chat/stream",
        json={
            "messages": [{"role": "user", "content": "hi"}],
            "provider": "openrouter",
            "model": "bad\nmodel",
        },
    )
    assert r.status_code == 400


def test_chat_stream_error_is_single_line_sse(monkeypatch):
    async def fake_stream(messages, **kwargs):
        raise RuntimeError("Upstream failure\nsecond line\nthird line")
        yield ""  # pragma: no cover

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", fake_stream)
    client = TestClient(app)
    r = client.post(
        "/api/v1/chat/stream",
        json={"messages": [{"role": "user", "content": "hi"}]},
    )
    assert r.status_code == 200
    events = _sse_events(r.text)
    assert len(events) == 1
    assert events[0]["type"] == "upstream_error"
    err = events[0]["error"]
    assert err["code"] == "UPSTREAM_ERROR"
    assert "\n" not in err["message"]
    assert "Upstream failure second line third line" in err["message"]
