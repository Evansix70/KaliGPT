# KaliGPT FULL PRO

KaliGPT FULL PRO is a real cybersecurity/pentesting platform for authorized labs, with:
- **Android app** (Kotlin + Jetpack Compose, no Root required)
- **Python FastAPI backend** (deployable on Render)
- **AI providers**: OpenAI API + OpenRouter API (default: `openrouter/free`), with cached live model discovery
- **Real tool execution**: Nmap, WhatWeb, theHarvester (Termux native); Nikto, Gobuster, Dnsenum, SSLScan (proot-distro Kali rootless); SQLMap (external SSH lab, detection-only) — executed through a hardened Termux runner with live output, Start/Stop and AI analysis of the REAL results
- **Authorized-lab enforcement**: every run is gated by a confirmed lab scope (hosts/CIDRs/domains) and a per-tool argv allowlist
- **Termux integration** with explicit user approval; NetHunter Rootless compatible
- **Bilingual AI chat**: Albanian and English
- **Defensive tools**: authorized website security checks, code analyzer, AI code review, tool-output analysis, scan history & reports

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

## AI integration (F2)

- `GET /api/v1/config` returns providers, `configured` status (key present on server), default model, and the cached model catalog with `context_window`, `is_free`, `supports_streaming`, and `max_tokens`.
- `GET /api/v1/models?provider=openrouter|openai&refresh=false` returns live model metadata from the provider API, falling back gracefully to the curated static catalog.
- `POST /api/v1/chat` and `POST /api/v1/chat/stream` validate provider/model, clamp `max_tokens`, bound conversation context, and return structured errors (`error.code`, `error.message`, optional `retry_after`) with secret redaction.
- Android Settings loads the catalog automatically, marks providers with a server key (`✓`), offers "Backend default", free/paid model chips, and EN/SQ selection. Chat shows the resolved provider/model, supports **Stop** to cancel streaming, and displays rate-limit quota.
- Manual live smoke test (never run in CI): `cd backend && APP_API_KEY=... OPENROUTER_API_KEY=... .venv/bin/python scripts/smoke_ai.py --run`.

## Status

This project is built incrementally. See `docs/ARCHITECTURE.md` for the full plan and current status.

## F3 — Hygiene & data lifecycle

- Backend now sends security headers (`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, HSTS in production) on **every** response, including rate-limited 429s.
- Reports can be deleted: `DELETE /api/v1/reports/{id}` removes one; `DELETE /api/v1/reports` wipes all history. The Android Reports screen has per-report Delete plus a confirmed Delete-all.
- Forced catalog refreshes (`GET /api/v1/models?refresh=true`) are throttled to one upstream call per 60 seconds process-wide, so clients cannot hammer provider catalog APIs on free-tier deployments.
- Android report details render findings with severity/line/rule instead of raw JSON.

## F5 — Cybersecurity toolkit (real execution)

- **Real tools, real results.** Tools are installed and executed on the device (Termux / proot-distro Kali rootless) or on an external authorized lab over SSH — never simulated. The AI analyzes the actual tool output; it is contractually forbidden from inventing findings (anti-fabrication prompt), and the raw output is stored in the report for verification.
- **Hardened Termux runner** (`kaligpt-runner.sh`): fixed-path script, executes only validated argv arrays (never shell strings), live log with a 1MB cap, PID-based Start/Stop (TERM→KILL), status file protocol. Refuses shell wrappers as executables. Tier B tools run via `--proot kali` (proot-distro login) with strict token validation; Tier C (SQLMap) is blocked on-device until an SSH lab transport is configured.
- **Per-tool argument allowlists** (`ToolPolicy`): every flag/value is validated against the registered spec with strict character classes — command injection is impossible by construction. Nmap runs TCP-connect scans (no root); SQLMap is detection-only (`--batch`, level/risk ≤ 3, no `--os-shell`/`--os-cmd`) and runs only on an external lab.
- **Authorized-lab scope guard** (`LabScope`): an active, explicitly confirmed lab is mandatory for every lab-scoped tool; every target must match a lab entry (exact host, subdomain of a lab domain, or CIDR member) or the run is refused. theHarvester (public-source OSINT) is the only exemption.
- **Tiers**: A = native Termux (nmap, whatweb, theHarvester), B = proot-distro Kali rootless (nikto, gobuster, dnsenum, sslscan — dispatched via the runner's `--proot kali` option), C = external SSH lab (sqlmap — dispatched via the runner's `--ssh <alias>` option; the alias must exist in the user's Termux `~/.ssh/config`, KaliGPT never stores credentials; SQLMap stays detection-only: `--batch`, level/risk ≤ 3, no os-shell/os-cmd). Community repos (i-HakLab etc.) are opt-in and clearly separated from official Termux packages.
- **Terminal UI**: live output polling (500ms), Start/Stop per run, exit codes, one-tap AI analysis of the run.
- **Toolkit UI**: categories, per-tool specs, tier badges, install commands, lab manager with activation/deactivation.
- **Backend**: `POST /api/v1/tools/analyze` (chat rate bucket) validates tool/target/exit-code, redacts secrets from output, caps it at 10k chars, and stores a `tool_run` report containing the real output plus the AI summary.

## F4 — AI platform professionalization

- **AI Review** (`POST /api/v1/analyze/ai`): combines the existing rule-based findings with an AI-generated prioritized remediation plan. The code excerpt is **redacted for secrets and hard-bounded at 8000 characters** before it is sent upstream; responses are capped at 700 tokens. Shares the chat rate-limit bucket (30/min), never the general one. The Android Analyzer has an "AI Review (add-on)" button that renders the plan alongside the rule findings.
- **Observability**: `/health` now also reports `version`, `uptime_seconds`, per-provider `configured` status, and `reports_count` — all additive fields. Chat streams emit SSE comment keepalive frames (`: keepalive`) every 15 seconds during provider silence so free-tier proxies do not drop idle connections; existing clients ignore comment frames by spec.
- **Report filtering**: `GET /api/v1/reports?type=scan|analyze` (optional; without the parameter the behavior is identical to before, enforced by a regression test).
- **Offline reports cache**: the Android app stores the last 100 fetched reports in `EncryptedSharedPreferences` and shows them with an offline banner when the backend is unreachable — no plaintext fallback.

## F6 — Signed release pipeline

- **Release APK is built and signed in CI** (separate `release` job after build+tests): the keystore is decoded at build time from the `KALIGPT_KEYSTORE_BASE64` secret into the build dir — **never committed to the repo**. The password comes from `KALIGPT_KEYSTORE_PASSWORD`.
- **Fail-loud verification**: after `assembleRelease`, `apksigner verify --print-certs` runs and the job fails if the APK is not properly signed — a broken secret config can never ship silently. If the secrets are absent, Gradle still builds but produces an *unsigned* APK (no fake/hardcoded keystore can ever be used).
- Artifacts per run: `kaligpt-full-pro-debug-apk` (unsigned debug, for quick testing) and `kaligpt-full-pro-release-apk` (signed, for installation).
- Keystore: RSA 2048, alias `kaligpt`, validity until 2051; a backup lives only on the developer device outside the repo. Keep it safe — losing it means a new app identity for future updates.
