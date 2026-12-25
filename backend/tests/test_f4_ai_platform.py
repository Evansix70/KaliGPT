"""F4: AI review endpoint, health observability, SSE heartbeat, report filters."""
import asyncio
import json

import pytest
from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.routers import chat as chat_router
from app.services import ai_provider
from app.services.ai_errors import ProviderKeyMissing
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


# ---- POST /api/v1/analyze/ai ----

class CapturingChat:
    """Records messages sent upstream and returns a canned review."""
    calls: list = []

    async def __call__(self, messages, *, language="en", temperature=0.2, max_tokens=1024, **kwargs):
        CapturingChat.calls.append({"messages": messages, "max_tokens": max_tokens})
        return {"reply": "1) Fix eval usage 2) Remove hardcoded key. Verdict: needs fixes.", "provider": "openrouter", "model": "openrouter/free"}


@pytest.fixture
def capture(monkeypatch):
    CapturingChat.calls = []
    monkeypatch.setattr("app.routers.analyze.chat_completion", CapturingChat())
    return CapturingChat


def test_analyze_ai_success_combines_rules_and_ai_summary(capture):
    client = TestClient(create_app())
    r = client.post("/api/v1/analyze/ai", json={"code": "eval('x')", "language": "python"})
    assert r.status_code == 200
    body = r.json()
    assert body["ai_summary"].startswith("1)")
    assert any(f["rule_id"] == "PY-EVAL" for f in body["findings"])
    assert body["provider"] == "openrouter"
    assert body["report_id"]
    detail = client.get(f"/api/v1/reports/{body['report_id']}")
    assert detail.json()["payload"]["ai_summary"].startswith("1)")


def _sent_content(call) -> str:
    """Concatenate the content of every message captured by the mock."""
    return "".join(getattr(m, "content", "") for m in call["messages"])


def test_analyze_ai_redacts_secrets_before_upstream(capture):
    client = TestClient(create_app())
    secret = "sk-SECRETVALUE123456"
    r = client.post("/api/v1/analyze/ai", json={"code": f'key = "{secret}"\neval(x)', "language": "python"})
    assert r.status_code == 200
    sent = _sent_content(capture.calls[0])
    assert secret not in sent
    assert "[REDACTED]" in sent


def test_analyze_ai_truncates_code_excerpt(capture):
    client = TestClient(create_app())
    code = "x = 1\n" * 5000  # ~40k chars > 8000 cap
    r = client.post("/api/v1/analyze/ai", json={"code": code, "language": "python"})
    assert r.status_code == 200
    sent = _sent_content(capture.calls[0])
    assert len(sent) < ai_provider.AI_REVIEW_MAX_CODE_CHARS + 2000
    assert "(truncated)" in sent


def test_analyze_ai_caps_max_tokens(capture):
    client = TestClient(create_app())
    client.post("/api/v1/analyze/ai", json={"code": "eval(x)", "language": "python"})
    assert capture.calls[0]["max_tokens"] == ai_provider.AI_REVIEW_MAX_TOKENS


def test_analyze_ai_upstream_failure_returns_structured_error(monkeypatch):
    async def failing(messages, **kwargs):
        raise ProviderKeyMissing("OPENROUTER_API_KEY is not configured on the server.")
    monkeypatch.setattr("app.routers.analyze.chat_completion", failing)
    client = TestClient(create_app())
    r = client.post("/api/v1/analyze/ai", json={"code": "eval(x)", "language": "python"})
    assert r.status_code == 502
    assert r.json()["error"]["code"] == "PROVIDER_KEY_MISSING"


def test_analyze_ai_empty_reply_is_structured_error(monkeypatch):
    async def empty(messages, **kwargs):
        return {"reply": "   ", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.analyze.chat_completion", empty)
    client = TestClient(create_app())
    r = client.post("/api/v1/analyze/ai", json={"code": "eval(x)", "language": "python"})
    assert r.status_code == 502
    assert r.json()["error"]["code"] == "UPSTREAM_ERROR"


def test_analyze_ai_uses_chat_rate_bucket(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    monkeypatch.setattr(settings, "rate_limit_general", 50)

    async def ok(messages, **kwargs):
        return {"reply": "ok", "provider": "p", "model": "m"}
    monkeypatch.setattr("app.routers.analyze.chat_completion", ok)

    client = TestClient(create_app())
    first = client.post("/api/v1/analyze/ai", json={"code": "x=1", "language": "python"})
    assert first.status_code == 200
    second = client.post("/api/v1/analyze/ai", json={"code": "x=1", "language": "python"})
    assert second.status_code == 429
    # general bucket untouched: /api/v1/analyze (rule-based) still allowed
    assert client.post("/api/v1/analyze", json={"code": "x=1", "language": "python"}).status_code == 200


# ---- GET /health v2 ----

def test_health_reports_version_uptime_and_provider_status():
    client = TestClient(create_app())
    r = client.get("/health")
    assert r.status_code == 200
    body = r.json()
    assert body["version"] == "1.0.0"
    assert isinstance(body["uptime_seconds"], int) and body["uptime_seconds"] >= 0
    assert set(body["providers"].keys()) == {"openai", "openrouter"}
    assert isinstance(body["reports_count"], int)


# ---- SSE heartbeat ----

def _sse_events(body: str) -> list[dict]:
    return [json.loads(line[5:].strip()) for line in body.splitlines() if line.startswith("data:")]


def test_stream_emits_heartbeat_when_idle(monkeypatch):
    monkeypatch.setattr(chat_router, "HEARTBEAT_SECONDS", 0.05)

    async def slow_stream(messages, **kwargs):
        yield "delta-1"
        await asyncio.sleep(0.3)  # longer than heartbeat interval
        yield "delta-2"

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", slow_stream)
    client = TestClient(create_app())
    with client.stream("POST", "/api/v1/chat/stream", json={"messages": [{"role": "user", "content": "hi"}]}) as r:
        body = r.read().decode()
    events = _sse_events(body)
    deltas = [e.get("delta") for e in events if "delta" in e]
    assert deltas == ["delta-1", "delta-2"]
    assert any(e.get("done") for e in events)
    # Comment keepalive frames were emitted during the idle gap.
    assert ": keepalive" in body


def test_stream_no_heartbeat_when_upstream_is_fast(monkeypatch):
    monkeypatch.setattr(chat_router, "HEARTBEAT_SECONDS", 5.0)

    async def fast_stream(messages, **kwargs):
        yield "hello"

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", fast_stream)
    client = TestClient(create_app())
    with client.stream("POST", "/api/v1/chat/stream", json={"messages": [{"role": "user", "content": "hi"}]}) as r:
        body = r.read().decode()
    assert "keepalive" not in body
    events = _sse_events(body)
    assert events[-1]["done"] is True


def test_stream_heartbeat_does_not_break_error_framing(monkeypatch):
    monkeypatch.setattr(chat_router, "HEARTBEAT_SECONDS", 0.05)

    async def failing_stream(messages, **kwargs):
        yield "partial"
        await asyncio.sleep(0.2)
        raise ProviderKeyMissing("no key configured")

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", failing_stream)
    client = TestClient(create_app())
    with client.stream("POST", "/api/v1/chat/stream", json={"messages": [{"role": "user", "content": "hi"}]}) as r:
        body = r.read().decode()
    events = _sse_events(body)
    assert any(e.get("delta") == "partial" for e in events)
    assert events[-1]["error"]["code"] == "PROVIDER_KEY_MISSING"


# ---- Report type filter ----

def test_reports_filter_by_type():
    client = TestClient(create_app())
    client.post("/api/v1/analyze", json={"code": "eval(x)", "language": "python"})
    # scan via mocked scanner-free path: use analyze twice instead; then filter
    all_items = client.get("/api/v1/reports").json()["items"]
    assert len(all_items) >= 1
    assert all(it["type"] == "analyze" for it in client.get("/api/v1/reports?type=analyze").json()["items"])
    assert client.get("/api/v1/reports?type=scan").json()["items"] == []


def test_reports_no_filter_returns_everything_backwards_compatible():
    client = TestClient(create_app())
    client.post("/api/v1/analyze", json={"code": "x=1", "language": "python"})
    unfiltered = client.get("/api/v1/reports").json()["items"]
    assert len(unfiltered) == 1


def test_reports_rejects_unknown_type_filter():
    client = TestClient(create_app())
    assert client.get("/api/v1/reports?type=nope").status_code == 422
