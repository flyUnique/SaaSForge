#!/usr/bin/env bash
set -Eeuo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
TEST_ROOT="$(mktemp -d)"
trap 'rm -rf "$TEST_ROOT"' EXIT
mkdir -p "$TEST_ROOT/scripts" "$TEST_ROOT/bin" "$TEST_ROOT/backend/saasforge-app/target" "$TEST_ROOT/admin-web"
cp "$REPO_ROOT/scripts/"*.sh "$TEST_ROOT/scripts/"
[[ ! -d "$REPO_ROOT/scripts/lib" ]] || cp -R "$REPO_ROOT/scripts/lib" "$TEST_ROOT/scripts/"
: > "$TEST_ROOT/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"
: > "$TEST_ROOT/docker-compose.local.yml"
: > "$TEST_ROOT/config.env"
mkdir -p "$TEST_ROOT/packages/platform-console/src/iam"
printf '{"fixture":"shared-menu-catalog"}\n' > "$TEST_ROOT/packages/platform-console/src/iam/console-menus.json"
mkdir -p "$TEST_ROOT/functions/sandbox-runtime/src/saasforge_sandbox_runtime"
printf '# runtime guard fixture\n' > "$TEST_ROOT/functions/sandbox-runtime/runtime_guard.py"
printf '# runtime launcher fixture\n' > "$TEST_ROOT/functions/sandbox-runtime/src/saasforge_sandbox_runtime/launcher.py"
cat > "$TEST_ROOT/bin/docker" <<'MOCK'
#!/usr/bin/env bash
printf 'docker %s project=%s db=%s container=%s\n' "$*" "${COMPOSE_PROJECT_NAME:-}" "${DB_PORT:-}" "${POSTGRES_CONTAINER:-}" >> "$COMMAND_LOG"
if [[ "$1 $2" == 'image inspect' ]]; then
    printf '[{"Config":{"Volumes":null},"RootFS":{"Layers":[]}}]\n'
    exit 0
fi
if [[ "$1" == inspect ]]; then
    [[ -n "${CONTAINER_STATE:-}" && "${@: -1}" == saasforge-postgres ]] || exit 1
    printf '%s\n' "$CONTAINER_STATE"
elif [[ "$1" == port ]]; then
    printf '%s\n' "${CONTAINER_BINDING:-}"
fi
exit 0
MOCK
cat > "$TEST_ROOT/bin/lsof" <<'MOCK'
#!/usr/bin/env bash
[[ -n "${CONFLICT_PORT:-}" && "$*" == *"iTCP:$CONFLICT_PORT"* ]] && { printf '777\n'; exit 0; }
exit 1
MOCK
cat > "$TEST_ROOT/bin/launchctl" <<'MOCK'
#!/usr/bin/env bash
printf 'launchctl %s\n' "$*" >> "$COMMAND_LOG"
if [[ "$1" == kickstart ]]; then
    printf '%s\n' "$PPID" > "$PID_FILE"
    printf '%s\n' "$PPID" > "$TEST_ROOT/owned.pid"
fi
if [[ "$1" == print ]]; then
    [[ -n "${LAUNCH_OWNER:-}" ]] || exit 1
    printf 'program = %s\n' "$LAUNCH_OWNER"
fi
MOCK
cat > "$TEST_ROOT/bin/curl" <<'MOCK'
#!/usr/bin/env bash
if [[ "$*" == *"/actuator/health"* ]]; then
    if [[ -n "${HEALTH_PROBE_DELAY:-}" ]]; then
        probe_count=0
        [[ ! -f "$TEST_ROOT/health-probes" ]] || read -r probe_count < "$TEST_ROOT/health-probes"
        probe_count=$((probe_count + 1))
        printf '%s\n' "$probe_count" > "$TEST_ROOT/health-probes"
        if (( probe_count <= HEALTH_PROBE_DELAY )); then printf '{"status":"DOWN"}'; exit 0; fi
    fi
    printf '{"status":"%s"}' "${HEALTH_STATUS:-UP}"
else
    printf '%s' "${PROBE_STATUS:-401}"
fi
MOCK
cat > "$TEST_ROOT/bin/corepack" <<'MOCK'
#!/usr/bin/env bash
printf 'frontend port=%s backend=%s host=%s file=%s cmd=%s\n' "${ADMIN_WEB_PORT:-}" "${SERVER_PORT:-}" "${ADMIN_WEB_HOST:-}" "${APP_ENV_FILE:-}" "$*" >> "$COMMAND_LOG"
MOCK
cat > "$TEST_ROOT/bin/ps" <<'MOCK'
#!/usr/bin/env bash
if [[ "$2" == "${OWNED_PID:-}" || ( -f "$TEST_ROOT/owned.pid" && "$2" == "$(cat "$TEST_ROOT/owned.pid")" ) ]]; then
    printf 'java -Dsaasforge.runtime.owner=%s:local -jar %s/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar\n' "$TEST_ROOT" "$TEST_ROOT"
else
    /bin/ps "$@"
fi
MOCK
cat > "$TEST_ROOT/bin/sleep" <<'MOCK'
#!/usr/bin/env bash
exit 0
MOCK
chmod +x "$TEST_ROOT/bin/"*
run() {
    env -i PATH="$TEST_ROOT/bin:$PATH" HOME="$TEST_ROOT" COMMAND_LOG="$TEST_ROOT/commands" TEST_ROOT="$TEST_ROOT" \
        APP_ENV_FILE="$TEST_ROOT/config.env" LOG_FILE="$TEST_ROOT/backend.log" \
        PID_FILE="$TEST_ROOT/backend.pid" ENV_FILE="$TEST_ROOT/backend.env" \
        START_MODE=launchctl SKIP_BUILD=1 SKIP_INSTALL=1 "$@"
}
contains() { grep -F -- "$1" "$2" >/dev/null || { printf 'Missing: %s\n' "$1" >&2; cat "$2" >&2; exit 1; }; }
reject() {
    : > "$TEST_ROOT/commands"
    if run "$@" > "$TEST_ROOT/output" 2>&1; then cat "$TEST_ROOT/output" >&2; printf 'Expected failure\n' >&2; exit 1; fi
    if grep -E 'docker .*up|launchctl (bootout|bootstrap)|frontend port=' "$TEST_ROOT/commands" >/dev/null; then
        printf 'Mutation occurred before refusal\n' >&2; cat "$TEST_ROOT/commands" >&2; exit 1
    fi
}
: > "$TEST_ROOT/commands"
run bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output"
contains 'project=saasforge-local db=15432 container=saasforge-postgres' "$TEST_ROOT/commands"
contains 'exec -T postgres pg_isready -h 127.0.0.1 -U saasforge -d saasforge' "$TEST_ROOT/commands"
contains '/com.saasforge.local-backend' "$TEST_ROOT/commands"
contains 'export SERVER_PORT=19080' "$TEST_ROOT/backend.env"
contains "export SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS=''" "$TEST_ROOT/backend.env"
run bash "$TEST_ROOT/scripts/start-admin-web.sh"
contains 'frontend port=15173 backend=19080 host=127.0.0.1' "$TEST_ROOT/commands"
printf 'SERVER_PORT=19180\nADMIN_WEB_PORT=15273\nDB_PORT=15532\n' > "$TEST_ROOT/config.env"
: > "$TEST_ROOT/commands"
run bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output"
contains 'export SERVER_PORT=19180' "$TEST_ROOT/backend.env"
run bash "$TEST_ROOT/scripts/start-admin-web.sh"
contains 'frontend port=15273 backend=19180' "$TEST_ROOT/commands"
run SERVER_PORT=19280 ADMIN_WEB_PORT=15373 bash "$TEST_ROOT/scripts/start-admin-web.sh"
contains 'frontend port=15373 backend=19280' "$TEST_ROOT/commands"
reject CONFLICT_PORT=19180 bash "$TEST_ROOT/scripts/local-test-service.sh" start
contains '19180' "$TEST_ROOT/output"
reject CONTAINER_STATE='other-project|postgres|true' bash "$TEST_ROOT/scripts/local-test-service.sh" deps
reject CONTAINER_STATE='other-project|postgres|true' bash "$TEST_ROOT/scripts/local-test-service.sh" deps-stop
# A matching project/service with the exact port mapping can be reused.
: > "$TEST_ROOT/commands"
run CONFLICT_PORT=15532 CONTAINER_STATE='saasforge-local|postgres|true' CONTAINER_BINDING='127.0.0.1:15532' DB_NAME=saasforge_alternate bash "$TEST_ROOT/scripts/local-test-service.sh" deps > "$TEST_ROOT/output"
contains 'up -d --no-recreate postgres redis minio' "$TEST_ROOT/commands"
contains 'exec -T postgres pg_isready -h 127.0.0.1 -U saasforge -d saasforge_alternate' "$TEST_ROOT/commands"
reject CONFLICT_PORT=15532 bash "$TEST_ROOT/scripts/local-test-service.sh" deps
reject CONFLICT_PORT=15273 bash "$TEST_ROOT/scripts/start-admin-web.sh"
reject MESSAGING_ENABLED=true MQ_BROKER=rocketmq ROCKETMQ_BROKER_FAST_PORT=30908 bash "$TEST_ROOT/scripts/local-test-service.sh" deps
reject SERVER_PORT=invalid bash "$TEST_ROOT/scripts/local-test-service.sh" start
reject LAUNCH_OWNER=/another/repo/scripts/local-test-service.sh bash "$TEST_ROOT/scripts/local-test-service.sh" start
# Repeated start recognizes a managed live process without restarting dependencies.
printf '%s\n' "$$" > "$TEST_ROOT/backend.pid"
: > "$TEST_ROOT/commands"
run OWNED_PID="$$" bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output"
contains 'already running' "$TEST_ROOT/output"
! grep -F 'up -d' "$TEST_ROOT/commands" >/dev/null
# A live foreign PID must survive stop; $$ is the test harness itself.
printf '%s\n' "$$" > "$TEST_ROOT/backend.pid"
: > "$TEST_ROOT/commands"
run bash "$TEST_ROOT/scripts/local-test-service.sh" stop > "$TEST_ROOT/output"
kill -0 "$$"
[[ ! -f "$TEST_ROOT/backend.pid" ]]
printf '99999999\n' > "$TEST_ROOT/backend.pid"
run bash "$TEST_ROOT/scripts/local-test-service.sh" stop > "$TEST_ROOT/output"
[[ ! -f "$TEST_ROOT/backend.pid" ]]
if run PROBE_STATUS=500 bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output" 2>&1; then exit 1; fi
contains 'did not become ready' "$TEST_ROOT/output"
if run HEALTH_STATUS=DOWN bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output" 2>&1; then
    printf 'Expected health DOWN refusal\n' >&2; exit 1
fi
contains 'did not become ready' "$TEST_ROOT/output"
cat > "$TEST_ROOT/bin/mvn" <<'MOCK'
#!/usr/bin/env bash
printf 'maven cwd=%s\n' "$PWD" >> "$COMMAND_LOG"
if ! cmp "$TEST_ROOT/packages/platform-console/src/iam/console-menus.json" "$PWD/../packages/platform-console/src/iam/console-menus.json"; then
    printf 'Shared menu catalog missing from isolated build\n' >&2
    exit 1
fi
for helper in runtime_guard.py src/saasforge_sandbox_runtime/launcher.py; do
    cmp "$TEST_ROOT/functions/sandbox-runtime/$helper" "$PWD/../functions/sandbox-runtime/$helper" || exit 1
done
if [[ -f "$PWD/saasforge-app/target/classes/Corrupt.class" ]]; then
    printf 'maven saw editor output\n' >> "$COMMAND_LOG"
fi
mkdir -p "$PWD/saasforge-app/target"
printf 'isolated build\n' > "$PWD/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"
MOCK
chmod +x "$TEST_ROOT/bin/mvn"
mkdir -p "$TEST_ROOT/backend/saasforge-app/target/classes"
printf 'Unresolved compilation problem\n' > "$TEST_ROOT/backend/saasforge-app/target/classes/Corrupt.class"
rm -f "$TEST_ROOT/backend.pid" "$TEST_ROOT/owned.pid"
: > "$TEST_ROOT/commands"
run SKIP_BUILD=0 HEALTH_PROBE_DELAY=200 bash "$TEST_ROOT/scripts/local-test-service.sh" start > "$TEST_ROOT/output"
contains 'isolated build' "$TEST_ROOT/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"
contains 'Backend is ready' "$TEST_ROOT/output"
if grep -F "maven cwd=$TEST_ROOT/backend" "$TEST_ROOT/commands" >/dev/null || \
        grep -F 'maven saw editor output' "$TEST_ROOT/commands" >/dev/null; then
    printf 'Maven built from editor-managed output\n' >&2
    cat "$TEST_ROOT/commands" >&2
    exit 1
fi
printf 'PASS: isolated defaults and build, env precedence, conflicts before mutation, foreign launch/PID, stale PID, 500 refusal\n'
