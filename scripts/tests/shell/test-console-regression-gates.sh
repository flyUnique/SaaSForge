#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
MOCK_BIN="$(mktemp -d)"
trap 'rm -rf "$MOCK_BIN"' EXIT
export PATH="$MOCK_BIN:$PATH" COMMAND_LOG="$MOCK_BIN/commands" ADMIN_DIR="$ROOT/admin-web"
export TMPDIR="$MOCK_BIN/temp files"
mkdir "$TMPDIR"

# Exercise the checked-in gates without starting Docker, Maven or package installation.
cat > "$MOCK_BIN/runner" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail
case "${0##*/}" in
    java) echo 'openjdk version "21.0.1"' >&2 ;;
    node)
        [[ "$1" == scripts/workflow-http-browser.mjs && "$3" == "$TMPDIR"/saasforge-workflow.* ]] || exit 1
        printf '%s\n' "$2" >> "$COMMAND_LOG"
        if [[ "$2" == --verify ]]; then
            [[ -s "$3/fixture" && ! -e "$3/fixture.done" && "$BROWSER_CASE" != rejected ]] || exit 1
        fi
        ;;
    mvn)
        [[ -n "${BROWSER_CASE:-}" ]] || exit 0
        [[ "$4" == -Dsaasforge.workflow.http.browser=* ]] || exit 1
        ready="${4#*=}"
        [[ "$ready" == "$TMPDIR"/saasforge-workflow.*/fixture ]] || exit 1
        shift 4
        printf '%s\n' "$*" >> "$COMMAND_LOG"
        [[ "$BROWSER_CASE" != missing ]] || exit 0
        printf '{}' > "$ready"
        for ((i=0; i<60; i++)); do
            if [[ -e "$ready.done" ]]; then
                echo completed >> "$COMMAND_LOG"
                [[ "$BROWSER_CASE" != junit-failed ]] || exit 1
                exit 0
            fi
            sleep 0.1
        done
        exit 1
        ;;
    corepack)
        [[ "$PWD" == "$ADMIN_DIR" && "$1" == pnpm ]] || exit 1
        shift
        printf '%s\n' "$*" >> "$COMMAND_LOG"
        ;;
    pnpm) echo 'Expected Corepack from the admin-web package directory' >&2; exit 1 ;;
esac
EOF
chmod +x "$MOCK_BIN/runner"
for tool in java mvn docker python3 corepack pnpm git node; do
    ln -s runner "$MOCK_BIN/$tool"
done

for target in agent im-agent; do
    : > "$COMMAND_LOG"
    bash "$ROOT/scripts/check-$target-regressions.sh"
    grep -E '^exec vitest run .*platform-console/vitest.config.ts .*src/shared/api/agent( |$)' "$COMMAND_LOG" >/dev/null
    grep -Fxq 'typecheck' "$COMMAND_LOG"
done
grep -Fxq 'test admin-web/src/app/router/platformConsolePackage.test.tsx admin-web/src/features/menu/platformMenu.test.ts' "$COMMAND_LOG"
grep -Fxq 'build' "$COMMAND_LOG"
export BROWSER_CASE=ok
bash "$ROOT/scripts/check-im-agent-regressions.sh" --full-backend
grep -Fxq 'clean test' "$COMMAND_LOG"
grep -Fxq 'completed' "$COMMAND_LOG"
for BROWSER_CASE in ok missing rejected junit-failed; do
    : > "$COMMAND_LOG"
    result=0
    bash "$ROOT/scripts/check-workflow-http-browser.sh" || result=$?
    grep -q 'WorkflowHttpApplicationPostgresTest#servesAnIsolatedBackendForRoleGatedBrowserAcceptance' "$COMMAND_LOG"
    [[ -z "$(ls -A "$TMPDIR")" ]]
    if [[ "$BROWSER_CASE" == ok ]]; then
        [[ "$result" == 0 ]]
    else
        [[ "$result" != 0 ]]
    fi
    if [[ "$BROWSER_CASE" == missing || "$BROWSER_CASE" == rejected ]]; then
        ! grep -Fxq 'completed' "$COMMAND_LOG" || exit 1
    else
        grep -Fxq 'completed' "$COMMAND_LOG"
    fi
done
echo 'Console regression gates passed.'
