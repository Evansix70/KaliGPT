from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from .config import settings
from .routers import health, chat, analyze, scan, reports


def create_app() -> FastAPI:
    app = FastAPI(
        title=settings.app_name,
        version="1.0.0",
        description="KaliGPT FULL PRO - Defensive cybersecurity AI assistant backend (no root, authorized checks only).",
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origin_list(),
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    app.include_router(health.router)
    app.include_router(chat.router)
    app.include_router(analyze.router)
    app.include_router(scan.router)
    app.include_router(reports.router)

    return app


app = create_app()
