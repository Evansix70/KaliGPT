from fastapi.testclient import TestClient
from app.main import app
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


def test_analyze_python_detects_eval_and_secret():
    client = TestClient(app)
    code = """
api_key = "sk-SECRET123456"
def run(x):
    return eval(x)
"""
    r = client.post("/api/v1/analyze", json={"code": code, "language": "python", "filename": "test.py"})
    assert r.status_code == 200
    data = r.json()
    rule_ids = {f["rule_id"] for f in data["findings"]}
    assert "PY-EVAL" in rule_ids
    assert "PY-HARDCODED-SECRET" in rule_ids
    assert data["report_id"]


def test_analyze_js_detects_innerhtml():
    client = TestClient(app)
    code = "document.getElementById('x').innerHTML = userInput;"
    r = client.post("/api/v1/analyze", json={"code": code, "language": "javascript"})
    assert r.status_code == 200
    data = r.json()
    rule_ids = {f["rule_id"] for f in data["findings"]}
    assert "JS-INNERHTML" in rule_ids


def test_analyze_html_detects_mixed_content():
    client = TestClient(app)
    code = '<html><head></head><body><img src="http://example.com/a.png"></body></html>'
    r = client.post("/api/v1/analyze", json={"code": code, "language": "html"})
    assert r.status_code == 200
    data = r.json()
    rule_ids = {f["rule_id"] for f in data["findings"]}
    assert "HTML-MIXED-CONTENT" in rule_ids
