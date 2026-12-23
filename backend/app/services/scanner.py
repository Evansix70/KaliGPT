from __future__ import annotations

from typing import List
from urllib.parse import urlparse
import httpx

from ..models import Finding


SECURITY_HEADERS = {
    "content-security-policy": ("high", "Missing Content-Security-Policy header.", "Add a strict CSP to reduce XSS and injection risk."),
    "strict-transport-security": ("medium", "Missing Strict-Transport-Security (HSTS) header.", "Enable HSTS (with preload only when ready) to enforce HTTPS."),
    "x-content-type-options": ("medium", "Missing X-Content-Type-Options header.", "Set 'X-Content-Type-Options: nosniff'."),
    "x-frame-options": ("medium", "Missing X-Frame-Options header.", "Set 'X-Frame-Options: DENY' or 'SAMEORIGIN' (or use CSP frame-ancestors)."),
    "referrer-policy": ("low", "Missing Referrer-Policy header.", "Set a conservative Referrer-Policy (e.g. 'strict-origin-when-cross-origin')."),
    "permissions-policy": ("low", "Missing Permissions-Policy header.", "Set a Permissions-Policy to disable unused browser features."),
}


def _normalize_url(url: str) -> str:
    p = urlparse(url)
    if not p.scheme:
        return "https://" + url
    return url


async def scan_url(url: str, *, authorized: bool, checks: list[str]) -> tuple[int, list[Finding], str]:
    if not authorized:
        raise ValueError("Scan refused: authorized=true is required. Only scan targets you own or have explicit permission to test.")

    url = _normalize_url(str(url))
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise ValueError("Only http/https URLs are supported.")
    if not parsed.netloc:
        raise ValueError("Invalid URL.")

    findings: List[Finding] = []
    checks_set = {c.lower().strip() for c in (checks or [])}

    # Basic TLS/HTTPS check
    if "tls" in checks_set or "headers" in checks_set:
        if parsed.scheme != "https":
            findings.append(Finding(
                rule_id="WEB-NO-HTTPS",
                severity="high",
                message="Target is not using HTTPS.",
                recommendation="Serve the site over HTTPS with a valid TLS certificate and redirect HTTP to HTTPS.",
            ))
        else:
            findings.append(Finding(
                rule_id="WEB-HTTPS",
                severity="info",
                message="Target uses HTTPS.",
                recommendation="Ensure TLS configuration is strong (TLS 1.2+), certificate is valid, and HSTS is enabled.",
            ))

    headers = {}
    cookies = []
    status_code = None
    server_header = None
    final_url = url
    error = None

    # Safe, non-intrusive request
    try:
        timeout = httpx.Timeout(10.0, connect=5.0)
        async with httpx.AsyncClient(timeout=timeout, follow_redirects=True, headers={
            "User-Agent": "KaliGPT-FULL-PRO/1.0 (authorized defensive scan)"
        }) as client:
            # Prefer HEAD, fall back to GET
            try:
                resp = await client.head(url)
                if resp.status_code >= 405 or resp.status_code == 400:
                    resp = await client.get(url)
            except Exception:
                resp = await client.get(url)
            status_code = resp.status_code
            final_url = str(resp.url)
            headers = {k.lower(): v for k, v in resp.headers.items()}
            server_header = headers.get("server")
            # cookie flags from Set-Cookie headers (httpx combines; also check raw)
            raw_cookies = resp.headers.get_list("set-cookie")
            cookies = raw_cookies or []
    except Exception as e:
        error = str(e)[:300]
        findings.append(Finding(
            rule_id="WEB-REQUEST-FAILED",
            severity="info",
            message=f"Could not fetch the target for header analysis: {error}",
            recommendation="Verify the URL is reachable, uses HTTPS, and that you are authorized to test it.",
        ))

    # Header checks
    if "headers" in checks_set and headers:
        for h, (sev, msg, rec) in SECURITY_HEADERS.items():
            if h not in headers:
                findings.append(Finding(
                    rule_id=f"WEB-MISSING-{h.upper().replace('-', '_')}",
                    severity=sev,  # type: ignore
                    message=msg,
                    recommendation=rec,
                ))
        # Info disclosure
        if server_header:
            # flag if it looks versioned
            if any(ch.isdigit() for ch in server_header):
                findings.append(Finding(
                    rule_id="WEB-SERVER-VERSION",
                    severity="low",
                    message=f"Server header discloses version info: '{server_header}'.",
                    recommendation="Minimize version disclosure in Server/X-Powered-By headers where possible.",
                ))
        x_powered = headers.get("x-powered-by")
        if x_powered:
            findings.append(Finding(
                rule_id="WEB-X-POWERED-BY",
                severity="low",
                message=f"X-Powered-By header disclosed: '{x_powered}'.",
                recommendation="Remove X-Powered-By to reduce fingerprinting.",
            ))

    # Cookie checks
    if "cookies" in checks_set and cookies:
        for c in cookies:
            cl = c.lower()
            name = c.split("=", 1)[0].strip() if "=" in c else "(unknown)"
            missing = []
            if "secure" not in cl:
                missing.append("Secure")
            if "httponly" not in cl:
                missing.append("HttpOnly")
            if "samesite" not in cl:
                missing.append("SameSite")
            if missing:
                findings.append(Finding(
                    rule_id="WEB-COOKIE-FLAGS",
                    severity="medium",
                    message=f"Cookie '{name}' missing flags: {', '.join(missing)}.",
                    recommendation="Set Secure, HttpOnly, and an appropriate SameSite attribute on sensitive cookies.",
                ))

    # Info/robots check (non-intrusive GET of robots.txt)
    if "info" in checks_set and not error:
        try:
            robots_url = f"{parsed.scheme}://{parsed.netloc}/robots.txt"
            async with httpx.AsyncClient(timeout=6.0, follow_redirects=True, headers={"User-Agent": "KaliGPT-FULL-PRO/1.0"}) as client:
                r = await client.get(robots_url)
                if r.status_code == 200 and "disallow" in r.text.lower():
                    # informational only - not a vuln, but worth noting
                    findings.append(Finding(
                        rule_id="WEB-ROBOTS-DISCLOSURE",
                        severity="info",
                        message="robots.txt found with Disallow entries (may reveal sensitive paths).",
                        recommendation="Ensure robots.txt does not expose sensitive endpoints; do not rely on it for security.",
                    ))
        except Exception:
            pass

    # Score (simple, defensive heuristic)
    score = 100
    penalty = {"critical": 25, "high": 15, "medium": 8, "low": 3, "info": 0}
    for f in findings:
        score -= penalty.get(f.severity, 0)
    score = max(0, min(100, score))

    # De-dup
    seen = set()
    uniq: List[Finding] = []
    for f in findings:
        key = (f.rule_id, f.message)
        if key in seen:
            continue
        seen.add(key)
        uniq.append(f)

    sev_order = {"critical": 0, "high": 1, "medium": 2, "low": 3, "info": 4}
    uniq.sort(key=lambda x: sev_order.get(x.severity, 9))

    summary_parts = [f"Authorized scan for {final_url}"]
    if status_code is not None:
        summary_parts.append(f"HTTP {status_code}")
    summary_parts.append(f"score {score}/100")
    summary_parts.append(f"{len(uniq)} finding(s)")
    summary = ". ".join(summary_parts) + "."

    return score, uniq, summary
