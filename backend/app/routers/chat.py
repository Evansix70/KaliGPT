import json
from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import StreamingResponse

from ..config import settings
from ..models import ChatRequest, ChatResponse, ConfigResponse, ProviderInfo
from ..security import verify_api_key
from ..services.ai_provider import (
    chat_completion,
    chat_completion_stream,
    provider_catalog,
    resolve_provider_model,
)

router = APIRouter(prefix="/api/v1", tags=["chat"])


def _sse_error(text: object) -> str:
    """Keep SSE error payloads on one line so framing is never broken."""
    return " ".join(str(text)[:400].splitlines()) or "Unknown error"


@router.get("/config", response_model=ConfigResponse, dependencies=[Depends(verify_api_key)])
async def get_config():
    return ConfigResponse(
        app=settings.app_name,
        env=settings.app_env,
        default_provider=settings.default_provider,
        default_model=settings.default_model,
        providers=[ProviderInfo(**p) for p in provider_catalog()],
        backend_auth_required=bool(settings.app_api_key.strip()),
    )


@router.post("/chat", response_model=ChatResponse, dependencies=[Depends(verify_api_key)])
async def chat(req: ChatRequest):
    try:
        result = await chat_completion(
            req.messages,
            provider=req.provider,
            model=req.model,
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
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e))
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Chat failed: {type(e).__name__}")


@router.post("/chat/stream", dependencies=[Depends(verify_api_key)])
async def chat_stream(req: ChatRequest):
    try:
        provider, model = resolve_provider_model(req.provider, req.model)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))

    async def gen():
        try:
            async for delta in chat_completion_stream(
                req.messages,
                provider=provider,
                model=model,
                language=req.language,
                temperature=req.temperature,
                max_tokens=req.max_tokens,
            ):
                yield f"data: {json.dumps({'delta': delta}, ensure_ascii=False)}\n\n"
            yield f"data: {json.dumps({'done': True, 'provider': provider, 'model': model})}\n\n"
        except ValueError as e:
            yield f"data: {json.dumps({'error': _sse_error(e), 'type': 'bad_request'})}\n\n"
        except RuntimeError as e:
            yield f"data: {json.dumps({'error': _sse_error(e), 'type': 'upstream'})}\n\n"
        except Exception as e:
            yield f"data: {json.dumps({'error': f'Chat failed: {type(e).__name__}', 'type': 'server'})}\n\n"

    return StreamingResponse(gen(), media_type="text/event-stream", headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})
