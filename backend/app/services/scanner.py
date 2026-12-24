from __future__ import annotations

import ipaddress
import socket
from typing import List
from urllib.parse import urljoin, urlparse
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

ALLOWED_CHECKS = {"headers", "tls", "cookies", "info"}
BLOCKED_HOSTNAMES = {"localhost", "metadata", "metadata.google.internal", "instance-data"}
MAX_REDIRECTS = 3


def _normalize_url(url: str) -> str:
    p = urlparse(url)
    if not p.scheme:
        return "https://" + url
    return url


def _host_is_safe(hostname: str) -> bool:
    """SSRF guard: reject non-public hosts (loopback, RFC1918, link-local,
    cloud metadata, IPv6 local/reserved). Fail closed on DNS errors."""
    host = (hostname or "").strip().lower().rstrip(".")
    if not host:
        return False
    if host in BLOCKED_HOSTNAMES or host.endswith(".localhost") or host.endswith(".internal"):
        return False
    try:
        ip = ipaddress.ip_address(host)
        addresses = [ip]
    except ValueError:
        try:
            infos = socket.getaddrinfo(host, None)
        except Exception:
            return False
        addresses = []
        for info in infos:
            try:
                addresses.append(ipaddress.ip_address(info[4][0]))
            except ValueError:
                return False
        if not addresses:
            return False
    for ip in addresses:
        if (
            ip.is_private
            or ip.is_loopback
            or ip.is_link_local
            or ip.is_reserved
            or ip.is_multicast
            or ip.is_unspecified
            or getattr(ip, "is_site_local", False)
        ):
            return False
    return True


def _validate_target(url: str) -> None:
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise ValueError("Only http/https URLs are supported.")
    if not parsed.netloc or not parsed.hostname:
        raise ValueError("Invalid URL.")
    if parsed.username or parsed.password:
        raise ValueError("Credentials in scan URL are not allowed.")
    if not _host_is_safe(parsed.hostname):
        raise ValueError("Blocked target: only public hosts may be scanned (private/loopback/metadata targets are refused).")


async def scan_url(url: str, *, authorized: bool, checks: list[str]) -> tuple[int, list[Finding], str]:
    if not authorized:
        raise ValueError("Scan refused: authorized=true is required. Only scan targets you own or have explicit permission to test.")

    url = _normalize_url(str(url))
    _validate_target(url)
    parsed = urlparse(url)

    checks_set = {c.lower().strip() for c in (checks or [])}
    unknown = checks_set - ALLOWED_CHECKS
    if unknown:
        raise ValueError(f"Unknown scan checks: {', '.join(sorted(unknown))}. Allowed: {', '.join(sorted(ALLOWED_CHECKS))}")

    findings: List[Finding] = []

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

    # Safe, non-intrusive request with manual, validated redirect handling
    try:
        timeout = httpx.Timeout(10.0, connect=5.0)
        async with httpx.AsyncClient(timeout=timeout, follow_redirects=False, headers={
            "User-Agent": "KaliGPT-FULL-PRO/1.0 (authorized defensive scan)"
        }) as client:
            current = url
            for _ in range(MAX_REDIRECTS + 1):
                _validate_target(current)
                try:
                    resp = await client.head(current)
                    if resp.status_code >= 405 or resp.status_code == 400:
                        resp = await client.get(current)
                except Exception:
                    resp = await client.get(current)
                location = resp.headers.get("location")
                if resp.status_code in (301, 302, 303, 307, 308) and location:
                    nxt = urljoin(current, location)
                    if urlparse(nxt).scheme not in ("http", "https"):
                        raise ValueError("Redirect to unsupported scheme blocked.")
                    current = nxt
                    continue
                break
            else:
                raise ValueError("Too many redirects.")
            status_code = resp.status_code
            final_url = str(resp.url)
            headers = {k.lower(): v for k, v in resp.headers.items()}
            server_header = headers.get("server")
            raw_cookies = resp.headers.get_list("set-cookie")
            cookies = raw_cookies or []
    except ValueError:
        raise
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

    # Cookie checks (inspect attribute names, never the cookie value)
    if "cookies" in checks_set and cookies:
        for c in cookies:
            parts = c.split(";")
            name = parts[0].split("=", 1)[0].strip() if "=" in parts[0] else "(unknown)"
            attrs = {p.strip().lower() for p in parts[1:]}
            missing = [flag for flag in ("secure", "httponly", "samesite") if flag not in attrs and f"{flag}=" not in attrs]
            if missing:
                findings.append(Finding(
                    rule_id="WEB-COOKIE-FLAGS",
                    severity="medium",
                    message=f"Cookie '{name}' missing flags: {', '.join(missing)}.",
                    recommendation="Set Secure, HttpOnly, and an appropriate SameSite attribute on sensitive cookies.",
                ))

    # Info/robots check (non-intrusive GET of robots.txt, no redirects)
    if "info" in checks_set and not error:
        try:
            robots_url = f"{parsed.scheme}://{parsed.netloc}/robots.txt"
            async with httpx.AsyncClient(timeout=6.0, follow_redirects=False, headers={"User-Agent": "KaliGPT-FULL-PRO/1.0"}) as client:
                r = await client.get(robots_url)
                if r.status_code == 200 and "disallow" in r.text.lower():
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
