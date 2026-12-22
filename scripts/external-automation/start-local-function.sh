#!/usr/bin/env bash
set -Eeuo pipefail

usage() {
    cat >&2 <<'EOF'
Usage: scripts/external-automation/start-local-function.sh [options]

Options:
  --env NAME           Use config/env/.env.NAME through EXTERNAL_AUTOMATION_ENV (default: local)
  --env-file PATH      Use an explicit env file through EXTERNAL_AUTOMATION_ENV_FILE
  --host HOST          Override HOST for the local function process
  --port PORT          Override PORT for the local function process
  --debug              Run through debugpy and force DEBUG logs
  --debug-host HOST    debugpy listen host (default: 127.0.0.1)
  --debug-port PORT    debugpy listen port (default: 5678)
  --debug-wait         Wait for a debugger before starting the function
  -h, --help           Show this help
EOF
}

require_value() {
    local option="$1"
    local value="${2:-}"
    if [[ -z "$value" || "$value" == --* ]]; then
        printf '%s requires a value\n' "$option" >&2
        exit 2
    fi
}

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/../.." && pwd -P)"
FUNCTION_DIR="$REPO_ROOT/functions/external-automation"
PYTHON_BIN="${PYTHON:-python3}"
if [[ "$PYTHON_BIN" == */* && "$PYTHON_BIN" != /* ]]; then
    PYTHON_BIN_DIR="$(cd -- "$(dirname -- "$PYTHON_BIN")" 2>/dev/null && pwd -P)" || {
        printf '%s is required\n' "$PYTHON_BIN" >&2
        exit 127
    }
    PYTHON_BIN="$PYTHON_BIN_DIR/$(basename -- "$PYTHON_BIN")"
fi

env_name="${EXTERNAL_AUTOMATION_ENV:-local}"
env_file="${EXTERNAL_AUTOMATION_ENV_FILE:-}"
host="${HOST:-}"
port="${PORT:-}"
debug=false
debug_wait=false
debug_host="127.0.0.1"
debug_port="5678"

while [[ "$#" -gt 0 ]]; do
    case "$1" in
        --env)
            require_value "$1" "${2:-}"
            env_name="$2"
            env_file=""
            shift 2
            ;;
        --env-file)
            require_value "$1" "${2:-}"
            env_file="$2"
            env_name=""
            shift 2
            ;;
        --host)
            require_value "$1" "${2:-}"
            host="$2"
            shift 2
            ;;
        --port)
            require_value "$1" "${2:-}"
            port="$2"
            shift 2
            ;;
        --debug)
            debug=true
            shift
            ;;
        --debug-host)
            require_value "$1" "${2:-}"
            debug_host="$2"
            shift 2
            ;;
        --debug-port)
            require_value "$1" "${2:-}"
            debug_port="$2"
            shift 2
            ;;
        --debug-wait)
            debug=true
            debug_wait=true
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            printf 'Unknown option: %s\n' "$1" >&2
            usage
            exit 2
            ;;
    esac
done

if ! command -v "$PYTHON_BIN" >/dev/null 2>&1; then
    printf '%s is required\n' "$PYTHON_BIN" >&2
    exit 127
fi

if [[ ! -d "$FUNCTION_DIR/src" ]]; then
    printf 'Function source directory does not exist: %s\n' "$FUNCTION_DIR/src" >&2
    exit 1
fi

if [[ -n "$env_file" ]]; then
    export EXTERNAL_AUTOMATION_ENV_FILE="$env_file"
    unset EXTERNAL_AUTOMATION_ENV
else
    export EXTERNAL_AUTOMATION_ENV="${env_name:-local}"
    unset EXTERNAL_AUTOMATION_ENV_FILE
fi

if [[ -n "$host" ]]; then
    export HOST="$host"
fi

if [[ -n "$port" ]]; then
    export PORT="$port"
fi

if [[ "$debug" == true ]]; then
    export EXTERNAL_AUTOMATION_LOG_LEVEL="DEBUG"
fi

export PYTHONPATH="$FUNCTION_DIR/src${PYTHONPATH:+:$PYTHONPATH}"

url_host="${host:-127.0.0.1}"
if [[ "$url_host" == "0.0.0.0" ]]; then
    url_host="127.0.0.1"
fi
url_port="${port:-9000}"

printf 'Starting external automation local function\n' >&2
if [[ -n "$env_file" ]]; then
    printf 'Environment file: %s\n' "$env_file" >&2
else
    printf 'Environment: %s\n' "${env_name:-local}" >&2
fi
printf 'Function URL: http://%s:%s/invoke\n' "$url_host" "$url_port" >&2

cd "$FUNCTION_DIR"

command_args=("$PYTHON_BIN")
if [[ "$debug" == true ]]; then
    if ! "$PYTHON_BIN" -c 'import debugpy' >/dev/null 2>&1; then
        printf 'debugpy is required for --debug. Install locally with: %s -m pip install debugpy\n' "$PYTHON_BIN" >&2
        exit 127
    fi
    printf 'Debugpy: listening on %s:%s\n' "$debug_host" "$debug_port" >&2
    command_args+=("-m" "debugpy" "--listen" "$debug_host:$debug_port")
    if [[ "$debug_wait" == true ]]; then
        printf 'Debugpy: waiting for debugger client before startup\n' >&2
        command_args+=("--wait-for-client")
    fi
fi
command_args+=("-m" "saasforge_external_automation")

exec "${command_args[@]}"
