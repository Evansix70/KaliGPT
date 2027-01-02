"""KaliGPT 2.0 — Advanced Security Laboratory: nuclei/msfconsole validation,
tool_run report filtering, and the professional-report payload contract."""
from fastapi.testclient import TestClient

from app.main import create_app
from app.services import tool_analysis
from app.services.ai_errors import AiError
from app.services.report_store import add_report, reset_reports


def setup_function():
    reset_reports()


# ---- validate_tool_run: new tools ----

def test_validate_accepts_nuclei():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "nuclei", "https://lab.local", 0, "[nuclei] [http-missing-security-headers] [medium]"
    )
    assert tool == "nuclei"
    assert "http-missing-security-headers" in out


def test_validate_accepts_msfconsole():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "msfconsole", "10.10.10.5", 0, "[*] 10.10.10.5:22 - TCP open"
    )
    assert tool == "msfconsole"
    assert "TCP open" in out


# ---- F9 diagnostics tools ----

def test_validate_accepts_tshark():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "tshark", "captures/lab.pcap", 0, "2 frames, 300 bytes"
    )
    assert tool == "tshark"


def test_validate_accepts_traceroute():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "traceroute", "10.10.10.5", 0, "1 192.168.1.1 1.2 ms"
    )
    assert tool == "traceroute"
    assert "192.168.1.1" in out


def test_validate_accepts_hydra():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "hydra", "10.10.10.5", 0,
        "[22][ssh] host: 10.10.10.5   login: admin   password: not-found"
    )
    assert tool == "hydra"
    assert "10.10.10.5" in out


def test_validate_accepts_curl_http_repeater():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "curl", "https://lab.local/login", 0,
        "HTTP/1.1 200 OK\nContent-Type: text/html\n\n<form>login</form>"
    )
    assert tool == "curl"
    assert "200 OK" in out


def test_tools_analyze_accepts_hydra(monkeypatch):
    async def fake_chat(messages, **kw):
        return {"reply": "SSH service resists the tested wordlist; no weak credentials found.", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.tools.chat_completion", fake_chat)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "hydra", "target": "10.10.10.5", "exit_code": 0,
              "output": "[22][ssh] host: 10.10.10.5 login: admin password: (not found)"},
    )
    assert r.status_code == 200
    assert r.json()["report_id"]


def test_tools_analyze_accepts_tshark(monkeypatch):
    async def fake_chat(messages, **kw):
        return {"reply": "Mostly HTTPS traffic observed.", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.tools.chat_completion", fake_chat)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "tshark", "target": "captures/lab.pcap", "exit_code": 0,
              "output": "TCP Conversations: 10.10.10.5 <-> 10.10.10.9"},
    )
    assert r.status_code == 200
    assert r.json()["report_id"]


def test_msf_output_summary_mentions_scanner_context():
    msgs = tool_analysis.tool_analysis_messages(
        "msfconsole", "10.10.10.5", 0, "[*] 10.10.10.5:22 - TCP open"
    )
    content = msgs[0].content
    assert "AUTHORIZED lab target" in content
    assert "Never provide exploitation instructions" in content


# ---- tool_run reports are filterable ----

def test_reports_filter_by_tool_run():
    add_report(report_type="tool_run", target="10.10.10.5", summary="nmap", payload={"tool": "nmap"})
    add_report(report_type="scan", target="https://x", summary="scan", payload={})
    client = TestClient(create_app())
    only_tool = client.get("/api/v1/reports?type=tool_run").json()["items"]
    assert len(only_tool) == 1
    assert only_tool[0]["type"] == "tool_run"
    all_items = client.get("/api/v1/reports").json()["items"]
    assert len(all_items) == 2  # no filter -> everything


def test_reports_rejects_unknown_type_filter_still():
    client = TestClient(create_app())
    r = client.get("/api/v1/reports?type=exploit")
    assert r.status_code == 422


# ---- analyze endpoint accepts the new tools ----

def test_tools_analyze_accepts_nuclei(monkeypatch):
    async def fake_chat(messages, *, language="en", max_tokens=900, **kw):
        return {"reply": "Missing security headers observed.", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.tools.chat_completion", fake_chat)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "nuclei", "target": "https://lab.local", "exit_code": 0,
              "output": "[nuclei] [http-missing-security-headers] [medium] https://lab.local"},
    )
    assert r.status_code == 200
    assert r.json()["report_id"]


def test_tools_analyze_accepts_msfconsole(monkeypatch):
    async def fake_chat(messages, **kw):
        return {"reply": "Port 22 open on lab host.", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.tools.chat_completion", fake_chat)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "msfconsole", "target": "10.10.10.5", "exit_code": 0,
              "output": "[*] 10.10.10.5:22 - TCP open"},
    )
    assert r.status_code == 200
    assert r.json()["ai_summary"].startswith("Port 22 open")
