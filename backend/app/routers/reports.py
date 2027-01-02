from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Query
from starlette.concurrency import run_in_threadpool

from ..models import Report, ReportListResponse
from ..security import verify_api_key
from ..services.report_store import delete_all_reports, delete_report, list_reports, get_report

router = APIRouter(prefix="/api/v1", tags=["reports"])


@router.get("/reports", response_model=ReportListResponse, dependencies=[Depends(verify_api_key)])
async def reports(
    limit: int = Query(default=100, ge=1, le=500),
    type: Optional[str] = Query(default=None, pattern="^(scan|analyze|tool_run)$"),
):
    return ReportListResponse(items=list_reports(limit=limit, type_filter=type))


@router.get("/reports/{report_id}", response_model=Report, dependencies=[Depends(verify_api_key)])
async def report_detail(report_id: str):
    report = get_report(report_id)
    if not report:
        raise HTTPException(status_code=404, detail="Report not found")
    return report


@router.delete("/reports/{report_id}", status_code=204, dependencies=[Depends(verify_api_key)])
async def report_delete(report_id: str):
    removed = await run_in_threadpool(delete_report, report_id)
    if not removed:
        raise HTTPException(status_code=404, detail="Report not found")


@router.delete("/reports", status_code=200, dependencies=[Depends(verify_api_key)])
async def reports_delete_all():
    removed = await run_in_threadpool(delete_all_reports)
    return {"deleted": removed}
