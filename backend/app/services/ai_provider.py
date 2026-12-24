from __future__ import annotations

from typing import AsyncIterator, List, Optional
import json
import re
import httpx

from ..config import settings
from ..models import ChatMessage


DEFENSIVE_SYSTEM_PROMPT = {
    "en": (
        "You are KaliGPT FULL PRO, a defensive cybersecurity assistant. "
        "Help users with secure coding, defensive security, threat awareness, and authorized security testing guidance. "
        "Do NOT provide instructions for unauthorized hacking, exploitation, malware, credential theft, or evasion of security controls. "
        "When asked to test a system, remind the user to obtain explicit authorization. "
        "Be clear, practical, and safety-focused. Respond in English."
    ),
    "sq": (
        "Ti je KaliGPT FULL PRO, një asistent i sigurisë kibernetike mbrojtëse. "
        "Ndihmo përdoruesit me kodim të sigurt, siguri mbrojtëse, ndërgjegjësim ndaj kërcënimeve dhe udhëzime për testime sigurie të autorizuara. "
        "MOS jep udhëzime për sulme të paautorizuara, shfrytëzim, malware, vjedhje kredencialesh ose anashkalim kontrollesh sigurie. "
        "Kur të kërkohet testimi i një sistemi, kujto përdoruesin të marrë autorizim të qartë. "
        "Ji i qartë, praktik dhe i orientuar drejt sigurisë. Përgjigju në shqip."
    ),
}

KNOWN_MODELS = {
    "openrouter": [
        "openrouter/free",
        "meta-llama/llama-3.1-8b-instruct:free",
        "google/gemma-2-9b-it:free",
        "mistralai/mistral-7b-instruct:free",
        "openai/gpt-4o-mini",
    ],
    "openai": [
        "gpt-4o-mini",
        "gpt-4.1-mini",
        "gpt-4o",
    ],
}


def provider_catalog() -> list[dict]:
    return [
        {
            "id": "openrouter",
            "name": "OpenRouter",
            "configured": bool(settings.openrouter_api_key),
            "default_model": settings.default_model if settings.default_provider == "openrouter" else "openrouter/free",
            "models": KNOWN_MODELS["openrouter"],
        },
        {
            "id": "openai",
            "name": "OpenAI",
            "configured": bool(settings.openai_api_key),
            "default_model": "gpt-4o-mini",
            "models": KNOWN_MODELS["openai"],
        },
    ]


def _system_for(language: str) -> str:
    return DEFENSIVE_SYSTEM_PROMPT.get(language, DEFENSIVE_SYSTEM_PROMPT["en"])


def _normalize_messages(messages: List[ChatMessage], language: str) -> list[dict]:
    # Ensure a single system prompt at front; keep user/assistant history.
    out = [{"role": "system", "content": _system_for(language)}]
    for m in messages:
        if m.role == "system":
            # ignore client-supplied system prompts to enforce safety
            continue
        out.append({"role": m.role, "content": m.content})
    return out


MODEL_PATTERN = re.compile(r"^[A-Za-z0-9._:/-]{1,120}$")
PROVIDER_DEFAULT_MODELS = {"openrouter": "openrouter/free", "openai": "gpt-4o-mini"}


def resolve_provider_model(provider: Optional[str], model: Optional[str]) -> tuple[str, str]:
    """Validate and normalize provider/model before calling any upstream API."""
    provider = (provider or settings.default_provider or "openrouter").lower().strip()
    if provider not in PROVIDER_DEFAULT_MODELS:
        raise ValueError(f"Unsupported provider: {provider}. Use 'openai' or 'openrouter'.")
    raw_model = str(model or "").strip()
    if not raw_model:
        # Use the configured global default only when it belongs to the selected provider.
        raw_model = (
            settings.default_model
            if provider == settings.default_provider
            else PROVIDER_DEFAULT_MODELS[provider]
        )
    if not MODEL_PATTERN.match(raw_model):
        raise ValueError("Invalid model name: only letters, digits, '.', '_', ':', '/' and '-' (max 120 chars) are allowed.")
    return provider, raw_model


_resolve = resolve_provider_model


async def chat_completion(
    messages: List[ChatMessage],
    *,
    provider: Optional[str] = None,
    model: Optional[str] = None,
    language: str = "en",
    temperature: float = 0.2,
    max_tokens: int = 1024,
) -> dict:
    provider, model = _resolve(provider, model)
    normalized = _normalize_messages(messages, language)

    if provider == "openai":
        return await _chat_openai(normalized, model=model, temperature=temperature, max_tokens=max_tokens)
    return await _chat_openrouter(normalized, model=model, temperature=temperature, max_tokens=max_tokens)


async def chat_completion_stream(
    messages: List[ChatMessage],
    *,
    provider: Optional[str] = None,
    model: Optional[str] = None,
    language: str = "en",
    temperature: float = 0.2,
    max_tokens: int = 1024,
) -> AsyncIterator[str]:
    provider, model = _resolve(provider, model)
    normalized = _normalize_messages(messages, language)
    if provider == "openai":
        async for chunk in _stream_openai(normalized, model=model, temperature=temperature, max_tokens=max_tokens):
            yield chunk
    else:
        async for chunk in _stream_openrouter(normalized, model=model, temperature=temperature, max_tokens=max_tokens):
            yield chunk


async def _chat_openai(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> dict:
    if not settings.openai_api_key:
        raise RuntimeError("OPENAI_API_KEY is not configured on the server")
    try:
        from openai import AsyncOpenAI  # type: ignore
    except Exception as e:
        raise RuntimeError(
            "OpenAI SDK is not installed on the server. Install 'openai' package or use the openrouter provider."
        ) from e
    async with AsyncOpenAI(api_key=settings.openai_api_key, timeout=60.0) as client:
        resp = await client.chat.completions.create(
            model=model,
            messages=messages,
            temperature=temperature,
            max_tokens=max_tokens,
        )
    reply = (resp.choices[0].message.content or "").strip()
    return {"reply": reply, "provider": "openai", "model": resp.model or model}


async def _chat_openrouter(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> dict:
    if not settings.openrouter_api_key:
        raise RuntimeError("OPENROUTER_API_KEY is not configured on the server")
    url = "https://openrouter.ai/api/v1/chat/completions"
    headers = {
        "Authorization": f"Bearer {settings.openrouter_api_key}",
        "Content-Type": "application/json",
        "HTTP-Referer": settings.openrouter_site_url,
        "X-Title": settings.openrouter_app_name,
    }
    payload = {
        "model": model,
        "messages": messages,
        "temperature": temperature,
        "max_tokens": max_tokens,
    }
    async with httpx.AsyncClient(timeout=60.0) as client:
        r = await client.post(url, headers=headers, json=payload)
        if r.status_code >= 400:
            detail = r.text[:500]
            raise RuntimeError(f"OpenRouter error {r.status_code}: {detail}")
        data = r.json()
    choices = data.get("choices") or []
    reply = ""
    if choices:
        reply = ((choices[0].get("message") or {}).get("content") or "").strip()
    used_model = data.get("model") or model
    return {"reply": reply, "provider": "openrouter", "model": used_model}


def _sse_data(obj: dict) -> str:
    return f"data: {json.dumps(obj, ensure_ascii=False)}\n\n"


async def _stream_openrouter(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> AsyncIterator[str]:
    if not settings.openrouter_api_key:
        raise RuntimeError("OPENROUTER_API_KEY is not configured on the server")
    url = "https://openrouter.ai/api/v1/chat/completions"
    headers = {
        "Authorization": f"Bearer {settings.openrouter_api_key}",
        "Content-Type": "application/json",
        "HTTP-Referer": settings.openrouter_site_url,
        "X-Title": settings.openrouter_app_name,
    }
    payload = {
        "model": model,
        "messages": messages,
        "temperature": temperature,
        "max_tokens": max_tokens,
        "stream": True,
    }
    async with httpx.AsyncClient(timeout=90.0) as client:
        async with client.stream("POST", url, headers=headers, json=payload) as r:
            if r.status_code >= 400:
                body = await r.aread()
                raise RuntimeError(f"OpenRouter error {r.status_code}: {body[:500]!r}")
            async for line in r.aiter_lines():
                if not line or not line.startswith("data:"):
                    continue
                data = line[5:].strip()
                if data == "[DONE]":
                    break
                try:
                    evt = json.loads(data)
                except Exception:
                    continue
                choice = (evt.get("choices") or [{}])[0]
                delta = ((choice.get("delta") or {}).get("content")) or ""
                if delta:
                    yield delta
    return


async def _stream_openai(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> AsyncIterator[str]:
    if not settings.openai_api_key:
        raise RuntimeError("OPENAI_API_KEY is not configured on the server")
    try:
        from openai import AsyncOpenAI  # type: ignore
    except Exception as e:
        raise RuntimeError("OpenAI SDK is not installed on the server.") from e
    async with AsyncOpenAI(api_key=settings.openai_api_key, timeout=90.0) as client:
        stream = await client.chat.completions.create(
            model=model,
            messages=messages,
            temperature=temperature,
            max_tokens=max_tokens,
            stream=True,
        )
        async for chunk in stream:
            try:
                delta = chunk.choices[0].delta.content or ""
            except Exception:
                delta = ""
            if delta:
                yield delta
