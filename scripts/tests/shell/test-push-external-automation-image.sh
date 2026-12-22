#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
SCRIPT_UNDER_TEST="${SCRIPT_UNDER_TEST:-$REPO_ROOT/scripts/push-external-automation-image.sh}"

TMP_DIR="$(mktemp -d)"
DOCKER_STUB_LOG="$TMP_DIR/docker.log"
STDOUT_LOG="$TMP_DIR/stdout.log"
STDERR_LOG="$TMP_DIR/stderr.log"
export DOCKER_STUB_LOG

cleanup() {
    rm -rf "$TMP_DIR"
}
trap cleanup EXIT

cat >"$TMP_DIR/docker" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >>"${DOCKER_STUB_LOG:?}"

case "${1:-}" in
    info)
        exit 0
        ;;
    buildx)
        case "${2:-}" in
            version|build)
                exit 0
                ;;
        esac
        ;;
esac

printf 'unexpected docker call: %s\n' "$*" >&2
exit 1
EOF

cat >"$TMP_DIR/date" <<'EOF'
#!/usr/bin/env bash
if [[ "${1:-}" == "+%Y%m%d-%H%M%S" ]]; then
    printf '20990102-030405\n'
    exit 0
fi
exec /bin/date "$@"
EOF

chmod +x "$TMP_DIR/docker" "$TMP_DIR/date"
export PATH="$TMP_DIR:$PATH"

fail() {
    printf 'FAIL: %s\n' "$*" >&2
    printf '\n--- docker log ---\n' >&2
    [[ -f "$DOCKER_STUB_LOG" ]] && cat "$DOCKER_STUB_LOG" >&2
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
    : >"$DOCKER_STUB_LOG"
    (
        unset BASE_IMAGE BASE_TAG BASE_LATEST_TAG
        REGISTRY="registry.example.com/team" \
            BASE_IMAGE_NAME="external-automation-base" \
            APP_IMAGE_NAME="external-automation" \
            PLATFORM="linux/amd64" \
            bash "$SCRIPT_UNDER_TEST" "$@"
    ) >"$STDOUT_LOG" 2>"$STDERR_LOG"
}

run_script_with_base_tag() {
    : >"$DOCKER_STUB_LOG"
    (
        unset BASE_IMAGE BASE_LATEST_TAG
        REGISTRY="registry.example.com/team" \
            BASE_IMAGE_NAME="external-automation-base" \
            APP_IMAGE_NAME="external-automation" \
            PLATFORM="linux/amd64" \
            BASE_TAG="pinned-base" \
            bash "$SCRIPT_UNDER_TEST" "$@"
    ) >"$STDOUT_LOG" 2>"$STDERR_LOG"
}

run_script app
assert_contains "$DOCKER_STUB_LOG" "--build-arg BASE_IMAGE=registry.example.com/team/external-automation-base:latest"
assert_contains "$STDOUT_LOG" "registry.example.com/team/external-automation:20990102-030405"

run_script base release-20260714
assert_contains "$DOCKER_STUB_LOG" "-t registry.example.com/team/external-automation-base:release-20260714"
assert_contains "$DOCKER_STUB_LOG" "-t registry.example.com/team/external-automation-base:latest"
assert_contains "$STDOUT_LOG" "registry.example.com/team/external-automation-base:release-20260714"
assert_contains "$STDOUT_LOG" "registry.example.com/team/external-automation-base:latest"

run_script_with_base_tag app app-20260714
assert_contains "$DOCKER_STUB_LOG" "--build-arg BASE_IMAGE=registry.example.com/team/external-automation-base:pinned-base"
assert_not_contains "$DOCKER_STUB_LOG" "--build-arg BASE_IMAGE=registry.example.com/team/external-automation-base:latest"

run_script all paired-20260714
assert_contains "$DOCKER_STUB_LOG" "-t registry.example.com/team/external-automation-base:paired-20260714"
assert_contains "$DOCKER_STUB_LOG" "-t registry.example.com/team/external-automation-base:latest"
assert_contains "$DOCKER_STUB_LOG" "--build-arg BASE_IMAGE=registry.example.com/team/external-automation-base:paired-20260714"

printf 'push-external-automation-image tests passed\n'
