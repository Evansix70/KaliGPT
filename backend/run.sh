#!/usr/bin/env bash
set -euo pipefail
export HOST="${HOST:-0.0.0.0}"
export PORT="${PORT:-8000}"
# --reload is for local dev; Render uses startCommand without reload.
exec uvicorn app.main:app --host "$HOST" --port "$PORT"
