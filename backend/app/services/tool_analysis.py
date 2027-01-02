"""AI analysis of REAL tool output (nmap, nikto, gobuster, ...).

Anti-fabrication contract: the AI may only reference findings that are
actually present in the provided tool output. The prompt forbids invented
ports, hosts, or vulnerabilities, and the response is stored with the raw
(truncated, secret-redacted) output so the report always shows what the
tool really produced.
"""

from __future__ import annotations

from typing import List, Optional

from ..models import ChatMessage
from .ai_errors import AiError
from .analyzer import redact_secrets as redact_code

MAX_TOOL_OUTPUT_CHARS = 10000
ALLOWED_TOOLS = {
    "nmap", "whatweb", "nikto", "gobuster", "dnsenum", "sslscan",
    "sqlmap", "theHarvester", "whois", "dig",
    "nuclei", "msfconsole", "tshark", "traceroute", "hydra", "curl",
}


def validate_tool_run(
    tool: str,
    target: str,
    exit_code: Optional[int],
    output: str,
) -> tuple[str, str, int, str]:
    """Validate and normalize a tool-run payload. Raises AiError on bad input."""
    name = (tool or "").strip().lower()
    if name not in ALLOWED_TOOLS:
        raise AiError(
            f"Unsupported tool '{redact_tool_name(name)}'. Allowed: {', '.join(sorted(ALLOWED_TOOLS))}."
        )
    tgt = " ".join(str(target or "").split())
    if not tgt or len(tgt) > 253:
        raise AiError("A valid target (host, domain, or URL) is required.")
    code = exit_code if exit_code is not None else 0
    if code < 0 or code > 255:
        raise AiError("exit_code must be between 0 and 255.")
    text = str(output or "")
    if not text.strip():
        raise AiError("Tool output is empty; nothing to analyze. Run the tool first.")
    if len(text) > MAX_TOOL_OUTPUT_CHARS * 4:
        # Hard server-side cap; the app also truncates before sending.
        text = text[-(MAX_TOOL_OUTPUT_CHARS * 4):]
    return name, tgt, code, text


def redact_tool_name(name: str) -> str:
    return "".join(c for c in name if c.isalnum() or c in "._-")[:40] or "unknown"


def tool_analysis_messages(tool: str, target: str, exit_code: int, output: str) -> List[ChatMessage]:
    """Build the chat messages for analyzing real tool output."""
    redacted = redact_code(output)[:MAX_TOOL_OUTPUT_CHARS]
    if len(output) > MAX_TOOL_OUTPUT_CHARS:
        redacted += "\n... (output truncated)"

    user_content = (
        "Analyze the following REAL output from a security tool run against an "
        "AUTHORIZED lab target. Base every statement strictly on the lines present "
        "in the output — do NOT invent ports, hosts, versions, or vulnerabilities "
        "that are not visible below. If something is ambiguous, say so.\n\n"
        f"Tool: {tool}\n"
        f"Target: {target}\n"
        f"Exit code: {exit_code}\n\n"
        f"Tool output (secrets redacted, may be truncated):\n"
        "---BEGIN OUTPUT---\n"
        f"{redacted}\n"
        "---END OUTPUT---\n\n"
        "Respond with: (1) a short summary of what was observed, (2) each notable "
        "finding with its severity and the exact output line it came from, "
        "(3) concrete defensive remediation steps, (4) suggested next tool runs "
        "within the same authorized scope. Never provide exploitation instructions."
    )
    return [ChatMessage(role="user", content=user_content)]
