from __future__ import annotations

import re
from typing import List
from ..models import Finding


_SECRET_ASSIGNMENT = re.compile(
    r"(?i)(\b(?:api[_-]?key|secret|password|passwd|pwd|token|private[_-]?key)\b\s*[:=]\s*)(['\"])([^\n'\"]{4,})\2"
)
_SECRET_TOKENS = re.compile(
    r"(sk-[A-Za-z0-9_-]{12,}|ghp_[A-Za-z0-9]{20,}|AIza[0-9A-Za-z\-_]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)"
)


def redact_secrets(text: str) -> str:
    """Remove literal secret values from snippets before returning or storing them."""
    redacted = _SECRET_ASSIGNMENT.sub(lambda m: f"{m.group(1)}{m.group(2)}[REDACTED]{m.group(2)}", text)
    return _SECRET_TOKENS.sub("[REDACTED]", redacted)


RULES: dict[str, list[dict]] = {
    "python": [
        {"id": "PY-EVAL", "pattern": r"\b(eval|exec)\s*\(", "severity": "high",
         "message": "Use of eval/exec can lead to code injection.",
         "recommendation": "Avoid eval/exec. Use safe parsing (ast.literal_eval) or explicit dispatch."},
        {"id": "PY-SUBPROCESS", "pattern": r"\b(subprocess\.(Popen|call|run)|os\.system)\s*\(", "severity": "high",
         "message": "Shell/command execution can be dangerous if input is untrusted.",
         "recommendation": "Avoid shell=True, validate inputs, use allowlists, and prefer safe APIs."},
        {"id": "PY-PICKLE", "pattern": r"\bpickle\.(loads|load)\s*\(", "severity": "high",
         "message": "Unpickling untrusted data can execute arbitrary code.",
         "recommendation": "Never unpickle untrusted data. Use JSON or a safe serialization format."},
        {"id": "PY-YAML-UNSAFE", "pattern": r"yaml\.load\s*\([^\)]*\)", "severity": "medium",
         "message": "yaml.load can be unsafe without a safe Loader.",
         "recommendation": "Use yaml.safe_load() or specify Loader=yaml.SafeLoader."},
        {"id": "PY-HARDCODED-SECRET", "pattern": r"(?i)(api[_-]?key|secret|password|token)\s*=\s*['\"][^'\"]{6,}['\"]", "severity": "medium",
         "message": "Possible hardcoded secret detected.",
         "recommendation": "Move secrets to environment variables or a secret manager."},
        {"id": "PY-SQL-CONCAT", "pattern": r"(?i)(execute|cursor\.execute)\s*\(\s*([f\"'].*(SELECT|INSERT|UPDATE|DELETE).*(\+|%s|{)|\".*\" \+)", "severity": "high",
         "message": "Possible SQL query built via string concatenation/formatting.",
         "recommendation": "Use parameterized queries/placeholders instead of string concatenation."},
    ],
    "php": [
        {"id": "PHP-EVAL", "pattern": r"\b(eval|assert|create_function)\s*\(", "severity": "critical",
         "message": "Dangerous dynamic code execution function detected.",
         "recommendation": "Remove dynamic execution. Use safe, explicit logic."},
        {"id": "PHP-SYSTEM", "pattern": r"\b(system|exec|shell_exec|passthru|popen|proc_open)\s*\(", "severity": "critical",
         "message": "Command execution function can lead to command injection.",
         "recommendation": "Avoid shell commands. If unavoidable, strictly validate/allowlist inputs and escape properly."},
        {"id": "PHP-INCLUDE", "pattern": r"\b(include|include_once|require|require_once)\s*\(\s*\$" , "severity": "high",
         "message": "Dynamic include with variable may allow file inclusion attacks.",
         "recommendation": "Use a fixed allowlist of files; never include paths from user input."},
        {"id": "PHP-SQL-CONCAT", "pattern": r"(?i)(mysql_query|mysqli_query|->query)\s*\(\s*.*\$.*\)", "severity": "high",
         "message": "Possible SQL query built with variable interpolation.",
         "recommendation": "Use prepared statements (PDO/mysqli) with bound parameters."},
        {"id": "PHP-HARDCODED-SECRET", "pattern": r"(?i)(password|api[_-]?key|secret|token)\s*=\s*['\"][^'\"]{6,}['\"]", "severity": "medium",
         "message": "Possible hardcoded secret detected.",
         "recommendation": "Store secrets outside code (env/config) and rotate exposed credentials."},
        {"id": "PHP-WEAK-CRYPTO", "pattern": r"\b(md5|sha1)\s*\(", "severity": "medium",
         "message": "Weak hash function detected.",
         "recommendation": "Use password_hash/password_verify for passwords or hash('sha256'/'sha512') for integrity as appropriate."},
    ],
    "javascript": [
        {"id": "JS-EVAL", "pattern": r"\b(eval|Function)\s*\(", "severity": "high",
         "message": "Use of eval/Function can lead to code injection.",
         "recommendation": "Avoid dynamic code execution. Use safe parsers and explicit logic."},
        {"id": "JS-INNERHTML", "pattern": r"\.\s*(innerHTML|outerHTML)\s*=", "severity": "high",
         "message": "Assigning to innerHTML can lead to XSS if content is untrusted.",
         "recommendation": "Use textContent or sanitize/escape untrusted content before rendering."},
        {"id": "JS-DOCUMENT-WRITE", "pattern": r"\bdocument\.write\s*\(", "severity": "medium",
         "message": "document.write can introduce XSS and bad practices.",
         "recommendation": "Use safe DOM APIs and proper templating."},
        {"id": "JS-HARDCODED-SECRET", "pattern": r"(?i)(api[_-]?key|secret|password|token)\s*[:=]\s*['\"][^'\"]{6,}['\"]", "severity": "medium",
         "message": "Possible hardcoded secret detected.",
         "recommendation": "Do not embed secrets in client-side code. Use backend proxies/env vars."},
        {"id": "JS-CHILD-PROCESS", "pattern": r"\b(child_process|execSync|spawnSync|exec)\s*\(", "severity": "high",
         "message": "Command execution may be dangerous with untrusted input.",
         "recommendation": "Validate inputs strictly and avoid shell execution."},
    ],
    "html": [
        {"id": "HTML-INLINE-SCRIPT", "pattern": r"(?i)<script(?![^>]*\bsrc=)[^>]*>.*?</script>", "severity": "low",
         "message": "Inline script detected; consider CSP compatibility and XSS surface.",
         "recommendation": "Move scripts to external files and use a strict Content-Security-Policy."},
        {"id": "HTML-INLINE-EVENT", "pattern": r"(?i)\son\w+\s*=\s*['\"]", "severity": "medium",
         "message": "Inline event handler detected.",
         "recommendation": "Use addEventListener in JS and a strict CSP."},
        {"id": "HTML-MIXED-CONTENT", "pattern": r"(?i)(src|href|action)\s*=\s*['\"]http://", "severity": "medium",
         "message": "HTTP (non-HTTPS) resource reference detected.",
         "recommendation": "Use HTTPS to prevent mixed-content and MITM risks."},
        {"id": "HTML-NO-CSP-META", "pattern": r"(?i)<meta[^>]+http-equiv=['\"]Content-Security-Policy['\"]", "severity": "info",
         "message": "CSP meta tag present (good signal).",
         "recommendation": "Ensure the CSP is strict and tested.", "invert": True},
    ],
    "css": [
        {"id": "CSS-EXTERNAL-HTTP", "pattern": r"(?i)url\(\s*['\"]?http://", "severity": "medium",
         "message": "External HTTP resource in CSS.",
         "recommendation": "Use HTTPS for all external resources."},
        {"id": "CSS-IMPORT-HTTP", "pattern": r"(?i)@import\s+['\"]http://", "severity": "medium",
         "message": "CSS import over HTTP.",
         "recommendation": "Use HTTPS or bundle assets locally."},
    ],
}

SECRET_GENERIC = {
    "id": "GEN-HARDCODED-SECRET",
    "pattern": r"(?i)(aws_secret|private_key|BEGIN RSA PRIVATE KEY|ghp_[A-Za-z0-9]{20,}|AIza[0-9A-Za-z\-_]{20,})",
    "severity": "high",
    "message": "Potential secret or private key material detected.",
    "recommendation": "Remove secrets from source, rotate them, and load from a secure secret store.",
}


def analyze_code(code: str, language: str, filename: str | None = None) -> list[Finding]:
    lang = language.lower().strip()
    rules = list(RULES.get(lang, []))
    # add generic secret rule for all languages
    rules.append(SECRET_GENERIC)

    findings: List[Finding] = []
    lines = code.splitlines()
    for rule in rules:
        pattern = rule["pattern"]
        flags = re.MULTILINE | re.DOTALL
        try:
            regex = re.compile(pattern, flags)
        except re.error:
            continue

        # Special case: "invert" rule for HTML CSP presence - report as info only when present
        if rule.get("invert"):
            if regex.search(code):
                findings.append(Finding(
                    rule_id=rule["id"],
                    severity=rule["severity"],
                    line=None,
                    message=rule["message"],
                    recommendation=rule["recommendation"],
                    snippet=None,
                ))
            continue

        for i, line in enumerate(lines, start=1):
            if regex.search(line):
                snippet = redact_secrets(line.strip())
                if len(snippet) > 200:
                    snippet = snippet[:200] + "..."
                findings.append(Finding(
                    rule_id=rule["id"],
                    severity=rule["severity"],
                    line=i,
                    message=rule["message"],
                    recommendation=rule["recommendation"],
                    snippet=snippet,
                ))
        # Also catch multi-line patterns (like inline script blocks) if not found line-by-line
        if rule["id"] == "HTML-INLINE-SCRIPT" and not any(f.rule_id == rule["id"] for f in findings):
            m = regex.search(code)
            if m:
                # compute line number
                line_no = code[:m.start()].count("\n") + 1
                findings.append(Finding(
                    rule_id=rule["id"],
                    severity=rule["severity"],
                    line=line_no,
                    message=rule["message"],
                    recommendation=rule["recommendation"],
                    snippet="<script>...</script>",
                ))

    # de-duplicate identical (rule_id, line, snippet)
    seen = set()
    uniq: List[Finding] = []
    for f in findings:
        key = (f.rule_id, f.line, f.snippet)
        if key in seen:
            continue
        seen.add(key)
        uniq.append(f)

    # Sort by severity then line
    sev_order = {"critical": 0, "high": 1, "medium": 2, "low": 3, "info": 4}
    uniq.sort(key=lambda x: (sev_order.get(x.severity, 9), x.line or 0))
    return uniq


def summarize_findings(findings: list[Finding], language: str) -> str:
    if not findings:
        return f"No obvious risky patterns found in {language} code (static heuristic scan). Manual review is still recommended."
    counts: dict[str, int] = {}
    for f in findings:
        counts[f.severity] = counts.get(f.severity, 0) + 1
    parts = [f"{counts[k]} {k}" for k in ["critical", "high", "medium", "low", "info"] if k in counts]
    return f"Found {len(findings)} finding(s) in {language} code: " + ", ".join(parts) + "."
