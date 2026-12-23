from fastapi.testclient import TestClient
from app.main import app
from app.services import scanner
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


class FakeResponse:
    def __init__(self, status_code=200, headers=None, text="", url="https://example.com"):
        self.status_code = status_code
        self.headers = headers or {}
        self.text = text
        self.url = url

    @property
    def headers(self):
        return self._headers

    @headers.setter
    def headers(self, v):
        # mimic httpx.Headers behavior for .get() and get_list()
        class H(dict):
            def get_list(self, key):
                val = self.get(key)
                if val is None:
                    return []
                if isinstance(val, list):
                    return val
                return [val]
        self._headers = H({k.lower(): v for k, v in v.items()})


class FakeAsyncClient:
    def __init__(self, *args, **kwargs):
        pass

    async def __aenter__(self):
        return self

    async def __aexit__(self, exc_type, exc, tb):
        return False

    async def head(self, url):
        return FakeResponse(
            status_code=200,
            headers={
                "Server": "nginx/1.18.0",
                "X-Powered-By": "PHP/8.1",
                # missing most security headers on purpose
            },
            text="",
            url=url,
        )

    async def get(self, url):
        if url.endswith("/robots.txt"):
            return FakeResponse(200, {"Content-Type": "text/plain"}, "User-agent: *\nDisallow: /admin", url)
        return FakeResponse(200, {"Server": "nginx/1.18.0"}, "<html></html>", url)


def test_scan_requires_authorization():
    client = TestClient(app)
    r = client.post("/api/v1/scan", json={"url": "https://example.com", "authorized": False})
    assert r.status_code == 422 or r.status_code == 400


def test_scan_authorized_returns_findings(monkeypatch):
    monkeypatch.setattr(scanner.httpx, "AsyncClient", FakeAsyncClient)
    client = TestClient(app)
    r = client.post("/api/v1/scan", json={"url": "https://example.com", "authorized": True})
    assert r.status_code == 200
    data = r.json()
    assert data["authorized"] is True
    assert data["score"] <= 100
    rule_ids = {f["rule_id"] for f in data["findings"]}
    assert "WEB-HTTPS" in rule_ids
    assert "WEB-SERVER-VERSION" in rule_ids
    assert "WEB-X-POWERED-BY" in rule_ids
    assert data["report_id"]
