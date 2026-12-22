#!/usr/bin/env bash
set -Eeuo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
START_SCRIPT="$REPO_ROOT/scripts/start-admin-web.sh"
TMP_DIR="$(mktemp -d)"
MOCK_BIN="$TMP_DIR/bin"
trap 'rm -rf "$TMP_DIR"' EXIT

mkdir -p "$MOCK_BIN"
CONFIG_FILE="$TMP_DIR/config.env"
: > "$CONFIG_FILE"
export APP_ENV_FILE="$CONFIG_FILE"
cat > "$MOCK_BIN/lsof" <<'EOF'
#!/usr/bin/env bash
exit 1
EOF
chmod +x "$MOCK_BIN/lsof"
cat > "$MOCK_BIN/corepack" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

printf '%s\n' "$*" >> "$COMMAND_LOG"

case "$1 $2" in
    'pnpm install'|'pnpm start') exit 0 ;;
    *) exit 1 ;;
esac
EOF
chmod +x "$MOCK_BIN/corepack"

assert_contains() {
    grep -Fx -- "$1" "$2" >/dev/null || {
        printf 'expected command not found: %s\n' "$1" >&2
        exit 1
    }
}

assert_not_contains() {
    if grep -F -- "$1" "$2" >/dev/null; then
        printf 'unexpected command found: %s\n' "$1" >&2
        exit 1
    fi
}

default_log="$TMP_DIR/default.log"
PATH="$MOCK_BIN:$PATH" COMMAND_LOG="$default_log" "$START_SCRIPT"
assert_contains 'pnpm install --frozen-lockfile' "$default_log"
assert_contains 'pnpm start' "$default_log"

skip_log="$TMP_DIR/skip.log"
PATH="$MOCK_BIN:$PATH" COMMAND_LOG="$skip_log" SKIP_INSTALL=1 "$START_SCRIPT"
assert_not_contains 'pnpm install' "$skip_log"
assert_contains 'pnpm start' "$skip_log"
