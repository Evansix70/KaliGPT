from __future__ import annotations

import json
import os
import threading
import uuid
from datetime import datetime, timezone
from typing import Any, List, Optional

from ..config import settings
from ..models import Report


_lock = threading.Lock()


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def _ensure_parent(path: str) -> None:
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)


def _load_all() -> list[dict[str, Any]]:
    path = settings.reports_file
    if not os.path.exists(path):
        return []
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if isinstance(data, list):
            return data
    except Exception:
        return []
    return []


def _save_all(items: list[dict[str, Any]]) -> None:
    path = settings.reports_file
    _ensure_parent(path)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(items, f, ensure_ascii=False, indent=2, default=str)
    os.replace(tmp, path)


def _dump(model: Any) -> dict:
    if hasattr(model, "model_dump"):
        return model.model_dump()
    return model.dict()


def add_report(report_type: str, target: str, summary: str, payload: dict[str, Any]) -> Report:
    report = Report(
        id=str(uuid.uuid4()),
        type=report_type,  # type: ignore
        created_at=_now_iso(),
        target=str(target),
        summary=summary,
        payload=payload,
    )
    with _lock:
        items = _load_all()
        items.insert(0, _dump(report))
        # keep last 500 reports
        items = items[:500]
        _save_all(items)
    return report


def list_reports(limit: int = 100) -> List[Report]:
    with _lock:
        items = _load_all()
    out: List[Report] = []
    for item in items[: max(0, limit)]:
        try:
            out.append(Report(**item))
        except Exception:
            continue
    return out


def get_report(report_id: str) -> Optional[Report]:
    with _lock:
        items = _load_all()
    for item in items:
        if item.get("id") == report_id:
            try:
                return Report(**item)
            except Exception:
                return None
    return None


def reset_reports() -> None:
    with _lock:
        _save_all([])
