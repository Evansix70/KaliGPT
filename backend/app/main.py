from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from .config import settings
from .rate_limit import RateLimitMiddleware
from .routers import health, chat, analyze, scan, reports


def create_app() -> FastAPI:
    app = FastAPI(
        title=settings.app_name,
        version="1.0.0",
        description="KaliGPT FULL PRO - Defensive cybersecurity AI assistant backend (no root, authorized checks only).",
    )

    # Rate limiting first so CORS (added below, outermost) also wraps 429 responses.
    app.add_middleware(
        RateLimitMiddleware,
        enabled=settings.rate_limit_enabled,
        general=settings.rate_limit_general,
        chat=settings.rate_limit_chat,
        scan=settings.rate_limit_scan,
        window_seconds=settings.rate_limit_window_seconds,
    )
    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origin_list(),
        allow_credentials=False,  # No cookie/browser credentials are used.
        allow_methods=["GET", "POST", "OPTIONS"],
        allow_headers=["Authorization", "Content-Type", "X-API-Key"],
    )

    app.include_router(health.router)
    app.include_router(chat.router)
    app.include_router(analyze.router)
    app.include_router(scan.router)
    app.include_router(reports.router)

    return app


app = create_app()
