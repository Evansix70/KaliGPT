"""HTTP security headers applied to every backend response.

The scanner checks these headers on scanned targets; the backend must set the
same defensive baseline itself: nosniff, framing denied, no referrer leakage,
and HSTS in production (cleartext dev HTTP must not advertise HSTS).
"""

from __future__ import annotations

from starlette.types import ASGIApp, Message, Receive, Scope, Send

from .config import settings

_BASE_HEADERS = [
    (b"x-content-type-options", b"nosniff"),
    (b"x-frame-options", b"DENY"),
    (b"referrer-policy", b"no-referrer"),
]

_HSTS_HEADER = (b"strict-transport-security", b"max-age=31536000; includeSubDomains")


class SecurityHeadersMiddleware:
    """Outermost middleware so 429/404/CORS responses also carry the headers."""

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        headers = list(_BASE_HEADERS)
        if settings.app_env.strip().lower() == "production":
            headers.append(_HSTS_HEADER)

        async def send_with_headers(message: Message) -> None:
            if message["type"] == "http.response.start":
                message = {
                    **message,
                    "headers": list(message.get("headers", [])) + headers,
                }
            await send(message)

        await self.app(scope, receive, send_with_headers)
