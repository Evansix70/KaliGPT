"""In-memory sliding-window rate limiting (per client IP + hashed API key).

Protects expensive endpoints (/chat, /chat/stream, /scan) from abuse and
credential brute-forcing. State is per process; for multi-worker deployments
replace the store with a shared backend (e.g. Redis).
"""

from __future__ import annotations

import hashlib
import json
import threading
import time
from collections import deque
from typing import Deque, Dict, Tuple

from starlette.types import ASGIApp, Message, Receive, Scope, Send


class SlidingWindowLimiter:
    def __init__(self, max_requests: int, window_seconds: float = 60.0) -> None:
        self.max_requests = max(1, int(max_requests))
        self.window_seconds = float(window_seconds)
        self._hits: Dict[str, Deque[float]] = {}
        self._lock = threading.Lock()

    def allow(self, key: str) -> Tuple[bool, float]:
        """Return (allowed, retry_after_seconds)."""
        allowed, retry_after, _, _ = self.allow_with_stats(key)
        return allowed, retry_after

    def allow_with_stats(self, key: str) -> Tuple[bool, float, int, int]:
        """Return (allowed, retry_after_seconds, remaining, reset_seconds)."""
        now = time.monotonic()
        cutoff = now - self.window_seconds
        with self._lock:
            hits = self._hits.setdefault(key, deque())
            while hits and hits[0] <= cutoff:
                hits.popleft()
            if len(hits) >= self.max_requests:
                retry_after = max(1.0, hits[0] + self.window_seconds - now)
                return False, retry_after, 0, max(1, int(retry_after + 0.999))
            hits.append(now)
            # Bound memory: drop stale keys periodically.
            if len(self._hits) > 2000:
                for k in list(self._hits):
                    dq = self._hits[k]
                    while dq and dq[0] <= cutoff:
                        dq.popleft()
                    if not dq:
                        del self._hits[k]
            reset = max(1, int(hits[0] + self.window_seconds - now + 0.999))
            remaining = max(0, self.max_requests - len(hits))
            return True, 0.0, remaining, reset

    def reset(self) -> None:
        with self._lock:
            self._hits.clear()


def _client_key(scope: Scope) -> str:
    client = scope.get("client")
    ip = client[0] if client and len(client) > 0 else "unknown"
    api_key_hash = ""
    for name, value in scope.get("headers", []):
        if name.lower() == b"x-api-key":
            api_key_hash = hashlib.sha256(value).hexdigest()[:16]
            break
    return f"{ip}:{api_key_hash}"


class RateLimitMiddleware:
    def __init__(
        self,
        app: ASGIApp,
        *,
        enabled: bool = True,
        general: int = 120,
        chat: int = 30,
        scan: int = 10,
        window_seconds: float = 60.0,
    ) -> None:
        self.app = app
        self.enabled = enabled
        self.window_seconds = window_seconds
        self.limiters = {
            "general": SlidingWindowLimiter(general, window_seconds),
            "chat": SlidingWindowLimiter(chat, window_seconds),
            "scan": SlidingWindowLimiter(scan, window_seconds),
        }

    def _bucket(self, path: str) -> str:
        if path.startswith("/api/v1/chat"):
            return "chat"
        # AI-augmented analysis performs an upstream provider call per request,
        # so it shares the chat budget rather than the general one.
        if path == "/api/v1/analyze/ai" or path == "/api/v1/tools/analyze":
            return "chat"
        if path == "/api/v1/scan":
            return "scan"
        return "general"

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http" or not self.enabled:
            await self.app(scope, receive, send)
            return
        path = scope.get("path", "")
        if path == "/health":
            await self.app(scope, receive, send)
            return

        limiter = self.limiters[self._bucket(path)]
        allowed, retry_after, remaining, reset = limiter.allow_with_stats(_client_key(scope))
        if allowed:
            async def send_with_quota(message: dict) -> None:
                if message["type"] == "http.response.start":
                    headers = list(message.get("headers", []))
                    headers.extend([
                        (b"x-ratelimit-limit", str(limiter.max_requests).encode()),
                        (b"x-ratelimit-remaining", str(remaining).encode()),
                        (b"x-ratelimit-reset", str(reset).encode()),
                    ])
                    message = {**message, "headers": headers}
                await send(message)

            await self.app(scope, receive, send_with_quota)
            return

        retry_int = max(1, int(retry_after + 0.999))
        body = json.dumps({
            "error": {"code": "RATE_LIMIT_EXCEEDED", "message": "Rate limit exceeded. Try again later.", "retry_after": retry_int},
            "detail": "Rate limit exceeded. Try again later.",
        }).encode()
        await send({
            "type": "http.response.start",
            "status": 429,
            "headers": [
                (b"content-type", b"application/json"),
                (b"content-length", str(len(body)).encode()),
                (b"retry-after", str(retry_int).encode()),
                (b"x-ratelimit-limit", str(limiter.max_requests).encode()),
                (b"x-ratelimit-remaining", b"0"),
                (b"x-ratelimit-reset", str(retry_int).encode()),
            ],
        })
        await send({"type": "http.response.body", "body": body})
