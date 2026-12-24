from fastapi import APIRouter, Depends, HTTPException
from starlette.concurrency import run_in_threadpool

from ..models import ScanRequest, ScanResponse
from ..security import verify_api_key
from ..services.scanner import scan_url
from ..services.report_store import add_report

router = APIRouter(prefix="/api/v1", tags=["scan"])


@router.post("/scan", response_model=ScanResponse, dependencies=[Depends(verify_api_key)])
async def scan(req: ScanRequest):
    try:
        score, findings, summary = await scan_url(str(req.url), authorized=req.authorized, checks=req.checks)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Scan failed: {type(e).__name__}")

    report = await run_in_threadpool(
        add_report,
        report_type="scan",
        target=str(req.url),
        summary=summary,
        payload={
            "url": str(req.url),
            "authorized": req.authorized,
            "score": score,
            "findings": [f.dict() if hasattr(f, 'dict') else f.model_dump() for f in findings],
        },
    )
    return ScanResponse(
        url=str(req.url),
        authorized=req.authorized,
        score=score,
        summary=summary,
        findings=findings,
        report_id=report.id,
    )
