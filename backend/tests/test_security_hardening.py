from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.services import scanner
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


# ---- CORS & credentials ----

def test_cors_disabled_by_default(monkeypatch):
    monkeypatch.setattr(settings, "cors_origins", "")
    client = TestClient(create_app())
    r = client.get("/health", headers={"Origin": "https://evil.example"})
    assert r.status_code == 200
    assert "access-control-allow-origin" not in r.headers
    assert "access-control-allow-credentials" not in r.headers


def test_cors_explicit_origin_without_credentials(monkeypatch):
    monkeypatch.setattr(settings, "cors_origins", "https://app.example")
    client = TestClient(create_app())
    r = client.get("/health", headers={"Origin": "https://app.example"})
    assert r.headers.get("access-control-allow-origin") == "https://app.example"
    assert r.headers.get("access-control-allow-credentials") is None
    r2 = client.get("/health", headers={"Origin": "https://evil.example"})
    assert "access-control-allow-origin" not in r2.headers


# ---- Secret redaction in analyzer ----

def test_analyzer_redacts_secrets_in_findings_and_reports():
    client = TestClient(create_app())
    secret = "sk-SECRET1234567890"
    code = f'api_key = "{secret}"\ndef run(x):\n    return eval(x)\n'
    r = client.post("/api/v1/analyze", json={"code": code, "language": "python"})
    assert r.status_code == 200
    body = r.text
    assert secret not in body
    assert "[REDACTED]" in body
    report_id = r.json()["report_id"]
    detail = client.get(f"/api/v1/reports/{report_id}")
    assert detail.status_code == 200
    assert secret not in detail.text


# ---- SSRF protection ----

def test_scan_blocks_private_loopback_and_metadata_targets():
    client = TestClient(create_app())
    blocked = [
        "http://127.0.0.1:8000/",
        "http://10.0.0.1/",
        "http://192.168.1.1/",
        "http://169.254.169.254/latest/meta-data/",
        "http://[::1]/",
        "http://localhost/",
        "http://metadata.google.internal/",
    ]
    for url in blocked:
        r = client.post("/api/v1/scan", json={"url": url, "authorized": True})
        assert r.status_code in (400, 422), f"Expected block for {url}, got {r.status_code}"


def test_scan_rejects_unknown_checks():
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/scan",
        json={"url": "https://example.com", "authorized": True, "checks": ["exploit"]},
    )
    assert r.status_code == 400


class RedirectResponse:
    def __init__(self, status_code, location=None):
        self.status_code = status_code
        self._headers = {"location": location} if location else {}

    @property
    def headers(self):
        class H(dict):
            def get_list(self, key):
                val = self.get(key)
                return [val] if val else []
        return H(self._headers)


class RedirectClient:
    def __init__(self, *args, **kwargs):
        pass

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return False

    async def head(self, url):
        return RedirectResponse(302, "http://127.0.0.1/admin")

    async def get(self, url):
        return RedirectResponse(302, "http://127.0.0.1/admin")


def test_scan_blocks_redirect_to_private_host(monkeypatch):
    monkeypatch.setattr(scanner.httpx, "AsyncClient", RedirectClient)
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/scan",
        json={"url": "https://example.com", "authorized": True, "checks": ["headers"]},
    )
    assert r.status_code == 400


class CookieResponse:
    def __init__(self):
        self.status_code = 200
        self.url = "https://example.com/"

    @property
    def headers(self):
        class H(dict):
            def get_list(self, key):
                val = self.get(key)
                return [val] if val else []
        return H({
            "set-cookie": "session=securevalue; Path=/",  # 'secure' in value, no Secure flag
            "server": "nginx",
        })


class CookieClient:
    def __init__(self, *args, **kwargs):
        pass

    async def __aenter__(self):
        return self

    async def __aexit__(self, *args):
        return False

    async def head(self, url):
        return CookieResponse()

    async def get(self, url):
        return CookieResponse()


def test_cookie_flag_check_inspects_attributes_not_value(monkeypatch):
    monkeypatch.setattr(scanner.httpx, "AsyncClient", CookieClient)
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/scan",
        json={"url": "https://example.com", "authorized": True, "checks": ["cookies"]},
    )
    assert r.status_code == 200
    findings = {f["rule_id"]: f for f in r.json()["findings"]}
    assert "WEB-COOKIE-FLAGS" in findings
    assert "secure" in findings["WEB-COOKIE-FLAGS"]["message"].lower()
