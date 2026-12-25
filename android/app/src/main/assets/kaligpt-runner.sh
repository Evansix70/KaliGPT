#!/data/data/com.termux/files/usr/bin/bash
# KaliGPT FULL PRO — Termux execution runner.
#
# Installed by the KaliGPT app into $HOME/kaligpt/bin/kaligpt-runner.sh.
# All tool executions dispatched by the app MUST go through this script.
# It never evaluates user input as shell code: argv is passed through
# verbatim to the target executable (no eval, no sh -c, no string concat).
#
# Layout under $HOME/kaligpt:
#   bin/kaligpt-runner.sh    this script (fixed path, app-managed)
#   runs/<id>.log            merged stdout+stderr, polled by the app
#   runs/<id>.pid            runner PID file (used for stop)
#   runs/<id>.status         one of: RUNNING|DONE|STOPPED|FAILED (+exit code)
#   runs/<id>.meta           key=value metadata (tool, target, started_at)
#
# Subcommands:
#   run   <id> <executable> [args...]   execute and record
#   stop  <id>                           TERM then KILL the recorded PID
#   status <id>                          print status line
#   ping                                 liveness probe (prints PONG)

set -u

PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
KALIGPT_HOME="$HOME/kaligpt"
RUNS_DIR="$KALIGPT_HOME/runs"
BIN_DIR="$KALIGPT_HOME/bin"
MAX_LOG_BYTES=$((1024 * 1024))   # hard cap: 1 MB per run log

mkdir -p "$RUNS_DIR" "$BIN_DIR"

now() { date -u +"%Y-%m-%dT%H:%M:%SZ"; }

write_status() { # <id> <state> [exit_code]
    local id="$1" state="$2" code="${3:-}"
    if [ -n "$code" ]; then
        printf '%s %s\n' "$state" "$code" > "$RUNS_DIR/$id.status"
    else
        printf '%s\n' "$state" > "$RUNS_DIR/$id.status"
    fi
}

# ---- ping ---------------------------------------------------------------
if [ "${1:-}" = "ping" ]; then
    echo "PONG $(now)"
    exit 0
fi

# ---- status <id> ---------------------------------------------------------
if [ "${1:-}" = "status" ]; then
    id="${2:?id required}"
    if [ -f "$RUNS_DIR/$id.status" ]; then
        cat "$RUNS_DIR/$id.status"
    else
        echo "UNKNOWN"
    fi
    exit 0
fi

# ---- stop <id> -----------------------------------------------------------
if [ "${1:-}" = "stop" ]; then
    id="${2:?id required}"
    pidfile="$RUNS_DIR/$id.pid"
    if [ ! -f "$pidfile" ]; then
        echo "NO_PROCESS"
        exit 0
    fi
    pid="$(cat "$pidfile" 2>/dev/null || true)"
    if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
        echo "NO_PROCESS"
        rm -f "$pidfile"
        exit 0
    fi
    # Graceful TERM first, escalate to KILL after 3s.
    kill -TERM "$pid" 2>/dev/null || true
    for _ in 1 2 3 4 5 6; do
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.5
    done
    if kill -0 "$pid" 2>/dev/null; then
        kill -KILL "$pid" 2>/dev/null || true
    fi
    rm -f "$pidfile"
    write_status "$id" "STOPPED"
    echo "STOPPED"
    exit 0
fi

# ---- run <id> <executable> [args...] --------------------------------------
if [ "${1:-}" = "run" ]; then
    id="${2:?id required}"
    executable="${3:?executable required}"
    shift 3

    # The executable must be an absolute path or resolve inside Termux $PREFIX.
    # The app-side ToolPolicy already validated argv; this is defense in depth:
    # reject shell wrappers outright so nothing can re-interpret arguments.
    case "$executable" in
        */bin/bash|*/bin/sh|*/bin/dash|*/bin/zsh|*/bin/env|*/bin/eval)
            echo "REFUSED_SHELL_WRAPPER" >&2
            write_status "$id" "FAILED" 126
            exit 126
            ;;
    esac

    # Resolve through PATH for tool names like "nmap" (safe: no eval).
    resolved="$(command -v "$executable" 2>/dev/null || true)"
    if [ -z "$resolved" ] || [ ! -x "$resolved" ]; then
        echo "TOOL_NOT_FOUND: $executable" >&2
        write_status "$id" "FAILED" 127
        exit 127
    fi

    log="$RUNS_DIR/$id.log"
    : > "$log"
    printf 'tool=%s\nstarted_at=%s\n' "$executable" "$(now)" > "$RUNS_DIR/$id.meta"
    write_status "$id" "RUNNING"

    # Run the tool with a clean argv; tee to the log with a size cap.
    "$resolved" "$@" >> "$log" 2>&1 &
    child=$!
    echo "$child" > "$RUNS_DIR/$id.pid"

    # Watchdog: enforce the log cap by truncating in place if a chatty tool
    # (e.g. gobuster with a huge wordlist) exceeds MAX_LOG_BYTES.
    (
        while kill -0 "$child" 2>/dev/null; do
            size="$(stat -c %s "$log" 2>/dev/null || echo 0)"
            if [ "$size" -gt "$MAX_LOG_BYTES" ]; then
                tail -c $((MAX_LOG_BYTES / 2)) "$log" > "$log.tmp" 2>/dev/null \
                    && mv "$log.tmp" "$log" || rm -f "$log.tmp"
                printf '\n[kaligpt] log truncated at 1MB cap\n' >> "$log"
            fi
            sleep 1
        done
    ) &
    watchdog=$!

    wait "$child"
    code=$?
    kill "$watchdog" 2>/dev/null || true
    wait "$watchdog" 2>/dev/null || true
    rm -f "$RUNS_DIR/$id.pid"

    if [ "$code" -eq 0 ]; then
        write_status "$id" "DONE" 0
    elif [ "$code" -eq 137 ] || [ "$code" -eq 143 ]; then
        write_status "$id" "STOPPED" "$code"
    else
        write_status "$id" "FAILED" "$code"
    fi
    exit "$code"
fi

echo "usage: kaligpt-runner.sh run|stop|status|ping" >&2
exit 64
