from __future__ import annotations

import json
import os
import threading
import time
import uuid
from datetime import datetime, timezone
from typing import Any, List, Optional

from ..config import settings
from ..models import Report


_lock = threading.Lock()
# In-memory cache keyed by (path, mtime_ns, size). Avoids re-reading and
# re-parsing the whole JSON store on every request while staying correct when
# another worker replaces the file.
_cache_path: str | None = None
_cache_sig: tuple[int, int] | None = None
_cache_items: list[dict[str, Any]] | None = None


def _signature(path: str) -> tuple[int, int] | None:
    try:
        st = os.stat(path)
        return (st.st_mtime_ns, st.st_size)
    except OSError:
        return None


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def _ensure_parent(path: str) -> None:
    parent = os.path.dirname(path)
    if parent:
        os.makedirs(parent, exist_ok=True)


def _invalidate_cache() -> None:
    global _cache_path, _cache_sig, _cache_items
    _cache_path = None
    _cache_sig = None
    _cache_items = None


def _quarantine_corrupt(path: str) -> None:
    """Preserve unreadable report data instead of silently losing history."""
    try:
        backup = f"{path}.corrupt-{int(time.time() * 1000)}"
        os.replace(path, backup)
    except OSError:
        pass


def _load_all() -> list[dict[str, Any]]:
    global _cache_path, _cache_sig, _cache_items
    path = settings.reports_file
    sig = _signature(path)
    if sig is None:
        _invalidate_cache()
        return []
    if _cache_items is not None and _cache_path == path and _cache_sig == sig:
        return list(_cache_items)

    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if not isinstance(data, list):
            _quarantine_corrupt(path)
            _invalidate_cache()
            return []
        items = [it for it in data if isinstance(it, dict)]
    except Exception:
        _quarantine_corrupt(path)
        _invalidate_cache()
        return []

    _cache_path = path
    _cache_sig = sig
    _cache_items = items
    return list(items)


def _save_all(items: list[dict[str, Any]]) -> None:
    global _cache_path, _cache_sig, _cache_items
    path = settings.reports_file
    _ensure_parent(path)
    tmp = path + ".tmp"
    # Create with owner-only permissions so any sensitive finding data in the
    # store is never world-readable, then atomically replace the target.
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(items, f, ensure_ascii=False, indent=2, default=str)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    except Exception:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise
    _cache_path = path
    _cache_sig = _signature(path)
    _cache_items = items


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


def list_reports(limit: int = 100, type_filter: Optional[str] = None) -> List[Report]:
    with _lock:
        items = _load_all()
    if type_filter is not None:
        items = [it for it in items if it.get("type") == type_filter]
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


def delete_report(report_id: str) -> bool:
    """Remove one report by id. Returns False when the id does not exist."""
    with _lock:
        items = _load_all()
        remaining = [it for it in items if it.get("id") != report_id]
        if len(remaining) == len(items):
            return False
        _save_all(remaining)
    return True


def delete_all_reports() -> int:
    """Clear the whole history (user-triggered privacy wipe). Returns removed count."""
    with _lock:
        items = _load_all()
        _save_all([])
    return len(items)


def reset_reports() -> None:
    with _lock:
        _save_all([])
