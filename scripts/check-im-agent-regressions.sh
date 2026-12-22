#!/usr/bin/env bash
set -Eeuo pipefail

IM_CHECK_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$IM_CHECK_ROOT"
[[ $# -le 1 && ( $# -eq 0 || "$1" == '--full-backend' ) ]] || { printf 'Usage: %s [--full-backend]\n' "$0" >&2; exit 2; }
if [[ -x /usr/libexec/java_home ]]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 21)"
    export JAVA_HOME
fi
# shellcheck source=lib/admin-web-pnpm.sh
source "$IM_CHECK_ROOT/scripts/lib/admin-web-pnpm.sh"
resolve_pnpm
for dependency in java mvn docker python3; do
    command -v "$dependency" >/dev/null || { printf '%s is required.\n' "$dependency" >&2; exit 1; }
done
IM_JAVA_VERSION="$(java -version 2>&1)"
[[ "$IM_JAVA_VERSION" == *'version "21.'* ]] || { printf 'Java 21 is required.\n' >&2; exit 1; }
docker info >/dev/null 2>&1 || { printf 'Docker is required; skipped PostgreSQL tests are not acceptance.\n' >&2; exit 1; }
IM_CHECK_MARKER="$(mktemp)"
trap 'rm -f "$IM_CHECK_MARKER"' EXIT
printf '[im-agent] Running real PostgreSQL, runtime and external-protocol regressions\n'
if [[ "${1:-}" == '--full-backend' ]]; then
    bash "$IM_CHECK_ROOT/scripts/check-workflow-http-browser.sh" --full-backend
else
    mvn -f backend/pom.xml -pl saasforge-app -am \
        '-Dtest=**/im/**/*Test,**/agent/**/*Test,**/ai/**/*Test,**/asynctask/**/*Test,**/scheduledtask/**/*Test,**/mcp/**/*Test,*Evaluation*Test,*Im*MigrationTest,CurrentPlatformSchemaPostgresTest,ExternalAgentServicesSchemaPostgresTest,BiApplicationContextSmokeTest,FileParsingCapabilityContextSmokeTest,FileAppScopeAuditTest,FileScopedAudit*Test' \
        -Dsurefire.failIfNoSpecifiedTests=false test
fi
python3 "$IM_CHECK_ROOT/scripts/check_im_agent_reports.py" --root "$IM_CHECK_ROOT" --since-marker "$IM_CHECK_MARKER"
printf '[im-agent] Running platform UI, typed APIs and shared auth/stream regressions\n'
(
    cd admin-web
    "${PNPM_CMD[@]}" exec vitest run --config "$IM_CHECK_ROOT/packages/platform-console/vitest.config.ts" --threads false \
        src/features/agent-console src/features/agent-studio src/features/agent-workspace src/features/im-console \
        src/pages/agent-console src/pages/agent-studio src/pages/im-console \
        src/shared/api/agent src/shared/api/im src/entities/agent-studio src/entities/im \
        src/shared/api/sessionRecoveryStorage.test.ts src/shared/api/httpClient.test.ts src/shared/api/httpStream.test.ts \
        src/shared/api/fileApi.test.ts src/shared/api/authSessionStorage.test.ts src/routePermissions.test.ts
    "${PNPM_CMD[@]}" test admin-web/src/app/router/platformConsolePackage.test.tsx admin-web/src/features/menu/platformMenu.test.ts
    "${PNPM_CMD[@]}" typecheck
    "${PNPM_CMD[@]}" build
)
git diff --check
printf '[im-agent] Regression gate passed. Live credentials, vendor quality and IM browser interaction require separate checks.\n'
