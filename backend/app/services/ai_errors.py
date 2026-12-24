"""Structured, secret-safe error taxonomy for AI provider interactions.

Client-facing messages never contain raw upstream bodies, credentials, or stack
traces. Every error carries a stable `code` so the Android client can react
programmatically (e.g. point to Settings for a missing key or show a countdown
for an upstream rate limit).
"""

from __future__ import annotations

import re
from typing import Any, Optional

SECRET_PATTERNS = (
    re.compile(r"(?i)(sk-[A-Za-z0-9_\-]{8,})"),
    re.compile(r"(?i)(Bearer\s+[A-Za-z0-9._\-+/=]{8,})"),
    re.compile(r"(?i)(Authorization\s*[:=]\s*)[A-Za-z0-9._\-+/=]{8,}"),
    re.compile(r"(?i)(api[_-]?key\s*[:=]\s*)[A-Za-z0-9._\-+/=]{8,}"),
)


def redact_secrets(text: object, limit: int = 300) -> str:
    """Single-line, bounded, redacted text safe to return to clients."""
    clean = " ".join(str(text).split())
    for pattern in SECRET_PATTERNS:
        clean = pattern.sub("[REDACTED]", clean)
    return clean[:limit]


class AiError(Exception):
    code = "UPSTREAM_ERROR"
    status_code = 502

    def __init__(self, message: str, *, retry_after: Optional[int] = None) -> None:
        super().__init__(message)
        self.raw_message = message
        self.message = redact_secrets(message)
        self.retry_after = retry_after

    def as_dict(self) -> dict[str, Any]:
        out: dict[str, Any] = {"code": self.code, "message": self.message}
        if self.retry_after is not None:
            out["retry_after"] = self.retry_after
        return out


class UnsupportedProvider(AiError):
    code = "UNSUPPORTED_PROVIDER"
    status_code = 400


class InvalidModel(AiError):
    code = "INVALID_MODEL"
    status_code = 400


class ProviderKeyMissing(AiError):
    code = "PROVIDER_KEY_MISSING"
    status_code = 502


class ContextTooLong(AiError):
    code = "CONTEXT_TOO_LONG"
    status_code = 400


class ModelUnavailable(AiError):
    code = "MODEL_UNAVAILABLE"
    status_code = 502


class UpstreamRateLimit(AiError):
    code = "UPSTREAM_RATE_LIMIT"
    status_code = 429

    def __init__(self, message: str, *, retry_after: Optional[int] = None) -> None:
        super().__init__(message, retry_after=max(1, min(3600, int(retry_after or 1))))


class UpstreamTimeout(AiError):
    code = "UPSTREAM_TIMEOUT"
    status_code = 504


class UpstreamError(AiError):
    code = "UPSTREAM_ERROR"
    status_code = 502


def classify_http_status(status_code: int, body: str, *, retry_after: Optional[str] = None) -> AiError:
    """Map an upstream HTTP failure to a stable error without leaking body text."""
    wait: Optional[int] = None
    if retry_after:
        try:
            wait = max(1, int(float(retry_after)))
        except (TypeError, ValueError):
            wait = None
    snippet = redact_secrets(body, 180)
    if status_code in (401, 403):
        return ProviderKeyMissing(f"AI provider rejected the server API key ({status_code}). {snippet}")
    if status_code == 404:
        return ModelUnavailable(f"Model or endpoint not available at the AI provider. {snippet}")
    if status_code == 408 or status_code == 504:
        return UpstreamTimeout(f"AI provider timed out ({status_code}). Try again.")
    if status_code == 429:
        return UpstreamRateLimit(f"AI provider rate limit reached. {snippet}", retry_after=wait)
    if status_code == 400 and ("context" in snippet.lower() or "token" in snippet.lower()):
        return ContextTooLong(f"Request exceeds the model context limit. {snippet}")
    return UpstreamError(f"AI provider returned HTTP {status_code}. {snippet}")
