from fastapi import APIRouter, Depends, HTTPException, Query

from ..models import Report, ReportListResponse
from ..security import verify_api_key
from ..services.report_store import list_reports, get_report

router = APIRouter(prefix="/api/v1", tags=["reports"])


@router.get("/reports", response_model=ReportListResponse, dependencies=[Depends(verify_api_key)])
async def reports(limit: int = Query(default=100, ge=1, le=500)):
    return ReportListResponse(items=list_reports(limit=limit))


@router.get("/reports/{report_id}", response_model=Report, dependencies=[Depends(verify_api_key)])
async def report_detail(report_id: str):
    report = get_report(report_id)
    if not report:
        raise HTTPException(status_code=404, detail="Report not found")
    return report
