# KaliGPT FULL PRO

KaliGPT FULL PRO is a defensive cybersecurity AI assistant with:
- **Android app** (Kotlin + Jetpack Compose, no Root required)
- **Python FastAPI backend** (deployable on Render)
- **AI providers**: OpenAI API + OpenRouter API (default: `openrouter/free`)
- **Termux integration** with explicit user approval before any command execution
- **NetHunter Rootless compatibility** (no root-only features)
- **Bilingual AI chat**: Albanian and English
- **Defensive tools**: authorized website security checks, code analyzer, scan history & reports

## Repository layout

```
KaliGPT/
├── README.md
├── docs/
│   └── ARCHITECTURE.md          # Architecture & design decisions
├── backend/                     # FastAPI backend (Render-ready)
│   ├── app/
│   │   ├── main.py              # FastAPI app entry
│   │   ├── config.py            # Settings & env config
│   │   ├── security.py          # API key auth & safety helpers
│   │   ├── models.py            # Pydantic schemas
│   │   ├── routers/             # API routes
│   │   │   ├── health.py
│   │   │   ├── chat.py
│   │   │   ├── analyze.py
│   │   │   ├── scan.py
│   │   │   └── reports.py
│   │   └── services/            # Business logic
│   │       ├── ai_provider.py   # OpenAI/OpenRouter client
│   │       ├── analyzer.py      # Code security analyzer
│   │       ├── scanner.py       # Authorized web security checks
│   │       └── report_store.py  # In-memory + file-backed report store
│   ├── tests/                   # Pytest tests
│   ├── requirements.txt
│   ├── .env.example
│   ├── render.yaml
│   └── run.sh
├── android/                     # Android app (Kotlin + Jetpack Compose)
│   └── ... (Gradle project)
└── .github/workflows/
    ├── android-build.yml        # Builds APK on GitHub Actions
    └── backend-ci.yml           # Backend tests
```

## Quick start (backend)

```bash
cd backend
python -m venv .venv
source .venv/bin/activate   # on Windows: .venv\Scripts\activate
pip install -r requirements.txt
cp .env.example .env        # set your keys
./run.sh
```

API will be available at `http://localhost:8000` (docs at `/docs`).

## Security & ethics

- **Defensive only.** The scanner performs authorized, non-intrusive checks (headers, TLS info, basic misconfigurations) and requires an explicit `authorized: true` confirmation.
- **No Root required.** The Android app and all features work on non-rooted devices.
- **Termux commands require explicit user approval** in the app before execution.
- **API keys are never hardcoded.** Backend reads from environment; Android stores keys using EncryptedSharedPreferences.

## Status

This project is built incrementally. See `docs/ARCHITECTURE.md` for the full plan and current status.
