"""F3 hardening: security headers, report deletion, refresh throttling."""
import time

import httpx
import pytest
from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.services import model_catalog
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()
    model_catalog.clear_model_cache()


# ---- Security headers on every response ----

def test_security_headers_on_all_responses():
    client = TestClient(create_app())
    r = client.get("/health")
    assert r.status_code == 200
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["x-frame-options"] == "DENY"
    assert r.headers["referrer-policy"] == "no-referrer"


def test_hsts_only_in_production(monkeypatch):
    monkeypatch.setattr(settings, "app_env", "development")
    dev = TestClient(create_app())
    assert "strict-transport-security" not in dev.get("/health").headers

    monkeypatch.setattr(settings, "app_env", "production")
    prod = TestClient(create_app())
    r = prod.get("/health")
    assert r.headers.get("strict-transport-security") == "max-age=31536000; includeSubDomains"


def test_security_headers_on_rate_limited_response(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    client = TestClient(create_app())
    payload = {"messages": [{"role": "user", "content": "hi"}], "provider": "badprovider"}
    client.post("/api/v1/chat", json=payload)
    limited = client.post("/api/v1/chat", json=payload)
    assert limited.status_code == 429
    assert limited.headers["x-content-type-options"] == "nosniff"
    assert limited.headers["x-frame-options"] == "DENY"


# ---- Report deletion (privacy lifecycle) ----

def _make_report(client: TestClient) -> str:
    r = client.post("/api/v1/analyze", json={"code": "eval('x')", "language": "python"})
    assert r.status_code == 200
    return r.json()["report_id"]


def test_delete_single_report():
    client = TestClient(create_app())
    rid = _make_report(client)
    assert client.get(f"/api/v1/reports/{rid}").status_code == 200

    gone = client.delete(f"/api/v1/reports/{rid}")
    assert gone.status_code == 204
    assert client.get(f"/api/v1/reports/{rid}").status_code == 404
    # Idempotent second delete -> 404
    assert client.delete(f"/api/v1/reports/{rid}").status_code == 404


def test_delete_all_reports():
    client = TestClient(create_app())
    _make_report(client)
    _make_report(client)
    assert len(client.get("/api/v1/reports").json()["items"]) == 2

    wiped = client.delete("/api/v1/reports")
    assert wiped.status_code == 200
    assert wiped.json()["deleted"] == 2
    assert client.get("/api/v1/reports").json()["items"] == []


# ---- Forced catalog refresh throttling ----

class CountingClient:
    """Upstream double that counts live catalog hits."""

    calls = 0

    def __init__(self, *args, **kwargs):
        pass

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
                CountingClient.calls += 1
                return {"data": [{"id": "meta-llama/llama-3.1-8b-instruct:free", "name": "Llama"}]}
        return R()


@pytest.mark.asyncio
async def test_forced_refresh_is_throttled(monkeypatch):
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", CountingClient)
    model_catalog.clear_model_cache()

    first, src1 = await model_catalog.discover_models("openrouter", refresh=True)
    assert src1 == "live"

    CountingClient.calls = 0
    second, src2 = await model_catalog.discover_models("openrouter", refresh=True)
    # Second forced refresh within the cooldown serves the cache without
    # hitting the upstream API again.
    assert CountingClient.calls == 0
    assert [m.id for m in second] == [m.id for m in first]


@pytest.mark.asyncio
async def test_refresh_after_cooldown_hits_upstream_again(monkeypatch):
    monkeypatch.setattr(model_catalog.httpx, "AsyncClient", CountingClient)
    model_catalog.clear_model_cache()

    await model_catalog.discover_models("openrouter", refresh=True)
    # Simulate the cooldown elapsing.
    model_catalog._refresh_locks["last_forced_refresh"] = (
        time.monotonic() - model_catalog.REFRESH_COOLDOWN_SECONDS - 1
    )
    CountingClient.calls = 0
    models, source = await model_catalog.discover_models("openrouter", refresh=True)
    assert CountingClient.calls >= 1
    assert source == "live"
