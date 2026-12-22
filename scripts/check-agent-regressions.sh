#!/usr/bin/env bash
set -Eeuo pipefail

AGENT_CHECK_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$AGENT_CHECK_ROOT"

if [[ -x /usr/libexec/java_home ]]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 21)"
    export JAVA_HOME
fi

command -v mvn >/dev/null || { printf 'Maven is required.\n' >&2; exit 1; }
command -v python3 >/dev/null || { printf 'Python 3 is required.\n' >&2; exit 1; }
# shellcheck source=lib/admin-web-pnpm.sh
source "$AGENT_CHECK_ROOT/scripts/lib/admin-web-pnpm.sh"
resolve_pnpm
# These tests verify PostgreSQL constraints and app assembly; a skipped container suite is not a passing gate.
docker info >/dev/null 2>&1 || { printf 'Docker is required for Agent PostgreSQL regressions.\n' >&2; exit 1; }

AGENT_CHECK_MARKER="$(mktemp)"
trap 'rm -f "$AGENT_CHECK_MARKER"' EXIT
AGENT_CHECK_TESTS='**/agent/**/*Test,CurrentPlatformSchemaPostgresTest,AgentRuntimeApplicationContextTest'

printf '[agent] Running deterministic backend and PostgreSQL regressions\n'
mvn -f backend/pom.xml -pl saasforge-app -am \
    "-Dtest=$AGENT_CHECK_TESTS" -Dsurefire.failIfNoSpecifiedTests=false test

python3 scripts/check_im_agent_reports.py --root "$AGENT_CHECK_ROOT" --since-marker "$AGENT_CHECK_MARKER" --scope agent

printf '[agent] Running console interaction and API regressions\n'
(
    cd admin-web
    "${PNPM_CMD[@]}" exec vitest run \
        --config "$AGENT_CHECK_ROOT/packages/platform-console/vitest.config.ts" --threads false \
        src/features/agent-console src/features/agent-studio src/pages/agent-console src/pages/agent-studio \
        src/shared/api/agent src/shared/api/sessionRecoveryStorage.test.ts
    printf '[agent] Checking console types\n'
    "${PNPM_CMD[@]}" typecheck
)
git diff --check
printf '[agent] Regression gate passed\n'
