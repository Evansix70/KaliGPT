"""Manual smoke test for real AI provider integration.

Not part of CI. Run only with real credentials configured in the environment:

    cd backend
    APP_API_KEY=... OPENROUTER_API_KEY=... .venv/bin/python scripts/smoke_ai.py --run

Uses httpx against the local FastAPI app (ASGI transport) and calls each
configured provider once with a short defensive prompt (non-stream + stream).
Never prints API keys or full upstream responses.
"""

from __future__ import annotations

import argparse
import json
import os
import sys

import httpx

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from app.main import create_app  # noqa: E402

PROMPT = "In one short sentence, why is input validation important for defensive security?"
MESSAGES = [{"role": "user", "content": PROMPT}]


def _headers() -> dict[str, str]:
    key = os.getenv("APP_API_KEY", "").strip()
    return {"X-API-Key": key} if key else {}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--run", action="store_true", help="Actually call upstream AI providers")
    args = parser.parse_args()
    if not args.run:
        print("Dry run. Pass --run with real provider keys to execute live smoke calls.")
        return 0

    app = create_app()
    with httpx.Client(transport=httpx.ASGITransport(app=app), base_url="http://testserver", timeout=90.0) as client:
        cfg = client.get("/api/v1/config", headers=_headers())
        cfg.raise_for_status()
        providers = cfg.json()["providers"]
        configured = [p for p in providers if p["configured"]]
        if not configured:
            print("No AI provider keys configured; nothing to smoke test.")
            return 0

        for p in configured:
            pid = p["id"]
            model = p["default_model"]
            models = client.get("/api/v1/models", params={"provider": pid}, headers=_headers())
            models.raise_for_status()
            print(f"[{pid}] catalog source={models.json()['source']} models={len(models.json()['models'])}")

            payload = {"messages": MESSAGES, "provider": pid, "model": model, "language": "en", "max_tokens": 128}
            r = client.post("/api/v1/chat", json=payload, headers=_headers())
            if r.status_code >= 400:
                print(f"[{pid}] chat FAILED HTTP {r.status_code}: {r.json().get('error', {}).get('code')}")
                return 1
            data = r.json()
            if not data.get("reply"):
                print(f"[{pid}] chat returned empty reply")
                return 1
            print(f"[{pid}] chat OK model={data['model']} reply_chars={len(data['reply'])}")

            events = []
            with client.stream("POST", "/api/v1/chat/stream", json={**payload, "stream": True}, headers=_headers()) as s:
                s.raise_for_status()
                for line in s.iter_lines():
                    if line.startswith("data:"):
                        events.append(json.loads(line[5:].strip()))
            if any(e.get("error") for e in events):
                print(f"[{pid}] stream FAILED: {events[-1]['error'].get('code')}")
                return 1
            if not any(e.get("done") for e in events):
                print(f"[{pid}] stream missing done event")
                return 1
            print(f"[{pid}] stream OK deltas={sum(1 for e in events if 'delta' in e)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
