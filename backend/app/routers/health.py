from fastapi import APIRouter
from ..config import settings

router = APIRouter(tags=["health"])


@router.get("/health")
async def health():
    return {
        "status": "ok",
        "app": settings.app_name,
        "env": settings.app_env,
        "default_provider": settings.default_provider,
        "default_model": settings.default_model,
    }
