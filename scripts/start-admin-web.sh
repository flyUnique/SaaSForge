#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
APP_DIR="$REPO_ROOT/admin-web"
# shellcheck source=lib/local-stack-env.sh
source "$SCRIPT_DIR/lib/local-stack-env.sh"
# shellcheck source=lib/admin-web-pnpm.sh
source "$SCRIPT_DIR/lib/admin-web-pnpm.sh"

log() {
    printf '[admin-web] %s\n' "$*"
}

fail() {
    printf '[admin-web] ERROR: %s\n' "$*" >&2
    exit 1
}

ensure_dependencies() {
    if [[ "${SKIP_INSTALL:-0}" == "1" ]]; then
        log "SKIP_INSTALL=1; skipping dependency sync"
        return
    fi

    log "synchronizing dependencies from pnpm-lock.yaml"
    "${PNPM_CMD[@]}" install --frozen-lockfile
}

main() {
    [[ -d "$APP_DIR" ]] || fail "admin-web app directory not found: $APP_DIR"

    validate_port SERVER_PORT
    validate_port ADMIN_WEB_PORT
    require_free_port "$ADMIN_WEB_PORT"

    local -a PNPM_CMD
    resolve_pnpm

    cd "$APP_DIR"
    ensure_dependencies

    log "starting Vite dev server at http://${ADMIN_WEB_HOST}:${ADMIN_WEB_PORT}/ (backend port ${SERVER_PORT})"
    exec "${PNPM_CMD[@]}" start
}

main "$@"
