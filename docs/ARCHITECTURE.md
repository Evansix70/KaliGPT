# KaliGPT FULL PRO — Architecture

## 1. Goals

KaliGPT FULL PRO is a **defensive** cybersecurity AI assistant for Android. It helps users learn, analyze code, and perform **authorized** security checks on websites they own or have permission to test. It does **not** provide exploit automation, intrusion tooling, or root-only features.

## 2. High-level architecture

```
┌─────────────────────────────────────────────────────────────┐
│                      Android App (Kotlin)                   │
│  Jetpack Compose UI  •  EncryptedSharedPreferences         │
│  ┌──────────┐ ┌──────────┐ ┌──────────┐ ┌───────────────┐  │
│  │ AI Chat  │ │ Analyzer │ │ Scanner  │ │ Reports/Hist. │  │
│  └────┬─────┘ └────┬─────┘ └────┬─────┘ └──────┬────────┘  │
│       │            │            │               │            │
│  ┌────▼────────────▼────────────▼───────────────▼────────┐  │
│  │              Repository / API Client (Retrofit)        │  │
│  └──────────────────────────┬─────────────────────────────┘  │
│                             │ HTTPS                          │
│  ┌──────────────────────────▼─────────────────────────────┐  │
│  │        Termux Integration (Intent, user-approved)      │  │
│  │   RUN_COMMAND intent -> shows command -> user confirms │  │
│  └────────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                              │
                              │ HTTPS (Bearer API key)
                              ▼
┌─────────────────────────────────────────────────────────────┐
│                 FastAPI Backend (Python, Render)            │
│  ┌─────────┐ ┌─────────┐ ┌─────────┐ ┌──────────────────┐  │
│  │ /chat   │ │/analyze │ │ /scan   │ │ /reports /health │  │
│  └────┬────┘ └────┬────┘ └────┬────┘ └────────┬─────────┘  │
│       │           │           │               │             │
│  ┌────▼───────────▼───────────▼───────────────▼─────────┐  │
│  │                    Services Layer                      │  │
│  │  ai_provider.py  analyzer.py  scanner.py  report_store │  │
│  └────┬──────────────────────────────────────────────────┘  │
│       │                                                     │
│  ┌────▼──────────────────────────────────────────────────┐  │
│  │  OpenAI API  /  OpenRouter API  (configurable model)  │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
```

## 3. Components

### 3.1 Android app (`android/`)
- **Language/UI**: Kotlin + Jetpack Compose, Material 3 dark theme.
- **Theme**: Professional dark cybersecurity look (background #0D1117 / #121212, orange #FF9800, green #00E676 accents).
- **Min SDK**: 26 (Android 8.0) — broad device support, no root.
- **Architecture**: Single-activity, Compose Navigation, MVVM (ViewModel + Repository).
- **Networking**: Retrofit + OkHttp + Kotlinx Serialization.
- **Secure storage**: `EncryptedSharedPreferences` (Jetpack Security) for API keys and backend URL.
- **Screens**:
  1. **Chat** — bilingual (AL/EN) AI chat, message history, model/provider selector.
  2. **Code Analyzer** — paste/upload code (PHP/Python/JS/HTML/CSS), get findings.
  3. **Web Scanner** — authorized security checks (user must confirm ownership/permission).
  4. **Termux** — build a command suggestion, **preview it**, require explicit approval toggle + confirm before sending `RUN_COMMAND` intent to Termux.
  5. **Reports/History** — list of past scans/analyses, detail view, export/share.
  6. **Settings** — backend URL, provider, model, API keys (stored encrypted), language.

### 3.2 Termux integration (no root, explicit approval)
- Uses Termux `RUN_COMMAND` intent (`com.termux.RUN_COMMAND`) documented by Termux.
- **Safety flow (mandatory):**
  1. User types or AI suggests a command — shown in a read-only preview box.
  2. User must check "I understand and approve running this command".
  3. User presses "Run in Termux" — only then is the intent dispatched.
  4. App logs the approval + command in local history.
- The app **never** executes commands itself; it only hands them to Termux after approval.
- Compatible with NetHunter Rootless (which runs inside Termux) — no root APIs used.

### 3.3 Backend (`backend/`)
- **Framework**: FastAPI (Python 3.11+).
- **Deploy**: Render via `render.yaml` (or any ASGI host). Uses `PORT` env var.
- **Auth**: Optional `X-API-Key` header checked against `APP_API_KEY` env (protects your backend). AI provider keys are read from server env, never from client.
- **Endpoints**:
  - `GET /api/v1/config` — app/provider configuration, key presence, and model catalog.
  - `GET /api/v1/models` — cached live model discovery with static fallback (`provider`, `refresh`).
  - `POST /api/v1/chat/stream` — SSE streaming (`delta`, `done`, structured `error`).
  - `GET /health` — health check.
  - `POST /api/v1/chat` — chat completion (messages, language, provider, model).
  - `POST /api/v1/analyze` — static code analysis (language, code) -> findings.
  - `POST /api/v1/analyze/ai` — rule findings + AI-generated prioritized remediation summary (F4).
  - `POST /api/v1/scan` — authorized web security checks (url, authorized=true).
  - `GET /api/v1/reports` — list reports.
  - `GET /api/v1/reports/{id}` — report detail.
  - `DELETE /api/v1/reports/{id}` — delete one report (privacy lifecycle).
  - `DELETE /api/v1/reports` — wipe all reports; returns `{"deleted": n}`.
- **AI provider layer** (`services/ai_provider.py`):
  - Supports `openai` and `openrouter` providers.
  - Default model: `openrouter/free`.
  - OpenRouter calls use `https://openrouter.ai/api/v1` with required headers.
  - OpenAI calls use official `openai` SDK.
  - System prompt enforces defensive-only, bilingual (AL/EN) behavior.

### 3.4 Code analyzer (`services/analyzer.py`)
Static, rule-based checks (defensive) for PHP, Python, JavaScript, HTML, CSS:
- Dangerous functions/sinks (e.g., `eval`, `exec`, `system`, `innerHTML`, SQL string concat).
- Hardcoded secrets patterns.
- Insecure config hints (debug on, weak crypto hints).
- HTML/CSS: inline scripts, missing CSP hints, mixed-content URLs.
- Returns structured findings: severity, line, rule_id, message, recommendation.
- **No code execution.**

### 3.5 Web scanner (`services/scanner.py`)
Authorized, non-intrusive checks only:
- Requires `authorized: true` and a valid URL; refuses otherwise.
- Fetches the page (HEAD/GET with timeout) and inspects:
  - Security headers (CSP, X-Frame-Options, X-Content-Type-Options, HSTS, Referrer-Policy, Permissions-Policy).
  - Cookie flags (Secure, HttpOnly, SameSite).
  - Basic TLS/HTTPS usage.
  - Server/version header disclosure.
  - `robots.txt` / basic info exposure hints.
- Returns a report with score, findings, and recommendations.
- **No exploitation, no brute force, no port scanning, no vulnerability exploitation.**

### 3.6 Reports & history
- Backend: in-memory store with optional JSON file persistence (`data/reports.json`) for simple deployments. Each scan/analysis produces a report with id, type, timestamp, summary, findings.
- Android: caches reports locally (Room or simple JSON store) and can also fetch from backend.

## 4. Security model

| Concern | Mitigation |
|---|---|
| API keys leakage | Server env vars; Android EncryptedSharedPreferences; never logged |
| Unauthorized scanning | `authorized` flag required + UI confirmation; defensive checks only |
| Command execution | No direct exec; Termux intent only after explicit user approval |
| Root requirement | None. All features work on non-rooted devices |
| Prompt abuse | System prompt constrains to defensive/bilingual; refuses harmful requests |
| Transport | HTTPS in production; cleartext allowed only for local dev |

## 5. Build & CI

- `.github/workflows/android-build.yml`: builds debug APK with Gradle on `ubuntu-latest`, uploads artifact.
- `.github/workflows/backend-ci.yml`: installs deps and runs `pytest`.

## 6. Incremental delivery plan

1. Architecture + folder structure + working backend skeleton + tests.  ✅
2. Backend: AI chat endpoint (OpenAI/OpenRouter) with mocked tests.  ✅
3. Backend: code analyzer + tests.  ✅
4. Backend: authorized web scanner + tests.  ✅
5. Backend: reports store + endpoints + tests.  ✅
6. Android: project scaffold, theme, navigation, settings (encrypted key storage).  ✅
7. Android: chat screen wired to backend.  ✅
8. Android: analyzer + scanner + reports screens.  ✅
9. Android: Termux integration with explicit approval flow.  ✅
10. CI: Android APK build workflow + backend CI.  ✅

### Post-delivery hardening
- **F0**: Android storage/network/Termux policy hardening, backend security headers and CI Android unit tests. ✅
- **F1**: Stability, error handling, network recovery, encrypted-store corruption quarantine, async SSRF DNS checks, client input validation, and OkHttp 4.12 / Compose compatibility fixes for CI. ✅
- **F2 (initial polish)**: Stream provider/model metadata + single-line SSE errors, model name validation, dedup-before-scoring in the scanner, live settings refresh in Chat, and safe report sharing. ✅
- **F2 — AI INTEGRATION**: Cached live provider/model catalog (`/api/v1/models`, enriched `/api/v1/config`), structured secret-redacted error taxonomy across HTTP/SSE, context/token limits, `X-RateLimit-*` quota headers, production fail-closed auth, catalog-driven Settings, Stop/cancel streaming, and manual live smoke script. ✅
- **F3 — HYGIENE & DATA LIFECYCLE**: HTTP security headers middleware (`X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, HSTS in production) on every response including 429s, report deletion (`DELETE /api/v1/reports/{id}`, `DELETE /api/v1/reports` for a full privacy wipe) with Android delete/delete-all UI and confirmation dialog, throttled forced catalog refresh (one upstream call per 60s process-wide), and human-readable report details (findings with severity/line instead of raw JSON). ✅
- **F4 — AI PLATFORM PROFESSIONALIZATION**: AI-augmented code review (`POST /api/v1/analyze/ai` — rule findings + prioritized AI remediation plan, secrets redacted and code excerpt hard-bounded at 8000 chars before leaving the server, capped at 700 max_tokens, chat rate bucket), observability (`/health` version/uptime/provider status/reports_count; SSE `: keepalive` comment frames every 15s during provider silence — invisible to existing clients), report type filter (`GET /api/v1/reports?type=scan|analyze`, backwards-compatible without the parameter), Android "AI Review" button in Analyzer, and an encrypted offline reports cache (last 100 reports, shown with an offline banner when the backend is unreachable). ✅
- **F5 — CYBERSECURITY TOOLKIT (real execution)**: Real tool execution platform. `kaligpt-runner.sh` installed in Termux executes ONLY validated argv (never shell strings), writes live output to `/sdcard/Documents/KaliGPT/runs/<id>.log` (1MB cap, watchdog truncation) and a PID/status file protocol for Start/Stop/status. Tier B tools are dispatched through the runner's `--proot <distro>` option (`proot-distro login kali -- <tool> <args>`), with strict token validation on both distro and executable names — paths, shell metacharacters and traversal are refused by the runner itself (defense in depth behind `ToolPolicy`). `ToolRegistry` declares per-tool argument specs (argv allowlist) across three tiers — A: native Termux (nmap, whatweb, theHarvester), B: proot-distro Kali rootless (nikto, gobuster, dnsenum, sslscan, nuclei), C: external SSH lab (sqlmap, detection-only, `--batch`, level/risk capped, no os-shell/os-cmd; msfconsole, auxiliary/scanner modules only). `ToolPolicy` validates every user-supplied (flag,value) against the spec with strict character allowlists — injection-proof by construction; boolean switch flags (e.g. `-sT`, `--batch`) are emitted exactly once; `host:port` targets are accepted with a 1–65535 port check; theHarvester's `-b` data source and Nuclei's `-severity` are fixed allowlists. `LabScope` gates every lab-scoped run: an active confirmed lab is mandatory, and the target must match a lab host/domain/CIDR exactly — theHarvester (public-source OSINT) is the only tool exempt via `requiresLabScope=false`. Backend `POST /api/v1/tools/analyze` makes AI analyze the REAL tool output (10k cap, secret-redacted) with an explicit anti-fabrication contract — findings must cite lines present in the output; the raw truncated output is stored in the `tool_run` report for verification (filterable via `GET /api/v1/reports?type=tool_run`). Android Toolkit screen (categories, tiers, per-tool specs, lab manager) and Terminal screen (live log polling 500ms, Start/Stop, per-tool structured target/wordlist fields, AI Analysis). ✅

- **KaliGPT 2.0 — ADVANCED SECURITY LABORATORY**: The platform graduates from toolkit to laboratory. **Nuclei** (Tier B) performs template-based vulnerability checks with a strict severity allowlist (`info|low|medium|high|critical`, comma-separated) and no custom-template flag surface (`-t`/`-l` are not in the spec — only the shipped templates run). **Metasploit** (Tier C) runs ONLY `auxiliary/scanner/*` modules on the controlled SSH lab: the app composes a deterministic `use <module>; set RHOSTS <rhosts>; run; exit` command from structured fields (`-m` module regex `^auxiliary/scanner/[a-z0-9_]+/[a-z0-9_]+$`, `-r` host/CIDR), the runner parses and REBUILDS the command from its parts (never trusting the raw string — no metacharacter can survive), and msfconsole additionally accepts only exactly `-x <composed>` with zero extra argv. Exploit/payload/encoder modules are refused by construction in `ToolPolicy`, again in the runner, and the composed form is verified end-to-end by live runner tests through the ssh single-quote transport. Backend accepts `nuclei`/`msfconsole` in `POST /api/v1/tools/analyze` with the same anti-fabrication contract, and `tool_run` reports are now first-class filterable citizens (`?type=tool_run`), enabling professional consolidated lab reporting. Android Terminal gains per-tool structured fields (nuclei severity, msf module+rhosts) with no free-form input anywhere. Version 2.0.0 (versionCode 3). ✅

- **F9 — TRAFFIC & DIAGNOSTICS TOOLS**: Four defensive diagnostics tools join the laboratory, all Tier A (native Termux). **TShark** performs READ-ONLY pcap analysis (`-r <file>` with statistics limited to `io,stat|conv,ip|conv,tcp|endpoints,ip`); live interface capture (`-i`) and write modes (`-w`) are not in the spec and are refused by construction, pcap paths must be relative under Termux home (no absolute paths, no traversal). **Dig** does passive public-DNS lookups with record types fixed to `A|AAAA|MX|NS|TXT|SOA|CNAME|PTR` (AXFR/ANY refused — no zone transfers). **Whois** queries public registries. **Traceroute** maps network paths to authorized lab hosts (the only lab-scoped one of the four). TShark/dig/whois are `requiresLabScope=false` (passive public-data tools), traceroute requires the confirmed lab. Backend accepts `tshark`/`traceroute` in the anti-fabrication analysis (dig/whois already were), so AI analysis and `tool_run` reporting cover the full diagnostics set. Android Terminal gains per-tool structured fields (pcap path + statistics form, record type) with no free-form input anywhere. Version 2.1.0 (versionCode 4). ✅

- **F10 — TOOL INTEGRATION MANAGER + HYDRA AUTH AUDIT**: A modular execution core (`tools/ToolIntegrationManager`) now orchestrates every tool with one entry point per lifecycle phase: **install status** (`probeInstall` — the runner gains a `check <id> <tool>` subcommand that probes `--version` through the SAME dispatch gates as a real run and reports via the status file protocol: DONE 0 = installed, FAILED 127 = missing; shell wrappers refused), **dependency requirements** (`dependenciesDescription` per tier: Termux package / proot Kali / SSH lab), **readiness gates** (`readinessGate` — lab/SSH-lab presence before any dispatch), **real execution** (`execute` — fail-fast typed errors through the unchanged LabScope + ToolPolicy gates, then runner dispatch), **monitoring** (status/output/meta via the existing file protocol), and **typed error handling** (`ToolError` sealed hierarchy with actionable messages). The Toolkit screen becomes a real manager: per-tool "Check install" probe with live status, dependency text, and tier badges. **Hydra** joins as an authentication-security audit tool (Tier C, authorized lab only, lab-scoped): fixed protocol list `ssh|ftp|http-get|http-post|smb` (allowlist-validated), user list optional + password wordlist required as relative paths under the lab home (no absolute/traversal), audit shortcut `-e nsr` (null/same/reverse login probes), and the spec is authored in exact CLI order (`-L … -P … -e nsr <host> <service>`) so argv passes through with NO composition and NO reordering risk — verified live through the ssh single-quote transport (argv arrives verbatim remotely). Backend accepts `hydra` in the anti-fabrication analysis and `tool_run` reporting. Version 2.2.0 (versionCode 5). ✅

- **F11 — BURP-COMPATIBLE HTTP WORKFLOW (HTTP Repeater)**: Burp Suite cannot run natively on Android/Termux, so its core Repeater workflow is implemented natively with **curl** (Tier A, `pkg install curl`, lab-scoped): craft one HTTP request with a fixed method set (`GET|HEAD|OPTIONS|POST|PUT|PATCH|DELETE` — TRACE/CONNECT refused), a symbolic content type (`json|form|text|xml`, mapped deterministically by `composeCurl` to the real `Content-Type:` header), an optional bounded body (allowlisted JSON/form-safe character class, max 1024 chars, no shell metacharacters/newlines), a timeout 1-60s, and `-i` so response headers + body are real and inspectable. Full Burp Suite proxy interception remains an external-laboratory workflow (SSH lab host, Tier C model documented in this file); the captured request/response can be fed to the backend `POST /api/v1/tools/analyze` (now accepts `curl`) for anti-fabrication AI analysis and `tool_run` reporting. Version 2.3.0 (versionCode 6). ✅

## 7. Non-goals (explicit)

- No root-only features.
- No exploit development, malware, credential harvesting, or intrusion automation.
- No unauthorized scanning or attacks.
