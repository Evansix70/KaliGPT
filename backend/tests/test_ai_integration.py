"""F2 AI integration: dynamic catalog, structured errors, secret redaction, limits."""
import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.models import ChatMessage
from app.services import ai_provider, model_catalog
from app.services.ai_errors import (
    ProviderKeyMissing,
    UpstreamRateLimit,
    UpstreamTimeout,
    classify_http_status,
    redact_secrets,
)


def setup_function():
    model_catalog.clear_model_cache()


def _sse_events(body: str) -> list[dict]:
    return [json.loads(line[5:].strip()) for line in body.splitlines() if line.startswith("data:")]


class FakeAsyncClient:
    """Minimal httpx.AsyncClient double for catalog discovery."""

    def __init__(self, *args, **kwargs):
        self.kwargs = kwargs

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return False

    async def get(self, url, **kwargs):
        class R:
            status_code = 200

            def raise_for_status(self):
                pass

            def json(self):
                if "openrouter" in url:
                    return {"data": [
                        {
                            "id": "meta-llama/llama-3.1-8b-instruct:free",
                            "name": "Llama 3.1 8B",
                            "context_length": 131072,
                            "pricing": {"prompt": "0", "completion": "0"},
                            "top_provider": {"max_completion_tokens": 8192},
                        },
                        {
                            "id": "anthropic/claude-3.5-sonnet",
                            "name": "Claude 3.5 Sonnet",
                            "context_length": 200000,
                            "pricing": {"prompt": "0.000003", "completion": "0.000015"},
                        },
                    ]}
                return {"data": [{"id": "gpt-4o-mini"}, {"id": "gpt-4o"}]}

        return R()


# ---- Catalog discovery ----

@pytest.mark.asyncio
async def test_discover_openrouter_live_with_metadata_and_cache(monkeypatch):
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", FakeAsyncClient)
    models, source = await model_catalog.discover_models("openrouter")
    assert source == "live"
    by_id = {m.id: m for m in models}
    assert "openrouter/free" in by_id  # curated default merged in
    assert by_id["meta-llama/llama-3.1-8b-instruct:free"].is_free is True
    assert by_id["meta-llama/llama-3.1-8b-instruct:free"].context_window == 131072
    assert by_id["meta-llama/llama-3.1-8b-instruct:free"].max_tokens == 8192
    assert by_id["anthropic/claude-3.5-sonnet"].is_free is False
    # second call hits cache (no new discovery)
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", lambda *a, **k: pytest.fail("should use cache"))
    cached, source2 = await model_catalog.discover_models("openrouter")
    assert source2 == "live"
    assert len(cached) == len(models)


@pytest.mark.asyncio
async def test_discover_falls_back_to_static_when_upstream_fails(monkeypatch):
    class BrokenClient(FakeAsyncClient):
        async def get(self, url, **kwargs):
            raise httpx.ConnectError("offline")

    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", BrokenClient)
    models, source = await model_catalog.discover_models("openai")
    assert source == "static"
    assert "gpt-4o-mini" in {m.id for m in models}


@pytest.mark.asyncio
async def test_refresh_failure_serves_stale_live_catalog(monkeypatch):
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", FakeAsyncClient)
    live, source = await model_catalog.discover_models("openrouter")
    assert source == "live"

    class BrokenClient(FakeAsyncClient):
        async def get(self, url, **kwargs):
            raise httpx.ConnectError("offline")

    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", BrokenClient)
    cached, source2 = await model_catalog.discover_models("openrouter", refresh=True)
    assert source2 == "cache"
    assert [m.id for m in cached] == [m.id for m in live]


def test_merge_keeps_curated_defaults_when_live_catalog_exceeds_limit():
    many = [model_catalog.ModelInfo(f"vendor/model-{i}", f"Model {i}") for i in range(200)]
    merged = model_catalog._merge_with_static("openrouter", many)
    assert len(merged) == model_catalog.MAX_LIVE_MODELS
    assert [m.id for m in merged[:len(model_catalog.STATIC_MODELS["openrouter"])]] == [
        m.id for m in model_catalog.STATIC_MODELS["openrouter"]
    ]


def test_models_endpoint_and_extended_config(monkeypatch):
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", FakeAsyncClient)
    client = TestClient(create_app())
    r = client.get("/api/v1/models?provider=openrouter")
    assert r.status_code == 200
    data = r.json()
    assert data["provider"] == "openrouter"
    assert data["source"] == "live"
    assert any(m["id"] == "anthropic/claude-3.5-sonnet" for m in data["models"])

    cfg = client.get("/api/v1/config")
    assert cfg.status_code == 200
    providers = {p["id"]: p for p in cfg.json()["providers"]}
    assert providers["openrouter"]["catalog_source"] == "live"
    assert providers["openrouter"]["model_catalog"]
    assert "max_tokens" in providers["openrouter"]["model_catalog"][0]
    assert providers["openai"]["configured"] is False

    bad = client.get("/api/v1/models?provider=nope")
    assert bad.status_code == 400
    assert bad.json()["error"]["code"] == "UNSUPPORTED_PROVIDER"


# ---- Error taxonomy & redaction ----

def test_redact_secrets_and_classify_status():
    raw = "Bad key sk-abcdefgh12345678 or Bearer eyJhbGciOiJIUzI1NiJ9\nsecond line"
    clean = redact_secrets(raw)
    assert "sk-abcdefgh12345678" not in clean
    assert "eyJhbGciOiJIUzI1NiJ9" not in clean
    assert "\n" not in clean

    err = classify_http_status(429, "slow down", retry_after="12")
    assert isinstance(err, UpstreamRateLimit)
    assert err.retry_after == 12
    assert err.as_dict()["code"] == "UPSTREAM_RATE_LIMIT"

    assert classify_http_status(504, "timeout").code == "UPSTREAM_TIMEOUT"


def test_chat_returns_structured_error_without_secret_leak(monkeypatch):
    monkeypatch.setattr(settings, "openai_api_key", "sk-secretkey1234567890")
    monkeypatch.setattr(settings, "openrouter_api_key", "")

    async def failing_chat(messages, **kwargs):
        raise classify_http_status(401, "invalid api key sk-live-secret999999")

    monkeypatch.setattr("app.routers.chat.chat_completion", failing_chat)
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/chat",
        json={"messages": [{"role": "user", "content": "hi"}], "provider": "openai"},
    )
    assert r.status_code == 502
    body = r.json()
    assert body["error"]["code"] == "PROVIDER_KEY_MISSING"
    assert "sk-live-secret999999" not in r.text
    assert "sk-secretkey1234567890" not in r.text


def test_chat_stream_returns_structured_rate_limit_error(monkeypatch):
    async def failing_stream(messages, **kwargs):
        raise UpstreamRateLimit("provider quota exhausted", retry_after=7)
        yield ""  # pragma: no cover

    monkeypatch.setattr("app.routers.chat.chat_completion_stream", failing_stream)
    client = TestClient(create_app())
    r = client.post("/api/v1/chat/stream", json={"messages": [{"role": "user", "content": "hi"}]})
    assert r.status_code == 200
    events = _sse_events(r.text)
    assert len(events) == 1
    assert events[0]["error"]["code"] == "UPSTREAM_RATE_LIMIT"
    assert events[0]["error"]["retry_after"] == 7
    assert events[0]["type"] == "upstream_rate_limit"


def test_missing_provider_key_error(monkeypatch):
    monkeypatch.setattr(settings, "openai_api_key", "")
    monkeypatch.setattr(settings, "openrouter_api_key", "")
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/chat",
        json={"messages": [{"role": "user", "content": "hi"}], "provider": "openai", "model": "gpt-4o-mini"},
    )
    assert r.status_code == 502
    assert r.json()["error"]["code"] == "PROVIDER_KEY_MISSING"
    assert "OPENAI_API_KEY" in r.json()["error"]["message"]


# ---- Context & token limits ----

def test_context_budget_trims_old_turns_and_rejects_oversized_history():
    short = [ChatMessage(role="user", content="hello")]
    out = ai_provider._normalize_messages(short, "en")
    assert out[0]["role"] == "system" and out[1]["content"] == "hello"

    many = [ChatMessage(role="user", content="x" * 19000)] * 5
    out2 = ai_provider._normalize_messages(many, "en")
    assert len(out2) < len(many) + 1  # oldest turns trimmed
    assert out2[-1]["content"] == "x" * 19000  # most recent turn preserved
    assert sum(len(m["content"]) for m in out2) <= ai_provider.MAX_CONTEXT_CHARS

    monkeypatch = pytest.MonkeyPatch()
    monkeypatch.setattr(ai_provider, "MAX_CONTEXT_CHARS", 1000)
    try:
        with pytest.raises(Exception) as exc:
            ai_provider._normalize_messages([ChatMessage(role="user", content="z" * 999)], "en")
        assert getattr(exc.value, "code", "") == "CONTEXT_TOO_LONG"
    finally:
        monkeypatch.undo()


def test_max_tokens_clamped_to_model_cap():
    assert ai_provider._clamp_max_tokens("openai", "gpt-4o-mini", 4096) == 4096
    small = model_catalog.ModelInfo("tiny", "Tiny", max_tokens=256)
    monkeypatch = pytest.MonkeyPatch()
    monkeypatch.setattr(ai_provider, "model_info", lambda p, m: small)
    assert ai_provider._clamp_max_tokens("openai", "tiny", 4096) == 256
    monkeypatch.undo()


# ---- Rate-limit headers & production fail-closed ----

def test_rate_limit_headers_on_success_and_429(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 2)
    monkeypatch.setattr(settings, "rate_limit_general", 20)
    client = TestClient(create_app())
    payload = {"messages": [{"role": "user", "content": "hi"}], "provider": "badprovider"}
    r1 = client.post("/api/v1/chat", json=payload)
    assert r1.status_code == 400
    assert r1.headers["x-ratelimit-limit"] == "2"
    assert r1.headers["x-ratelimit-remaining"] == "1"
    r2 = client.post("/api/v1/chat", json=payload)
    assert r2.headers["x-ratelimit-remaining"] == "0"
    r3 = client.post("/api/v1/chat", json=payload)
    assert r3.status_code == 429
    assert r3.headers["retry-after"]
    assert r3.json()["error"]["code"] == "RATE_LIMIT_EXCEEDED"


def test_production_requires_app_api_key(monkeypatch):
    monkeypatch.setattr(settings, "app_env", "production")
    monkeypatch.setattr(settings, "app_api_key", "")
    client = TestClient(create_app())
    r = client.get("/api/v1/config")
    assert r.status_code == 503
    assert r.json()["detail"]["code"] == "AUTH_NOT_CONFIGURED"
