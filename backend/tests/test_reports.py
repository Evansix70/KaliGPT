from fastapi.testclient import TestClient
from app.main import app
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


def test_reports_list_and_detail():
    client = TestClient(app)
    # create a report via analyze
    code = "eval('x')"
    r = client.post("/api/v1/analyze", json={"code": code, "language": "python"})
    assert r.status_code == 200
    report_id = r.json()["report_id"]

    r2 = client.get("/api/v1/reports")
    assert r2.status_code == 200
    items = r2.json()["items"]
    assert len(items) >= 1
    assert items[0]["id"] == report_id

    r3 = client.get(f"/api/v1/reports/{report_id}")
    assert r3.status_code == 200
    detail = r3.json()
    assert detail["type"] == "analyze"
    assert detail["target"]
