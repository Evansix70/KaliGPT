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

    cors_origins: str = field(default_factory=lambda: _get("CORS_ORIGINS", "*"))

    openai_api_key: str = field(default_factory=lambda: _get("OPENAI_API_KEY", ""))
    openrouter_api_key: str = field(default_factory=lambda: _get("OPENROUTER_API_KEY", ""))

    default_provider: str = field(default_factory=lambda: _get("DEFAULT_PROVIDER", "openrouter"))
    default_model: str = field(default_factory=lambda: _get("DEFAULT_MODEL", "openrouter/free"))

    openrouter_site_url: str = field(default_factory=lambda: _get("OPENROUTER_SITE_URL", "https://localhost"))
    openrouter_app_name: str = field(default_factory=lambda: _get("OPENROUTER_APP_NAME", "KaliGPT-FULL-PRO"))

    reports_file: str = field(default_factory=lambda: _get("REPORTS_FILE", "data/reports.json"))

    def cors_origin_list(self) -> List[str]:
        if self.cors_origins.strip() == "*":
            return ["*"]
        return [o.strip() for o in self.cors_origins.split(",") if o.strip()]


settings = Settings()
