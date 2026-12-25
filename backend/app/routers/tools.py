from fastapi import APIRouter, Depends
from starlette.concurrency import run_in_threadpool

from ..models import ToolAnalyzeRequest, ToolAnalyzeResponse
from ..security import verify_api_key
from ..services.ai_errors import AiError, redact_secrets
from ..services.ai_provider import chat_completion
from ..services.report_store import add_report
from ..services.tool_analysis import (
    MAX_TOOL_OUTPUT_CHARS,
    tool_analysis_messages,
    validate_tool_run,
)

router = APIRouter(prefix="/api/v1/tools", tags=["tools"])

AI_TOOL_ANALYSIS_MAX_TOKENS = 900


@router.post("/analyze", response_model=ToolAnalyzeResponse, dependencies=[Depends(verify_api_key)])
async def analyze_tool_run(req: ToolAnalyzeRequest):
    """Analyze REAL tool output with AI. The AI may only reference findings
    present in the provided output; the raw (truncated, redacted) output is
    stored alongside the analysis for verification."""
    try:
        tool, target, exit_code, output = validate_tool_run(
            req.tool, req.target, req.exit_code, req.output
        )
    except AiError as e:
        return _error_response(e)

    try:
        messages = tool_analysis_messages(tool, target, exit_code, output)
        result = await chat_completion(messages, language=req.language, max_tokens=AI_TOOL_ANALYSIS_MAX_TOKENS)
    except AiError as e:
        return _error_response(e)
    except Exception as e:
        return _error_response(AiError(f"Tool analysis failed ({type(e).__name__}): {redact_secrets(str(e))}"))

    ai_summary = str(result.get("reply") or "").strip()
    if not ai_summary:
        return _error_response(AiError("AI analysis returned empty. Retry or check provider config."))

    # Store the real (redacted, truncated) output together with the analysis.
    report = await run_in_threadpool(
        add_report,
        report_type="tool_run",
        target=target,
        summary=f"{tool} run on {target} (exit {exit_code}) analyzed by AI.",
        payload={
            "tool": tool,
            "target": target,
            "exit_code": exit_code,
            "output": output[:MAX_TOOL_OUTPUT_CHARS],
            "ai_summary": ai_summary,
            "ai_provider": result.get("provider"),
            "ai_model": result.get("model"),
        },
    )
    return ToolAnalyzeResponse(
        tool=tool,
        target=target,
        exit_code=exit_code,
        ai_summary=ai_summary,
        provider=result.get("provider") or "",
        model=result.get("model") or "",
        report_id=report.id,
    )


def _error_response(err: AiError):
    from fastapi.responses import JSONResponse

    payload = err.as_dict()
    headers = {"Retry-After": str(err.retry_after)} if err.retry_after is not None else None
    return JSONResponse(
        status_code=err.status_code,
        content={"error": payload, "detail": payload},
        headers=headers,
    )
