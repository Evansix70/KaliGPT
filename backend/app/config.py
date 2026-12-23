import os
from dataclasses import dataclass, field
from typing import List

try:
    from dotenv import load_dotenv
    load_dotenv()
except Exception:
    pass


def _get(name: str, default: str = "") -> str:
    return os.getenv(name, default)


@dataclass
class Settings:
    app_name: str = field(default_factory=lambda: _get("APP_NAME", "KaliGPT FULL PRO"))
    app_env: str = field(default_factory=lambda: _get("APP_ENV", "development"))
    app_api_key: str = field(default_factory=lambda: _get("APP_API_KEY", ""))

    cors_origins: str = field(default_factory=lambda: _get("CORS_ORIGINS", ""))

    rate_limit_enabled: bool = field(default_factory=lambda: _get("RATE_LIMIT_ENABLED", "true").lower() not in ("0", "false", "no"))
    rate_limit_general: int = field(default_factory=lambda: int(_get("RATE_LIMIT_GENERAL", "120")))
    rate_limit_chat: int = field(default_factory=lambda: int(_get("RATE_LIMIT_CHAT", "30")))
    rate_limit_scan: int = field(default_factory=lambda: int(_get("RATE_LIMIT_SCAN", "10")))
    rate_limit_window_seconds: float = field(default_factory=lambda: float(_get("RATE_LIMIT_WINDOW_SECONDS", "60")))

    openai_api_key: str = field(default_factory=lambda: _get("OPENAI_API_KEY", ""))
    openrouter_api_key: str = field(default_factory=lambda: _get("OPENROUTER_API_KEY", ""))

    default_provider: str = field(default_factory=lambda: _get("DEFAULT_PROVIDER", "openrouter"))
    default_model: str = field(default_factory=lambda: _get("DEFAULT_MODEL", "openrouter/free"))

    openrouter_site_url: str = field(default_factory=lambda: _get("OPENROUTER_SITE_URL", "https://localhost"))
    openrouter_app_name: str = field(default_factory=lambda: _get("OPENROUTER_APP_NAME", "KaliGPT-FULL-PRO"))

    reports_file: str = field(default_factory=lambda: _get("REPORTS_FILE", "data/reports.json"))

    def cors_origin_list(self) -> List[str]:
        raw = self.cors_origins.strip()
        if not raw:
            return []  # No browser origins allowed by default (native Android client needs no CORS).
        return [o.strip() for o in raw.split(",") if o.strip()]


settings = Settings()
