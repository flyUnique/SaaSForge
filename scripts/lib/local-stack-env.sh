#!/usr/bin/env bash
# Shared literal .env contract: exported environment > selected file > defaults.
APP_ENV="${APP_ENV:-local}"
case "$APP_ENV" in
    local|test|prod)
        ;;
    *)
        printf 'Invalid APP_ENV: %s (expected local, test or prod)\n' "$APP_ENV" >&2
        exit 1
        ;;
esac

CONFIG_ENV_FILE="${APP_ENV_FILE:-$REPO_ROOT/config/env/.env.${APP_ENV}}"

load_environment_file() {
    local file="$1"
    local line key value
    [[ -f "$file" ]] || return 0

    while IFS= read -r line || [[ -n "$line" ]]; do
        line="${line%$'\r'}"
        [[ -z "$line" || "$line" == \#* ]] && continue
        [[ "$line" == export\ * ]] && line="${line#export }"
        [[ "$line" == *=* ]] || continue
        key="${line%%=*}"
        value="${line#*=}"
        [[ "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || continue
        if [[ "$value" == \"*\" && "$value" == *\" ]]; then
            value="${value:1:${#value}-2}"
        elif [[ "$value" == \'*\' && "$value" == *\' ]]; then
            value="${value:1:${#value}-2}"
        fi
        if [[ -z "${!key+x}" ]]; then
            printf -v "$key" '%s' "$value"
            export "$key"
        fi
    done < "$file"
}

CONFIG_ENV_DIR="$(cd "$(dirname "$CONFIG_ENV_FILE")" 2>/dev/null && pwd)" || {
    printf 'Environment directory not found\n' >&2; exit 1;
}
CONFIG_ENV_FILE="$CONFIG_ENV_DIR/$(basename "$CONFIG_ENV_FILE")"
if [[ -n "${APP_ENV_FILE:-}" && ! -f "$CONFIG_ENV_FILE" ]]; then
    printf 'Explicit environment file not found: %s\n' "$CONFIG_ENV_FILE" >&2; exit 1
fi
load_environment_file "$CONFIG_ENV_FILE"
export APP_ENV
if [[ -f "$CONFIG_ENV_FILE" ]]; then export APP_ENV_FILE="$CONFIG_ENV_FILE"; fi
local_stack_default() {
    if [[ "$APP_ENV" == local ]]; then printf '%s' "$1"; fi
    return 0
}
SERVER_PORT="${SERVER_PORT:-$(local_stack_default 19080)}"
ADMIN_WEB_PORT="${ADMIN_WEB_PORT:-$(local_stack_default 15173)}"
ADMIN_WEB_HOST="${ADMIN_WEB_HOST:-127.0.0.1}"
if [[ "$APP_ENV" == local ]]; then SERVER_ADDRESS="${SERVER_ADDRESS:-127.0.0.1}"; export SERVER_ADDRESS; fi
export SERVER_PORT ADMIN_WEB_PORT ADMIN_WEB_HOST

validate_port() {
    local key="$1" value="${!1}"
    if [[ ! "$value" =~ ^[0-9]+$ || ${#value} -gt 5 ]] || (( 10#$value < 1 || 10#$value > 65535 )); then
        printf 'Invalid %s: expected port 1..65535\n' "$key" >&2
        exit 1
    fi
    printf -v "$key" '%d' "$((10#$value))"
    export "$key"
}

require_free_port() {
    local port="$1"
    command -v lsof >/dev/null 2>&1 || { printf 'lsof is required for port checks\n' >&2; exit 1; }
    if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
        printf 'Port %s is already in use by another process\n' "$port" >&2
        exit 1
    fi
}
