from fastapi import APIRouter, Depends
from starlette.concurrency import run_in_threadpool

from ..models import AnalyzeRequest, AnalyzeResponse
from ..security import verify_api_key
from ..services.analyzer import analyze_code, summarize_findings
from ..services.report_store import add_report

router = APIRouter(prefix="/api/v1", tags=["analyze"])


@router.post("/analyze", response_model=AnalyzeResponse, dependencies=[Depends(verify_api_key)])
async def analyze(req: AnalyzeRequest):
    findings = analyze_code(req.code, req.language, req.filename)
    summary = summarize_findings(findings, req.language)
    report = await run_in_threadpool(
        add_report,
        report_type="analyze",
        target=req.filename or f"{req.language} snippet",
        summary=summary,
        payload={
            "language": req.language,
            "filename": req.filename,
            "findings": [f.dict() if hasattr(f, 'dict') else f.model_dump() for f in findings],
        },
    )
    return AnalyzeResponse(
        language=req.language,
        summary=summary,
        findings=findings,
        report_id=report.id,
    )
