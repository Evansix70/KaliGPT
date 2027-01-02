#!/data/data/com.termux/files/usr/bin/bash
# KaliGPT FULL PRO — Termux execution runner.
#
# Installed by the KaliGPT app into $HOME/kaligpt/bin/kaligpt-runner.sh.
# All tool executions dispatched by the app MUST go through this script.
# It never evaluates user input as shell code: argv is passed through
# verbatim to the target executable (no eval, no sh -c, no string concat).
#
# Layout:
#   $HOME/kaligpt/bin/kaligpt-runner.sh   this script (fixed path, app-managed)
#   /sdcard/Documents/KaliGPT/runs/       shared transport (Termux and the app
#                                         have different Android UIDs), holding:
#     <id>.log                            merged stdout+stderr, polled by the app
#     <id>.pid                            runner PID file (used for stop)
#     <id>.status                         RUNNING|DONE|STOPPED|FAILED|DISPATCHED
#     <id>.meta                           key=value metadata (tool, started_at)
# Requires `termux-setup-storage` (shared storage permission) on first use.
#
# Subcommands:
#   run   <id> [--proot <distro> | --ssh <host>] <executable> [args...]
#                                        execute and record (Tier A native,
#                                        Tier B inside proot-distro Kali,
#                                        Tier C on an external SSH lab)
#   check <id> <tool>                    probe tool presence (--version) for
#                                        the install-status manager; result
#                                        lands in <id>.status + <id>.log
#   stop  <id>                           TERM then KILL the recorded PID
#   status <id>                          print status line
#   ping                                 liveness probe (prints PONG)

set -u

PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"
KALIGPT_HOME="$HOME/kaligpt"
BIN_DIR="$KALIGPT_HOME/bin"
SHARED_ROOT="${KALIGPT_SHARED_ROOT:-/sdcard/Documents/KaliGPT}"
RUNS_DIR="$SHARED_ROOT/runs"
MAX_LOG_BYTES=$((1024 * 1024))   # hard cap: 1 MB per run log

mkdir -p "$RUNS_DIR" "$BIN_DIR"

now() { date -u +"%Y-%m-%dT%H:%M:%SZ"; }

# Run ids come from the app, but validate defensively so no caller can traverse
# out of RUNS_DIR via the intent arguments.
valid_id() {
    case "${1:-}" in
        ""|*/*|*..*|*[!A-Za-z0-9._-]*) return 1 ;;
        *) return 0 ;;
    esac
}

# Proot distro names and executable names are strict single tokens: no paths,
# no shell metacharacters, no traversal.
valid_token() {
    case "${1:-}" in
        ""|*/*|*..*|*[!A-Za-z0-9._+-]*) return 1 ;;
        *) return 0 ;;
    esac
}

valid_distro() {
    case "${1:-}" in
        ""|*/*|*[!A-Za-z0-9_-]*) return 1 ;;
        *) return 0 ;;
    esac
}

# SSH host alias from ~/.ssh/config (Termux HOME) or user@host. No paths,
# no shell metacharacters, no whitespace.
valid_ssh_host() {
    case "${1:-}" in
        ""|*[!A-Za-z0-9._@-]*) return 1 ;;
        *) return 0 ;;
    esac
}

# POSIX single-quote for the remote command line that ssh re-parses.
# Every single quote in the token becomes '\'' — the ONLY character that can
# appear outside quotes is the quote itself, so no metacharacter can break out.
sq() {
    printf "'%s'" "${1//\'/\'\\\'\'}"
}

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

# ---- check <id> <tool> -----------------------------------------------------
# Install-status probe: runs the tool's --version through the SAME dispatch
# gates as a real run (validated token, proot resolution, status protocol).
# The app polls <id>.status: DONE 0 -> installed, FAILED 127 -> missing.
if [ "${1:-}" = "check" ]; then
    id="${2:?id required}"
    tool="${3:?tool required}"
    valid_id "$id" || { echo "REFUSED_INVALID_ID" >&2; exit 64; }
    valid_token "$tool" || { echo "REFUSED_INVALID_EXECUTABLE" >&2; exit 64; }
    case "$tool" in
        bash|sh|dash|zsh|env|eval|proot-distro|ssh|msfconsole)
            echo "REFUSED_SHELL_WRAPPER" >&2; exit 126 ;;
    esac
    # Re-dispatch to ourselves as a version probe run (Tier A semantics).
    # Use the same interpreter that is running this script: Termux installs
    # the runner executable, but bash-invoked copies must work identically.
    self_runner="$0"
    case "$self_runner" in
        /*) ;;
        *) self_runner="$(pwd)/$self_runner" ;;
    esac
    exec "${PREFIX}/bin/bash" "$self_runner" run "$id" "$tool" --version
fi

# ---- status <id> ---------------------------------------------------------
if [ "${1:-}" = "status" ]; then
    id="${2:?id required}"
    valid_id "$id" || { echo "REFUSED_INVALID_ID" >&2; exit 64; }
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
    valid_id "$id" || { echo "REFUSED_INVALID_ID" >&2; exit 64; }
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
    write_status "$id" "STOPPED" 143
    echo "STOPPED"
    exit 0
fi

# ---- run <id> [--proot <distro> | --ssh <host>] <executable> [args...] ----
if [ "${1:-}" = "run" ]; then
    id="${2:?id required}"
    shift 2
    valid_id "$id" || { echo "REFUSED_INVALID_ID" >&2; exit 64; }

    proot_distro=""
    ssh_host=""
    if [ "${1:-}" = "--proot" ]; then
        proot_distro="${2:?distro required}"
        valid_distro "$proot_distro" || {
            echo "REFUSED_INVALID_DISTRO" >&2
            write_status "$id" "FAILED" 64
            exit 64
        }
        shift 2
    elif [ "${1:-}" = "--ssh" ]; then
        ssh_host="${2:?ssh host required}"
        valid_ssh_host "$ssh_host" || {
            echo "REFUSED_INVALID_SSH_HOST" >&2
            write_status "$id" "FAILED" 64
            exit 64
        }
        shift 2
    fi

    executable="${1:?executable required}"
    shift 1
    valid_token "$executable" || {
        echo "REFUSED_INVALID_EXECUTABLE" >&2
        write_status "$id" "FAILED" 64
        exit 64
    }

    # The app-side ToolPolicy already validated argv; this is defense in depth:
    # reject shell wrappers outright so nothing can re-interpret arguments.
    # msfconsole is special-cased below: it only ever runs a composed -x
    # command built from validated module/rhosts, never free-form input.
    case "$executable" in
        bash|sh|dash|zsh|env|eval|proot-distro|ssh)
            echo "REFUSED_SHELL_WRAPPER" >&2
            write_status "$id" "FAILED" 126
            exit 126
            ;;
    esac

    # Metasploit: accept ONLY the composed -x form produced by the app
    # (use auxiliary/scanner/...; set RHOSTS <host>; run; exit). The module
    # must be auxiliary/scanner/*, RHOSTS a host/CIDR token — anything else
    # is refused here as defense in depth behind ToolPolicy. The command is
    # REBUILT from parsed parts, so no metacharacter can survive.
    if [ "$executable" = "msfconsole" ]; then
        # Expect exactly: -x "<composed>"
        if [ "${1:-}" != "-x" ] || [ "$#" -ne 2 ]; then
            echo "REFUSED_MSF_FORM" >&2
            write_status "$id" "FAILED" 64
            exit 64
        fi
        msf_x="$2"
        case "$msf_x" in
            "use auxiliary/scanner/"*"; set RHOSTS "*"; run; exit") ;;
            *) echo "REFUSED_MSF_FORM" >&2; write_status "$id" "FAILED" 64; exit 64 ;;
        esac
        msf_module="${msf_x#use }"
        msf_module="${msf_module%; set RHOSTS *; run; exit}"
        case "$msf_module" in
            auxiliary/scanner/*/*) ;;
            *) echo "REFUSED_MSF_MODULE" >&2; write_status "$id" "FAILED" 64; exit 64 ;;
        esac
        case "$msf_module" in
            *[!a-z0-9_/]*) echo "REFUSED_MSF_MODULE" >&2; write_status "$id" "FAILED" 64; exit 64 ;;
        esac
        msf_rhosts="${msf_x#use $msf_module; set RHOSTS }"
        msf_rhosts="${msf_rhosts%; run; exit}"
        case "$msf_rhosts" in
            ""|*[!A-Za-z0-9./_-]*) echo "REFUSED_MSF_RHOSTS" >&2; write_status "$id" "FAILED" 64; exit 64 ;;
        esac
        # Rebuild from parsed parts — canonical form only.
        set -- "-x" "use $msf_module; set RHOSTS $msf_rhosts; run; exit"
    fi

    if [ -n "$ssh_host" ]; then
        # Tier C: run on the external lab over ssh. ssh re-parses the remote
        # command line through the REMOTE shell, so every token must be
        # POSIX single-quoted — the only unquoted char possible is the quote
        # itself, so no metacharacter can break out of the quoting.
        # NOTE: the tool args are embedded in remote_cmd ONLY. ssh joins any
        # additional argv after the command with raw spaces and hands them
        # to the remote shell UNQUOTED — so nothing may be appended after
        # remote_cmd, and the launch below must not add "$@" for ssh runs.
        ssh_bin="$(command -v ssh 2>/dev/null || true)"
        if [ -z "$ssh_bin" ] || [ ! -x "$ssh_bin" ]; then
            echo "SSH_NOT_FOUND: pkg install openssh in Termux" >&2
            write_status "$id" "FAILED" 127
            exit 127
        fi
        remote_cmd="$executable"
        for arg in "$@"; do
            remote_cmd="$remote_cmd $(sq "$arg")"
        done
        cmd=("$ssh_bin" -o BatchMode=yes -o ConnectTimeout=15 "$ssh_host" "$remote_cmd")
    elif [ -n "$proot_distro" ]; then
        launcher="$(command -v proot-distro 2>/dev/null || true)"
        if [ -z "$launcher" ] || [ ! -x "$launcher" ]; then
            echo "PROOT_DISTRO_NOT_FOUND: install proot-distro and Kali rootless in Termux" >&2
            write_status "$id" "FAILED" 127
            exit 127
        fi
        cmd=("$launcher" "login" "$proot_distro" "--" "$executable")
    else
        # Resolve through PATH for tool names like "nmap" (safe: no eval).
        resolved="$(command -v "$executable" 2>/dev/null || true)"
        if [ -z "$resolved" ] || [ ! -x "$resolved" ]; then
            echo "TOOL_NOT_FOUND: $executable" >&2
            write_status "$id" "FAILED" 127
            exit 127
        fi
        cmd=("$resolved")
    fi

    if [ ! -w "$RUNS_DIR" ]; then
        echo "SHARED_STORAGE_UNAVAILABLE: run 'termux-setup-storage' and grant storage access" >&2
        write_status "$id" "FAILED" 77
        exit 77
    fi

    log="$RUNS_DIR/$id.log"
    : > "$log"
    if [ -n "$ssh_host" ]; then
        printf 'tool=%s\nstarted_at=%s\nvia=ssh:%s\n' "$executable" "$(now)" "$ssh_host" > "$RUNS_DIR/$id.meta"
    else
        printf 'tool=%s\nstarted_at=%s\n' "$executable" "$(now)" > "$RUNS_DIR/$id.meta"
    fi
    write_status "$id" "RUNNING"

    # Run the tool with a clean argv; tee to the log with a size cap.
    # ssh runs already carry the full quoted argv inside remote_cmd, so "$@"
    # is appended ONLY for local/proot launches.
    if [ -n "$ssh_host" ]; then
        "${cmd[@]}" >> "$log" 2>&1 &
    else
        "${cmd[@]}" "$@" >> "$log" 2>&1 &
    fi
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
