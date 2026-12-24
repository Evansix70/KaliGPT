"""F1 stability tests: report store resilience, auth semantics, async SSRF guard."""
import json
import os
import time
from pathlib import Path

from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.services import report_store
from app.services.report_store import reset_reports


def _tmp_reports_file(tmp_path: Path) -> str:
    return str(tmp_path / "reports.json")


def test_reports_endpoint_rejects_invalid_limits():
    client = TestClient(create_app())
    for bad in (0, -5, 501):
        r = client.get(f"/api/v1/reports?limit={bad}")
        assert r.status_code == 422, f"limit={bad} should be rejected"


def test_reports_endpoint_accepts_valid_limits():
    client = TestClient(create_app())
    for good in (1, 100, 500):
        r = client.get(f"/api/v1/reports?limit={good}")
        assert r.status_code == 200


def test_corrupt_store_is_quarantined_not_lost(tmp_path, monkeypatch):
    path = _tmp_reports_file(tmp_path)
    monkeypatch.setattr(settings, "reports_file", path)
    Path(path).write_text("{ this is not json", encoding="utf-8")

    client = TestClient(create_app())
    r = client.get("/api/v1/reports")
    assert r.status_code == 200
    assert r.json()["items"] == []

    backups = list(Path(path).parent.glob("reports.json.corrupt-*"))
    assert backups, "corrupt store should be preserved as .corrupt-* backup"
    assert not os.path.exists(path), "corrupt file must be moved aside"


def test_non_list_store_is_quarantined(tmp_path, monkeypatch):
    path = _tmp_reports_file(tmp_path)
    monkeypatch.setattr(settings, "reports_file", path)
    Path(path).write_text('{"not":"a list"}', encoding="utf-8")

    client = TestClient(create_app())
    assert client.get("/api/v1/reports").json()["items"] == []
    assert list(Path(path).parent.glob("reports.json.corrupt-*"))


def test_store_recovers_after_external_write(tmp_path, monkeypatch):
    """Simulates a second worker writing the file: cache must stay coherent."""
    path = _tmp_reports_file(tmp_path)
    monkeypatch.setattr(settings, "reports_file", path)
    reset_reports()

    client = TestClient(create_app())
    assert client.get("/api/v1/reports").json()["items"] == []

    # Another process writes a valid store.
    with open(path, "w", encoding="utf-8") as f:
        json.dump([{
            "id": "ext-1", "type": "scan", "created_at": "2026-01-01T00:00:00Z",
            "target": "https://example.com", "summary": "external", "payload": {},
        }], f)

    items = client.get("/api/v1/reports").json()["items"]
    assert [i["id"] for i in items] == ["ext-1"]


def test_store_file_created_with_owner_only_permissions(tmp_path, monkeypatch):
    path = _tmp_reports_file(tmp_path)
    monkeypatch.setattr(settings, "reports_file", path)
    reset_reports()
    mode = os.stat(path).st_mode & 0o777
    assert mode == 0o600, f"expected 0600, got {oct(mode)}"


def test_unauthorized_includes_www_authenticate(monkeypatch):
    monkeypatch.setattr(settings, "app_api_key", "secret123")
    client = TestClient(create_app())
    r = client.get("/api/v1/reports")
    assert r.status_code == 401
    assert r.headers.get("www-authenticate") == "ApiKey"


def test_rate_limit_429_includes_retry_after(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    client = TestClient(create_app())
    payload = {"messages": [{"role": "user", "content": "hi"}], "provider": "badprovider"}
    client.post("/api/v1/chat", json=payload)
    r = client.post("/api/v1/chat", json=payload)
    assert r.status_code == 429
    assert int(r.headers["retry-after"]) >= 1


def test_scan_error_message_is_single_line(tmp_path, monkeypatch):
    """Network failure text must not inject newlines into JSON findings."""
    monkeypatch.setattr(settings, "reports_file", _tmp_reports_file(tmp_path))

    class FailingClient:
        def __init__(self, *a, **k): pass

        async def __aenter__(self): return self

        async def __aexit__(self, *a): return False

        async def head(self, url):
            raise RuntimeError("boom\ninjected\nline")

        async def get(self, url):
            raise RuntimeError("boom\ninjected\nline")

    from app.services import scanner
    monkeypatch.setattr(scanner.httpx, "AsyncClient", FailingClient)
    client = TestClient(create_app())
    r = client.post("/api/v1/scan", json={"url": "https://example.com", "authorized": True, "checks": ["headers"]})
    assert r.status_code == 200
    msg = next(f["message"] for f in r.json()["findings"] if f["rule_id"] == "WEB-REQUEST-FAILED")
    assert "\n" not in msg


def test_async_host_guard_blocks_private_ranges():
    import asyncio

    from app.services.scanner import _host_is_safe_async
    loop = asyncio.new_event_loop()
    try:
        for host in ("127.0.0.1", "10.0.0.1", "169.254.169.254", "::1", "localhost"):
            assert loop.run_until_complete(_host_is_safe_async(host)) is False, host
    finally:
        loop.close()


def test_report_cache_speeds_up_repeated_reads(tmp_path, monkeypatch):
    path = _tmp_reports_file(tmp_path)
    monkeypatch.setattr(settings, "reports_file", path)
    report_store._invalidate_cache()

    # Pre-populate with N reports, then time repeated list_reports calls.
    client = TestClient(create_app())
    for _ in range(5):
        r = client.post("/api/v1/analyze", json={"code": "eval('x')", "language": "python"})
        assert r.status_code == 200

    start = time.perf_counter()
    for _ in range(20):
        client.get("/api/v1/reports")
    cached = time.perf_counter() - start
    # Smoke assertion: 20 cached reads of 5 reports must stay well under 2s.
    assert cached < 2.0
