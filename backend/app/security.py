import hmac

from fastapi import Header, HTTPException, status
from .config import settings


async def verify_api_key(x_api_key: str | None = Header(default=None)) -> None:
    """Optional backend API key check.

    If APP_API_KEY is configured, clients must send it via X-API-Key header.
    This protects the backend from unauthorized use. AI provider keys remain server-side.
    """
    expected = settings.app_api_key.strip()
    if not expected:
        if settings.app_env.strip().lower() == "production":
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail={
                    "code": "AUTH_NOT_CONFIGURED",
                    "message": "APP_API_KEY must be set when APP_ENV=production.",
                },
                headers={"WWW-Authenticate": "ApiKey"},
            )
        return  # no backend key configured (dev mode)
    if not x_api_key or not hmac.compare_digest(x_api_key, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid or missing X-API-Key",
            headers={"WWW-Authenticate": "ApiKey"},
        )
