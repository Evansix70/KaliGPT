import time

from fastapi import APIRouter

from ..config import settings
from ..services.model_catalog import api_key_for
from ..services.report_store import list_reports

router = APIRouter(tags=["health"])

# Process start reference for uptime reporting (set at import time).
_STARTED_AT = time.monotonic()


@router.get("/health")
async def health():
    return {
        "status": "ok",
        "app": settings.app_name,
        "env": settings.app_env,
        "default_provider": settings.default_provider,
        "default_model": settings.default_model,
        # F4 additive observability fields (existing clients ignore them):
        "version": "1.0.0",
        "uptime_seconds": int(time.monotonic() - _STARTED_AT),
        "providers": {
            "openai": bool(api_key_for("openai")),
            "openrouter": bool(api_key_for("openrouter")),
        },
        "reports_count": len(list_reports(limit=500)),
    }
