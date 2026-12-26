"""F5: real-tool-output AI analysis, tool validation, scope fields."""
from fastapi.testclient import TestClient

from app.config import settings
from app.main import create_app
from app.services import tool_analysis
from app.services.ai_errors import AiError, ProviderKeyMissing
from app.services.report_store import reset_reports


def setup_function():
    reset_reports()


# ---- validate_tool_run ----

def test_validate_accepts_known_tool_and_caps_output():
    tool, target, code, out = tool_analysis.validate_tool_run(
        "nmap", "https://lab.local", 0, "PORT STATE SERVICE\n22/tcp open ssh"
    )
    assert tool == "nmap"
    assert target == "https://lab.local"
    assert code == 0
    assert "22/tcp" in out


def test_validate_rejects_unknown_tool():
    try:
        tool_analysis.validate_tool_run("someunknowntool", "x", 0, "out")
        assert False, "should raise"
    except AiError as e:
        assert "Unsupported tool" in e.message


def test_validate_rejects_empty_output():
    try:
        tool_analysis.validate_tool_run("nmap", "x", 0, "   ")
        assert False, "should raise"
    except AiError as e:
        assert "empty" in e.message.lower()


def test_validate_rejects_bad_exit_code():
    try:
        tool_analysis.validate_tool_run("nmap", "x", 999, "out")
        assert False, "should raise"
    except AiError:
        pass


# ---- tool_analysis_messages (anti-fabrication prompt) ----

def test_prompt_includes_real_output_and_anti_fabrication_rules():
    msgs = tool_analysis.tool_analysis_messages("nmap", "10.10.10.5", 0, "22/tcp open ssh")
    content = msgs[0].content
    assert "22/tcp open ssh" in content
    assert "do NOT invent" in content
    assert "AUTHORIZED lab target" in content
    assert "Never provide exploitation instructions" in content


def test_prompt_redacts_secrets_from_tool_output():
    secret = "sk-OUTPUTSECRET123456"
    msgs = tool_analysis.tool_analysis_messages("nikto", "lab", 0, f"+ OSVDB-123: /admin password=sk {secret}")
    assert secret not in msgs[0].content
    assert "[REDACTED]" in msgs[0].content


def test_prompt_truncates_oversized_output():
    big = "line\n" * 5000  # ~25k chars > 10k cap
    msgs = tool_analysis.tool_analysis_messages("nmap", "lab", 0, big)
    assert "(output truncated)" in msgs[0].content
    assert len(msgs[0].content) <= tool_analysis.MAX_TOOL_OUTPUT_CHARS + 1200


# ---- POST /api/v1/tools/analyze ----

def test_tools_analyze_success_stores_real_output_and_ai_summary(monkeypatch):
    async def fake_chat(messages, *, language="en", temperature=0.2, max_tokens=1024, **kw):
        return {"reply": "SSH on port 22 observed. Remediation: disable password auth.", "provider": "openrouter", "model": "openrouter/free"}
    monkeypatch.setattr("app.routers.tools.chat_completion", fake_chat)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "nmap", "target": "10.10.10.5", "exit_code": 0,
              "output": "PORT STATE SERVICE\n22/tcp open ssh"},
    )
    assert r.status_code == 200
    body = r.json()
    assert body["ai_summary"].startswith("SSH on port 22")
    assert body["report_id"]

    detail = client.get(f"/api/v1/reports/{body['report_id']}")
    payload = detail.json()["payload"]
    assert payload["tool"] == "nmap"
    assert "22/tcp open ssh" in payload["output"]
    assert payload["ai_summary"].startswith("SSH")


def test_tools_analyze_structured_error_on_upstream_failure(monkeypatch):
    async def failing(messages, **kw):
        raise ProviderKeyMissing("OPENROUTER_API_KEY is not configured.")
    monkeypatch.setattr("app.routers.tools.chat_completion", failing)

    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "nmap", "target": "10.10.10.5", "exit_code": 0, "output": "22/tcp open ssh"},
    )
    assert r.status_code == 502
    assert r.json()["error"]["code"] == "PROVIDER_KEY_MISSING"


def test_tools_analyze_rejects_unknown_tool_with_structured_error():
    client = TestClient(create_app())
    r = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "metasploit", "target": "10.10.10.5", "exit_code": 0, "output": "x"},
    )
    assert r.status_code == 502
    assert "Unsupported tool" in r.json()["error"]["message"]


def test_tools_analyze_uses_chat_rate_bucket(monkeypatch):
    monkeypatch.setattr(settings, "rate_limit_enabled", True)
    monkeypatch.setattr(settings, "rate_limit_chat", 1)
    monkeypatch.setattr(settings, "rate_limit_general", 50)

    async def ok(messages, **kw):
        return {"reply": "ok", "provider": "p", "model": "m"}
    monkeypatch.setattr("app.routers.tools.chat_completion", ok)

    client = TestClient(create_app())
    first = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "nmap", "target": "10.10.10.5", "exit_code": 0, "output": "x"},
    )
    assert first.status_code == 200
    second = client.post(
        "/api/v1/tools/analyze",
        json={"tool": "nmap", "target": "10.10.10.5", "exit_code": 0, "output": "x"},
    )
    assert second.status_code == 429


def test_tool_run_reports_are_listed_and_filterable():
    from app.services.report_store import add_report
    add_report(
        report_type="tool_run",
        target="10.10.10.5",
        summary="nmap run",
        payload={"tool": "nmap"},
    )
    client = TestClient(create_app())
    items = client.get("/api/v1/reports").json()["items"]
    assert any(it["type"] == "tool_run" for it in items)
