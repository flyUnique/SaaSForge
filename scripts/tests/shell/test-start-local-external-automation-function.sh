#!/usr/bin/env bash
set -Eeuo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
SCRIPT_UNDER_TEST="${SCRIPT_UNDER_TEST:-$REPO_ROOT/scripts/external-automation/start-local-function.sh}"

TMP_DIR="$(mktemp -d)"
MOCK_BIN="$TMP_DIR/bin"
COMMAND_LOG="$TMP_DIR/commands.log"
STDOUT_LOG="$TMP_DIR/stdout.log"
STDERR_LOG="$TMP_DIR/stderr.log"
export COMMAND_LOG
PROJECT_RELATIVE_PYTHON=".tmp-start-local-function-python/bin/python"
PROJECT_RELATIVE_PYTHON_ABS="$REPO_ROOT/$PROJECT_RELATIVE_PYTHON"
trap 'rm -rf "$TMP_DIR" "$REPO_ROOT/.tmp-start-local-function-python"' EXIT

mkdir -p "$MOCK_BIN"
cat >"$MOCK_BIN/python3" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

if [[ "${1:-}" == "-c" ]]; then
    printf 'python3 -c %s\n' "${2:-}" >>"$COMMAND_LOG"
    exit 0
fi

{
    printf 'cwd=%s\n' "$PWD"
    printf 'args=%s\n' "$*"
    printf 'env=%s\n' "${EXTERNAL_AUTOMATION_ENV:-}"
    printf 'env_file=%s\n' "${EXTERNAL_AUTOMATION_ENV_FILE:-}"
    printf 'host=%s\n' "${HOST:-}"
    printf 'port=%s\n' "${PORT:-}"
    printf 'log_level=%s\n' "${EXTERNAL_AUTOMATION_LOG_LEVEL:-}"
    printf 'pythonpath=%s\n' "${PYTHONPATH:-}"
    printf '%s\n' '---'
} >>"$COMMAND_LOG"
EOF
chmod +x "$MOCK_BIN/python3"

mkdir -p "$(dirname "$PROJECT_RELATIVE_PYTHON_ABS")"
cat >"$PROJECT_RELATIVE_PYTHON_ABS" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

{
    printf 'cwd=%s\n' "$PWD"
    printf 'args=%s\n' "$*"
    printf 'python=%s\n' "$0"
    printf '%s\n' '---'
} >>"$COMMAND_LOG"
EOF
chmod +x "$PROJECT_RELATIVE_PYTHON_ABS"

fail() {
    printf 'FAIL: %s\n' "$*" >&2
    printf '\n--- commands ---\n' >&2
    [[ -f "$COMMAND_LOG" ]] && cat "$COMMAND_LOG" >&2
    printf '\n--- stdout ---\n' >&2
    [[ -f "$STDOUT_LOG" ]] && cat "$STDOUT_LOG" >&2
    printf '\n--- stderr ---\n' >&2
    [[ -f "$STDERR_LOG" ]] && cat "$STDERR_LOG" >&2
    exit 1
}

assert_contains() {
    local file="$1"
    local expected="$2"
    grep -F -- "$expected" "$file" >/dev/null || fail "expected to find: $expected"
}

assert_not_contains() {
    local file="$1"
    local unexpected="$2"
    if grep -F -- "$unexpected" "$file" >/dev/null; then
        fail "expected not to find: $unexpected"
    fi
}

run_script() {
    : >"$COMMAND_LOG"
    PATH="$MOCK_BIN:$PATH" bash "$SCRIPT_UNDER_TEST" "$@" >"$STDOUT_LOG" 2>"$STDERR_LOG"
}

run_script
assert_contains "$COMMAND_LOG" "cwd=$REPO_ROOT/functions/external-automation"
assert_contains "$COMMAND_LOG" "args=-m saasforge_external_automation"
assert_contains "$COMMAND_LOG" "env=local"
assert_contains "$COMMAND_LOG" "env_file="
assert_contains "$COMMAND_LOG" "pythonpath=$REPO_ROOT/functions/external-automation/src"
entrypoint="$(sed -n 's/^args=-m //p' "$COMMAND_LOG")"
[[ "$entrypoint" == "saasforge_external_automation" ]] || fail "incorrect function module: $entrypoint"
PYTHONPATH="$REPO_ROOT/functions/external-automation/src" python3 -B - "$entrypoint" <<'EOF'
import sys
from importlib.util import find_spec

if find_spec(f"{sys.argv[1]}.__main__") is None:
    raise SystemExit("The function launcher must resolve a Python package entry point.")
EOF
assert_contains "$STDERR_LOG" "Function URL: http://127.0.0.1:9000/invoke"

run_script --env-file "$TMP_DIR/runtime.env" --host 127.0.0.1 --port 9100
assert_contains "$COMMAND_LOG" "env="
assert_contains "$COMMAND_LOG" "env_file=$TMP_DIR/runtime.env"
assert_contains "$COMMAND_LOG" "host=127.0.0.1"
assert_contains "$COMMAND_LOG" "port=9100"
assert_contains "$STDERR_LOG" "Function URL: http://127.0.0.1:9100/invoke"

run_script --debug --debug-port 6789 --debug-host 127.0.0.1 --port 9101
assert_contains "$COMMAND_LOG" "python3 -c import debugpy"
assert_contains "$COMMAND_LOG" "args=-m debugpy --listen 127.0.0.1:6789 -m saasforge_external_automation"
assert_contains "$COMMAND_LOG" "log_level=DEBUG"
assert_contains "$COMMAND_LOG" "port=9101"
assert_contains "$STDERR_LOG" "Debugpy: listening on 127.0.0.1:6789"
assert_not_contains "$COMMAND_LOG" "--wait-for-client"

run_script --debug --debug-wait
assert_contains "$COMMAND_LOG" "args=-m debugpy --listen 127.0.0.1:5678 --wait-for-client -m saasforge_external_automation"

(cd "$REPO_ROOT" && : >"$COMMAND_LOG" && PYTHON="$PROJECT_RELATIVE_PYTHON" PATH="$MOCK_BIN:$PATH" bash "$SCRIPT_UNDER_TEST" >"$STDOUT_LOG" 2>"$STDERR_LOG")
assert_contains "$COMMAND_LOG" "cwd=$REPO_ROOT/functions/external-automation"
assert_contains "$COMMAND_LOG" "python=$PROJECT_RELATIVE_PYTHON_ABS"
assert_contains "$COMMAND_LOG" "args=-m saasforge_external_automation"

printf 'start-local-external-automation-function tests passed\n'
