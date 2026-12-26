import asyncio
import json
from fastapi import APIRouter, Depends, Query
from fastapi.responses import JSONResponse, StreamingResponse

from ..config import settings
from ..models import (
    ChatRequest,
    ChatResponse,
    ConfigResponse,
    ModelsResponse,
    ProviderInfo,
)
from ..security import verify_api_key
from ..services.ai_errors import AiError, UnsupportedProvider, redact_secrets
from ..services.ai_provider import (
    chat_completion,
    chat_completion_stream,
    resolve_provider_model,
)
from ..services.model_catalog import (
    PROVIDER_DEFAULT_MODELS,
    api_key_for,
    discover_models,
    provider_catalogs,
)

router = APIRouter(prefix="/api/v1", tags=["chat"])

# Idle SSE connections are dropped by some proxies/load balancers (free-tier
# hosts). A comment frame every HEARTBEAT_SECONDS keeps the connection alive;
# clients that only read `data:` lines ignore comment frames by spec.
HEARTBEAT_SECONDS = 15.0


def _error_response(err: AiError) -> JSONResponse:
    """Structured error body (both `error` and legacy `detail`) with secret redaction."""
    payload = err.as_dict()
    headers = {"Retry-After": str(err.retry_after)} if err.retry_after is not None else None
    return JSONResponse(
        status_code=err.status_code,
        content={"error": payload, "detail": payload},
        headers=headers,
    )


def _sse(obj: dict) -> str:
    """Single-line JSON SSE frame; never breaks on newlines in error text."""
    return f"data: {json.dumps(obj, ensure_ascii=False)}\n\n"


@router.get("/config", response_model=ConfigResponse, dependencies=[Depends(verify_api_key)])
async def get_config():
    return ConfigResponse(
        app=settings.app_name,
        env=settings.app_env,
        default_provider=settings.default_provider,
        default_model=settings.default_model,
        providers=[ProviderInfo(**p) for p in await provider_catalogs()],
        backend_auth_required=bool(settings.app_api_key.strip()),
    )


@router.get("/models", response_model=ModelsResponse, dependencies=[Depends(verify_api_key)])
async def get_models(provider: str = Query(default=""), refresh: bool = False):
    name = (provider or settings.default_provider or "openrouter").lower().strip()
    if name not in PROVIDER_DEFAULT_MODELS:
        return _error_response(UnsupportedProvider(f"Unsupported provider: {name}. Use 'openai' or 'openrouter'."))
    models, source = await discover_models(name, refresh=refresh)
    fallback_model = (
        settings.default_model
        if name == settings.default_provider
        else PROVIDER_DEFAULT_MODELS[name]
    )
    return ModelsResponse(
        provider=name,
        configured=bool(api_key_for(name)),
        default_model=fallback_model,
        source=source,
        models=[m.as_dict() for m in models],
    )


@router.post("/chat", response_model=ChatResponse, dependencies=[Depends(verify_api_key)])
async def chat(req: ChatRequest):
    try:
        provider, model = resolve_provider_model(req.provider, req.model)
        result = await chat_completion(
            req.messages,
            provider=provider,
            model=model,
            language=req.language,
            temperature=req.temperature,
            max_tokens=req.max_tokens,
        )
        return ChatResponse(
            reply=result["reply"],
            provider=result["provider"],
            model=result["model"],
            language=req.language,
        )
    except AiError as e:
        return _error_response(e)
    except Exception as e:
        return _error_response(AiError(f"Chat failed ({type(e).__name__}): {redact_secrets(str(e))}"))


@router.post("/chat/stream", dependencies=[Depends(verify_api_key)])
async def chat_stream(req: ChatRequest):
    try:
        provider, model = resolve_provider_model(req.provider, req.model)
    except AiError as e:
        return _error_response(e)

    async def gen():
        queue: asyncio.Queue = asyncio.Queue()

        async def produce() -> None:
            """Feed upstream deltas/done/error into the queue.

            Runs as a task so cancelling it (client disconnect) propagates
            CancelledError through the async-for, deterministically closing the
            upstream httpx stream via its `async with` cleanup.
            """
            try:
                async for delta in chat_completion_stream(
                    req.messages,
                    provider=provider,
                    model=model,
                    language=req.language,
                    temperature=req.temperature,
                    max_tokens=req.max_tokens,
                ):
                    await queue.put(("delta", delta))
                await queue.put(("done", None))
            except Exception as e:  # CancelledError is BaseException, passes through
                await queue.put(("error", e))

        producer = asyncio.create_task(produce())
        try:
            while True:
                try:
                    kind, value = await asyncio.wait_for(
                        queue.get(), timeout=HEARTBEAT_SECONDS
                    )
                except asyncio.TimeoutError:
                    # SSE comment frame: proxies stay connected; existing
                    # clients ignore lines that do not start with `data:`.
                    yield ": keepalive\n\n"
                    continue
                if kind == "delta":
                    if value:
                        yield _sse({"delta": value})
                elif kind == "done":
                    yield _sse({"done": True, "provider": provider, "model": model})
                    break
                else:
                    raise value
        except asyncio.CancelledError:
            raise  # client disconnected / Stop pressed; close upstream stream cleanly
        except Exception as e:
            err = e if isinstance(e, AiError) else AiError(
                f"Chat failed ({type(e).__name__}): {redact_secrets(str(e))}"
            )
            yield _sse({"error": err.as_dict(), "type": err.code.lower()})
        finally:
            producer.cancel()

    return StreamingResponse(
        gen(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )
