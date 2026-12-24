"""Provider/model catalog with cached live discovery and static fallback.

Live discovery is best-effort: if an upstream catalog endpoint is unreachable
or an API key is missing, the curated static catalog is used so Settings and
/api/v1/config always remain usable.
"""

from __future__ import annotations

import hashlib
import time
from dataclasses import dataclass
from typing import Any, Dict, List, Optional, Tuple

import httpx

from ..config import settings

CACHE_TTL_SECONDS = 900
MAX_LIVE_MODELS = 80
# Minimum spacing between forced live refreshes so a client cannot use
# ?refresh=true to hammer upstream catalog APIs (free-tier abuse vector).
REFRESH_COOLDOWN_SECONDS = 60.0

_refresh_locks: Dict[str, float] = {}


def _refresh_allowed(now: float) -> bool:
    """One forced live refresh per cooldown window, process-wide."""
    last = _refresh_locks.get("last_forced_refresh", 0.0)
    if now - last < REFRESH_COOLDOWN_SECONDS:
        return False
    _refresh_locks["last_forced_refresh"] = now
    return True


@dataclass(frozen=True)
class ModelInfo:
    id: str
    name: str
    context_window: Optional[int] = None
    is_free: bool = False
    supports_streaming: bool = True
    max_tokens: int = 4096

    def as_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "context_window": self.context_window,
            "is_free": self.is_free,
            "supports_streaming": self.supports_streaming,
            "max_tokens": self.max_tokens,
        }


STATIC_MODELS: Dict[str, List[ModelInfo]] = {
    "openrouter": [
        ModelInfo("openrouter/free", "OpenRouter Free (auto)", context_window=128000, is_free=True),
        ModelInfo("meta-llama/llama-3.1-8b-instruct:free", "Llama 3.1 8B Instruct (free)", context_window=131072, is_free=True),
        ModelInfo("google/gemma-2-9b-it:free", "Gemma 2 9B IT (free)", context_window=8192, is_free=True),
        ModelInfo("mistralai/mistral-7b-instruct:free", "Mistral 7B Instruct (free)", context_window=32768, is_free=True),
        ModelInfo("openai/gpt-4o-mini", "GPT-4o mini (via OpenRouter)", context_window=128000, max_tokens=16384),
    ],
    "openai": [
        ModelInfo("gpt-4o-mini", "GPT-4o mini", context_window=128000, max_tokens=16384),
        ModelInfo("gpt-4.1-mini", "GPT-4.1 mini", context_window=1047576, max_tokens=32768),
        ModelInfo("gpt-4o", "GPT-4o", context_window=128000, max_tokens=16384),
    ],
}

PROVIDER_NAMES = {"openrouter": "OpenRouter", "openai": "OpenAI"}
PROVIDER_DEFAULT_MODELS = {"openrouter": "openrouter/free", "openai": "gpt-4o-mini"}

_cache: Dict[str, Tuple[float, str, List[ModelInfo], str]] = {}


def api_key_for(provider: str) -> str:
    if provider == "openai":
        return settings.openai_api_key.strip()
    if provider == "openrouter":
        return settings.openrouter_api_key.strip()
    return ""


def static_catalog(provider: str) -> List[ModelInfo]:
    return list(STATIC_MODELS.get(provider, []))


def _cache_key(provider: str) -> str:
    key = api_key_for(provider)
    return f"{provider}:{hashlib.sha256(key.encode()).hexdigest()[:12]}"


def clear_model_cache() -> None:
    _cache.clear()
    _refresh_locks.clear()


async def discover_models(provider: str, *, refresh: bool = False) -> Tuple[List[ModelInfo], str]:
    """Return (models, source) where source is 'live', 'cache', or 'static'."""
    if provider not in PROVIDER_NAMES:
        return [], "static"
    ck = _cache_key(provider)
    now = time.monotonic()
    entry = _cache.get(ck)
    if not refresh and entry and entry[0] > now:
        return list(entry[2]), entry[3]
    # Forced refreshes are throttled process-wide; serve the cache instead.
    # The very first forced refresh (no cache yet) always goes through.
    if refresh and not _refresh_allowed(now):
        if entry:
            # Report the provenance honestly: the client asked for a live
            # refresh and was served from cache within the cooldown window.
            return list(entry[2]), "cache"
        refresh = False

    key = api_key_for(provider)
    live: List[ModelInfo] = []
    try:
        if provider == "openrouter":
            live = await _fetch_openrouter(key)
        elif key:
            live = await _fetch_openai(key)
    except Exception:
        live = []

    if live:
        merged = _merge_with_static(provider, live)
        _cache[ck] = (now + CACHE_TTL_SECONDS, ck, merged, "live")
        return merged, "live"

    # Keep serving a previously discovered live catalog when a refresh fails.
    if entry and entry[3] == "live":
        _cache[ck] = (now + 60.0, ck, list(entry[2]), "live")
        return list(entry[2]), "cache"

    fallback = static_catalog(provider)
    _cache[ck] = (now + 60.0, ck, fallback, "static")
    return fallback, "static"


def _merge_with_static(provider: str, live: List[ModelInfo]) -> List[ModelInfo]:
    """Keep curated defaults first so they are never truncated by MAX_LIVE_MODELS."""
    by_id = {m.id: m for m in live}
    curated = static_catalog(provider)
    ordered: List[ModelInfo] = []
    seen = set()
    for model in curated:
        ordered.append(by_id.get(model.id, model))
        seen.add(model.id)
    for model in live:
        if model.id not in seen:
            ordered.append(model)
            seen.add(model.id)
            if len(ordered) >= MAX_LIVE_MODELS:
                break
    return ordered[:MAX_LIVE_MODELS]


async def _fetch_openrouter(api_key: str) -> List[ModelInfo]:
    headers = {
        "Accept": "application/json",
        "HTTP-Referer": settings.openrouter_site_url,
        "X-Title": settings.openrouter_app_name,
    }
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    async with httpx.AsyncClient(timeout=8.0) as client:
        r = await client.get("https://openrouter.ai/api/v1/models", headers=headers)
        r.raise_for_status()
        data = r.json()
    out: List[ModelInfo] = []
    for item in (data.get("data") or [])[:200]:
        mid = str(item.get("id") or "").strip()
        if not mid:
            continue
        pricing = item.get("pricing") or {}
        try:
            is_free = float(pricing.get("prompt", 1)) == 0 and float(pricing.get("completion", 1)) == 0
        except (TypeError, ValueError):
            is_free = False
        top = item.get("top_provider") or {}
        max_tokens = top.get("max_completion_tokens")
        try:
            max_tokens = max(64, min(32768, int(max_tokens)))
        except (TypeError, ValueError):
            max_tokens = 4096
        ctx = item.get("context_length")
        try:
            ctx = int(ctx) if ctx else None
        except (TypeError, ValueError):
            ctx = None
        out.append(
            ModelInfo(
                id=mid,
                name=str(item.get("name") or mid)[:120],
                context_window=ctx,
                is_free=is_free or ":free" in mid,
                supports_streaming=True,
                max_tokens=max_tokens,
            )
        )
        if len(out) >= MAX_LIVE_MODELS:
            break
    return out


async def _fetch_openai(api_key: str) -> List[ModelInfo]:
    async with httpx.AsyncClient(timeout=8.0) as client:
        r = await client.get(
            "https://api.openai.com/v1/models",
            headers={"Authorization": f"Bearer {api_key}", "Accept": "application/json"},
        )
        r.raise_for_status()
        data = r.json()
    available = {str(item.get("id") or "") for item in (data.get("data") or [])}
    return [m for m in static_catalog("openai") if m.id in available]


def model_info(provider: str, model_id: str) -> Optional[ModelInfo]:
    """Look up metadata from cache or static catalog."""
    entry = _cache.get(_cache_key(provider))
    pool = entry[2] if entry else static_catalog(provider)
    for m in pool:
        if m.id == model_id:
            return m
    for m in static_catalog(provider):
        if m.id == model_id:
            return m
    return None


async def provider_catalogs() -> List[dict[str, Any]]:
    """Build provider info for /api/v1/config including model metadata."""
    out = []
    for provider, name in PROVIDER_NAMES.items():
        models, source = await discover_models(provider)
        out.append(
            {
                "id": provider,
                "name": name,
                "configured": bool(api_key_for(provider)),
                "default_model": (
                    settings.default_model
                    if provider == settings.default_provider
                    else PROVIDER_DEFAULT_MODELS[provider]
                ),
                "models": [m.id for m in models],
                "model_catalog": [m.as_dict() for m in models],
                "catalog_source": source,
            }
        )
    return out
