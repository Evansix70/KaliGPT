from __future__ import annotations

from typing import AsyncIterator, List, Optional
import asyncio
import json
import re

import httpx

from ..config import settings
from ..models import ChatMessage
from .ai_errors import (
    AiError,
    ContextTooLong,
    InvalidModel,
    ProviderKeyMissing,
    UnsupportedProvider,
    UpstreamRateLimit,
    UpstreamTimeout,
    classify_http_status,
    redact_secrets,
)
from .model_catalog import (
    PROVIDER_DEFAULT_MODELS,
    STATIC_MODELS,
    api_key_for,
    model_info,
    provider_catalogs,
)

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

# Kept for backwards compatibility with existing imports/tests.
KNOWN_MODELS = {p: [m.id for m in models] for p, models in STATIC_MODELS.items()}
provider_catalog = provider_catalogs

MODEL_PATTERN = re.compile(r"^[A-Za-z0-9._:/-]{1,120}$")
MAX_CONTEXT_CHARS = 60000

# ---- AI code review (F4) ----
# The code excerpt sent upstream is redacted and hard-bounded so a pasted file
# can neither leak credentials nor blow the context window.
AI_REVIEW_MAX_CODE_CHARS = 8000
AI_REVIEW_MAX_FINDINGS = 25
AI_REVIEW_MAX_TOKENS = 700


def ai_review_messages(*, code: str, language: str, findings) -> list[dict]:
    """Build the chat messages for an AI-augmented code review.

    Uses the shared defensive system prompt (never client-controlled) and a
    single user turn containing a redacted, truncated excerpt plus the
    rule-based findings. ChatMessage validation bounds each message size.
    """
    from ..models import ChatMessage
    from .analyzer import redact_secrets as redact_code

    excerpt = redact_code(code)[:AI_REVIEW_MAX_CODE_CHARS]
    if len(code) > AI_REVIEW_MAX_CODE_CHARS:
        excerpt += "\n... (truncated)"

    finding_lines: list[str] = []
    for f in findings[:AI_REVIEW_MAX_FINDINGS]:
        loc = f" (line {f.line})" if f.line else ""
        finding_lines.append(f"- [{f.severity}]{loc} {f.message} [{f.rule_id}]")
    findings_text = "\n".join(finding_lines) or "(none)"

    user_content = (
        "Review the following code excerpt for defensive security improvements "
        "and produce a prioritized remediation plan.\n\n"
        f"Language: {language}\n"
        f"Static findings from rule-based analysis:\n{findings_text}\n\n"
        f"Code excerpt (secrets redacted, truncated to {AI_REVIEW_MAX_CODE_CHARS} chars):\n"
        f"{excerpt}\n\n"
        "Respond with: (1) a short prioritized list of the most important issues, "
        "(2) concrete remediation steps for each, and (3) a one-line verdict. "
        "Stay defensive; do not provide exploit instructions."
    )
    return [
        ChatMessage(role="user", content=user_content),
    ]


def _system_for(language: str) -> str:
    return DEFENSIVE_SYSTEM_PROMPT.get(language, DEFENSIVE_SYSTEM_PROMPT["en"])


def resolve_provider_model(provider: Optional[str], model: Optional[str]) -> tuple[str, str]:
    """Validate and normalize provider/model before calling any upstream API."""
    name = (provider or settings.default_provider or "openrouter").lower().strip()
    if name not in PROVIDER_DEFAULT_MODELS:
        raise UnsupportedProvider(f"Unsupported provider: {name}. Use 'openai' or 'openrouter'.")
    raw_model = str(model or "").strip()
    if not raw_model:
        # Use the configured global default only when it belongs to the selected provider.
        raw_model = (
            settings.default_model
            if name == settings.default_provider
            else PROVIDER_DEFAULT_MODELS[name]
        )
    if not MODEL_PATTERN.match(raw_model):
        raise InvalidModel("Invalid model name: only letters, digits, '.', '_', ':', '/' and '-' (max 120 chars) are allowed.")
    return name, raw_model


_resolve = resolve_provider_model


def _require_key(provider: str) -> str:
    key = api_key_for(provider)
    if not key:
        env = "OPENAI_API_KEY" if provider == "openai" else "OPENROUTER_API_KEY"
        raise ProviderKeyMissing(f"{env} is not configured on the server. Add it in the backend environment and retry.")
    return key


def _clamp_max_tokens(provider: str, model: str, max_tokens: int) -> int:
    info = model_info(provider, model)
    cap = min(4096, info.max_tokens) if info else 4096
    return max(64, min(int(max_tokens), cap))


def _normalize_messages(messages: List[ChatMessage], language: str) -> list[dict]:
    """Enforce a single server-side system prompt and bound total context size."""
    system = {"role": "system", "content": _system_for(language)}
    convo: list[dict] = []
    for m in messages:
        if m.role == "system":
            # ignore client-supplied system prompts to enforce safety
            continue
        if len(m.content) > 20000:
            raise ContextTooLong("A single message exceeds the 20,000 character limit.")
        convo.append({"role": m.role, "content": m.content})

    # Trim oldest turns first while keeping the most recent message intact.
    budget = MAX_CONTEXT_CHARS - len(system["content"])
    total = sum(len(m["content"]) for m in convo)
    while total > budget and len(convo) > 1:
        removed = convo.pop(0)
        total -= len(removed["content"])
    if total > budget:
        raise ContextTooLong(
            f"Conversation context exceeds the {MAX_CONTEXT_CHARS:,} character limit. Clear chat history and retry."
        )
    return [system] + convo


def _openrouter_headers(api_key: str) -> dict[str, str]:
    return {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
        "HTTP-Referer": settings.openrouter_site_url,
        "X-Title": settings.openrouter_app_name,
    }


def _check_upstream(status_code: int, body: bytes | str, retry_after: Optional[str] = None) -> None:
    if status_code >= 400:
        text = body.decode("utf-8", errors="replace") if isinstance(body, bytes) else body
        raise classify_http_status(status_code, text, retry_after=retry_after)


def _translate_exception(e: Exception) -> AiError:
    if isinstance(e, AiError):
        return e
    if isinstance(e, (httpx.TimeoutException, asyncio.TimeoutError)):
        return UpstreamTimeout("AI provider timed out. Try again.")
    return AiError(f"AI provider request failed: {redact_secrets(type(e).__name__)}")


async def chat_completion(
    messages: List[ChatMessage],
    *,
    provider: Optional[str] = None,
    model: Optional[str] = None,
    language: str = "en",
    temperature: float = 0.2,
    max_tokens: int = 1024,
) -> dict:
    provider, model = resolve_provider_model(provider, model)
    normalized = _normalize_messages(messages, language)
    tokens = _clamp_max_tokens(provider, model, max_tokens)
    if provider == "openai":
        return await _chat_openai(normalized, model=model, temperature=temperature, max_tokens=tokens)
    return await _chat_openrouter(normalized, model=model, temperature=temperature, max_tokens=tokens)


async def chat_completion_stream(
    messages: List[ChatMessage],
    *,
    provider: Optional[str] = None,
    model: Optional[str] = None,
    language: str = "en",
    temperature: float = 0.2,
    max_tokens: int = 1024,
) -> AsyncIterator[str]:
    provider, model = resolve_provider_model(provider, model)
    normalized = _normalize_messages(messages, language)
    tokens = _clamp_max_tokens(provider, model, max_tokens)
    if provider == "openai":
        async for chunk in _stream_openai(normalized, model=model, temperature=temperature, max_tokens=tokens):
            yield chunk
    else:
        async for chunk in _stream_openrouter(normalized, model=model, temperature=temperature, max_tokens=tokens):
            yield chunk


async def _chat_openai(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> dict:
    key = _require_key("openai")
    try:
        from openai import AsyncOpenAI  # type: ignore
    except Exception as e:
        raise AiError("OpenAI SDK is not installed on the server. Install 'openai' or use openrouter.") from e
    try:
        async with AsyncOpenAI(api_key=key, timeout=60.0, max_retries=0) as client:
            resp = await client.chat.completions.create(
                model=model,
                messages=messages,
                temperature=temperature,
                max_tokens=max_tokens,
            )
    except Exception as e:
        raise _translate_openai_exception(e) from e
    reply = (resp.choices[0].message.content or "").strip()
    return {"reply": reply, "provider": "openai", "model": resp.model or model}


async def _chat_openrouter(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> dict:
    key = _require_key("openrouter")
    payload = {
        "model": model,
        "messages": messages,
        "temperature": temperature,
        "max_tokens": max_tokens,
    }
    try:
        async with httpx.AsyncClient(timeout=60.0) as client:
            r = await client.post(
                "https://openrouter.ai/api/v1/chat/completions",
                headers=_openrouter_headers(key),
                json=payload,
            )
            _check_upstream(r.status_code, r.text, retry_after=r.headers.get("retry-after"))
            data = r.json()
    except AiError:
        raise
    except (httpx.TimeoutException, asyncio.TimeoutError) as e:
        raise UpstreamTimeout("OpenRouter timed out. Try again.") from e
    except Exception as e:
        raise _translate_exception(e) from e
    choices = data.get("choices") or []
    reply = ""
    if choices:
        reply = ((choices[0].get("message") or {}).get("content") or "").strip()
    used_model = data.get("model") or model
    return {"reply": reply, "provider": "openrouter", "model": used_model}


async def _stream_openrouter(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> AsyncIterator[str]:
    key = _require_key("openrouter")
    payload = {
        "model": model,
        "messages": messages,
        "temperature": temperature,
        "max_tokens": max_tokens,
        "stream": True,
    }
    try:
        async with httpx.AsyncClient(timeout=90.0) as client:
            async with client.stream(
                "POST",
                "https://openrouter.ai/api/v1/chat/completions",
                headers=_openrouter_headers(key),
                json=payload,
            ) as r:
                if r.status_code >= 400:
                    body = await r.aread()
                    _check_upstream(r.status_code, body, retry_after=r.headers.get("retry-after"))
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
                    if evt.get("error"):
                        raise _translate_openrouter_event(evt["error"])
                    choice = (evt.get("choices") or [{}])[0]
                    delta = ((choice.get("delta") or {}).get("content")) or ""
                    if delta:
                        yield delta
    except AiError:
        raise
    except (httpx.TimeoutException, asyncio.TimeoutError) as e:
        raise UpstreamTimeout("OpenRouter stream timed out. Try again.") from e
    except asyncio.CancelledError:
        raise
    except Exception as e:
        raise _translate_exception(e) from e


async def _stream_openai(messages: list[dict], *, model: str, temperature: float, max_tokens: int) -> AsyncIterator[str]:
    key = _require_key("openai")
    try:
        from openai import AsyncOpenAI  # type: ignore
    except Exception as e:
        raise AiError("OpenAI SDK is not installed on the server. Install 'openai' or use openrouter.") from e
    try:
        async with AsyncOpenAI(api_key=key, timeout=90.0, max_retries=0) as client:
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
    except asyncio.CancelledError:
        raise
    except Exception as e:
        raise _translate_openai_exception(e) from e


def _translate_openai_exception(e: Exception) -> AiError:
    name = type(e).__name__
    status = getattr(e, "status_code", None)
    if status is not None:
        headers = getattr(e, "response", None)
        retry_after = None
        try:
            retry_after = headers.headers.get("retry-after")
        except Exception:
            pass
        return classify_http_status(int(status), str(e), retry_after=retry_after)
    if "Timeout" in name or "Timeout" in str(e):
        return UpstreamTimeout("OpenAI timed out. Try again.")
    if "RateLimit" in name:
        return UpstreamRateLimit("OpenAI rate limit reached. Try again later.")
    return AiError(f"OpenAI request failed: {redact_secrets(str(e) or name)}")


def _translate_openrouter_event(err: object) -> AiError:
    if isinstance(err, dict):
        code = err.get("code") or err.get("status")
        text = str(err.get("message") or err)
        try:
            return classify_http_status(int(code), text)
        except (TypeError, ValueError):
            return AiError(text)
    return AiError(str(err))
