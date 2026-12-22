#!/usr/bin/env bash
set -Eeuo pipefail

SOURCE_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
TMP_DIR="$(mktemp -d)"
REPO_ROOT="$TMP_DIR/repo"
mkdir -p "$REPO_ROOT/scripts" "$REPO_ROOT/backend/saasforge-app/target"
mkdir -p "$REPO_ROOT/packages/platform-console/src/iam"
cp "$SOURCE_ROOT/packages/platform-console/src/iam/console-menus.json" "$REPO_ROOT/packages/platform-console/src/iam/console-menus.json"
mkdir -p "$REPO_ROOT/functions"
ln -s "$SOURCE_ROOT/functions/sandbox-runtime" "$REPO_ROOT/functions/sandbox-runtime"
cp "$SOURCE_ROOT/scripts/local-test-service.sh" "$REPO_ROOT/scripts/"
cp -R "$SOURCE_ROOT/scripts/lib" "$REPO_ROOT/scripts/"
cp "$SOURCE_ROOT/docker-compose.local.yml" "$REPO_ROOT/"
START_SCRIPT="$REPO_ROOT/scripts/local-test-service.sh"
MOCK_BIN="$TMP_DIR/bin"
COMMAND_LOG="$TMP_DIR/commands.log"
HOME_DIR="$TMP_DIR/home"
ENV_FILE="$TMP_DIR/backend.env"
LOG_FILE="$TMP_DIR/backend.log"
PID_FILE="$TMP_DIR/backend.pid"
CONFIG_ENV_FILE="$TMP_DIR/.env.local"
JAR_FILE="$REPO_ROOT/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"
trap 'rm -rf "$TMP_DIR"' EXIT
mkdir -p "$MOCK_BIN" "$HOME_DIR"
: > "$JAR_FILE"

cat > "$CONFIG_ENV_FILE" <<'EOF'
SCHEDULED_TASK_DEFAULT_SCHEDULER_TYPE=XXL_JOB
EXTERNAL_AUTOMATION_ENABLED=false
EOF

cat > "$MOCK_BIN/docker" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

printf 'docker %s\n' "$*" >> "$COMMAND_LOG"
printf 'rocket-opts broker=[%s] namesrv=[%s] tools=[%s]\n' "${ROCKETMQ_BROKER_JAVA_OPTS:-}" "${ROCKETMQ_NAMESRV_JAVA_OPTS:-}" "${ROCKETMQ_TOOLS_JAVA_OPTS:-}" >> "$COMMAND_LOG"

if [[ "${1:-} ${2:-}" == 'image inspect' ]]; then
    printf '[{"Config":{"Volumes":null},"RootFS":{"Layers":[]}}]\n'
    exit 0
fi

if [[ "${1:-}" == "info" ]]; then
    exit 0
fi

if [[ "${1:-}" == "compose" && "${2:-}" == "version" ]]; then
    exit 0
fi

if [[ "${1:-}" == "compose" ]]; then
    shift
    if [[ "${1:-}" == "-f" ]]; then
        shift 2
    fi
    case "${1:-}" in
        up|stop|exec|ps)
            if [[ "$*" == *'--check-ready'* && -n "${ROCKETMQ_PROBE_ERROR_FIXTURE:-}" ]]; then
                cat "$ROCKETMQ_PROBE_ERROR_FIXTURE"
                exit 1
            fi
            exit 0
            ;;
    esac
fi

exit 1
EOF

cat > "$MOCK_BIN/curl" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

printf 'curl %s\n' "$*" >> "$COMMAND_LOG"

if [[ "$*" == *"/actuator/health"* ]]; then printf '{"status":"UP"}'; exit 0; fi
for arg in "$@"; do
    if [[ "$arg" == *"/api/v1/auth/me"* ]]; then
        printf '401'
        exit 0
    fi
done

exit 0
EOF

cat > "$MOCK_BIN/lsof" <<'EOF'
#!/usr/bin/env bash
exit 1
EOF

cat > "$MOCK_BIN/launchctl" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

printf 'launchctl %s\n' "$*" >> "$COMMAND_LOG"

if [[ "$1" == kickstart ]]; then
    printf '%s\n' "$PPID" > "$PID_FILE"
fi
case "${1:-}" in
    print)
        exit 1
        ;;
    bootstrap|bootout)
        exit 0
        ;;
esac

exit 0
EOF

cat > "$MOCK_BIN/mvn" <<'EOF'
#!/usr/bin/env bash
set -Eeuo pipefail

printf 'mvn %s\n' "$*" >> "$COMMAND_LOG"
mkdir -p "$PWD/saasforge-app/target"
printf 'mock jar\n' > "$PWD/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"
EOF

cat > "$MOCK_BIN/ps" <<EOF
#!/usr/bin/env bash
printf 'java -Dsaasforge.runtime.owner=%s:local -jar %s\n' "$REPO_ROOT" "$JAR_FILE"
EOF
chmod +x "$MOCK_BIN/ps"
# Bound retry tests without waiting 120 seconds; no actual process/service sleeps.
printf '#!/bin/sh\nexit 0\n' > "$MOCK_BIN/sleep"
chmod +x "$MOCK_BIN/sleep"

chmod +x "$MOCK_BIN/docker" "$MOCK_BIN/curl" "$MOCK_BIN/lsof" "$MOCK_BIN/launchctl" "$MOCK_BIN/mvn"

run_script() {
    PATH="$MOCK_BIN:$PATH" \
        COMMAND_LOG="$COMMAND_LOG" \
        HOME="$HOME_DIR" \
        APP_ENV_FILE="$CONFIG_ENV_FILE" \
        ENV_FILE="$ENV_FILE" \
        LOG_FILE="$LOG_FILE" \
        PID_FILE="$PID_FILE" \
        START_MODE=launchctl \
        SKIP_BUILD=1 \
        "$START_SCRIPT" "$@"
}

run_script_with_sh() {
    PATH="$MOCK_BIN:$PATH" \
        COMMAND_LOG="$COMMAND_LOG" \
        HOME="$HOME_DIR" \
        APP_ENV_FILE="$CONFIG_ENV_FILE" \
        ENV_FILE="$ENV_FILE" \
        LOG_FILE="$LOG_FILE" \
        PID_FILE="$PID_FILE" \
        START_MODE=launchctl \
        SKIP_BUILD=1 \
        sh "$START_SCRIPT" "$@"
}

run_script_with_build() {
    PATH="$MOCK_BIN:$PATH" \
        COMMAND_LOG="$COMMAND_LOG" \
        HOME="$HOME_DIR" \
        APP_ENV_FILE="$CONFIG_ENV_FILE" \
        ENV_FILE="$ENV_FILE" \
        LOG_FILE="$LOG_FILE" \
        PID_FILE="$PID_FILE" \
        START_MODE=launchctl \
        "$START_SCRIPT" "$@"
}

run_script_without_module_switches() {
    env PATH="$MOCK_BIN:$PATH" \
        COMMAND_LOG="$COMMAND_LOG" \
        HOME="$HOME_DIR" \
        APP_ENV_FILE="$CONFIG_ENV_FILE" \
        ENV_FILE="$ENV_FILE" \
        LOG_FILE="$LOG_FILE" \
        PID_FILE="$PID_FILE" \
        START_MODE=launchctl \
        SKIP_BUILD=1 \
        "$START_SCRIPT" "$@"
}

assert_contains() {
    local expected="$1"
    local file="$2"
    grep -F -- "$expected" "$file" >/dev/null || {
        printf 'expected content not found: %s\n' "$expected" >&2
        printf '%s\n' "--- $file ---" >&2
        if [[ "$file" != "$ENV_FILE" ]]; then cat "$file" >&2; fi
        exit 1
    }
}

assert_not_contains() {
    local unexpected="$1"
    local file="$2"
    if grep -F -- "$unexpected" "$file" >/dev/null; then
        printf 'unexpected content found: %s\n' "$unexpected" >&2
        printf '%s\n' "--- $file ---" >&2
        if [[ "$file" != "$ENV_FILE" ]]; then cat "$file" >&2; fi
        exit 1
    fi
}

: > "$COMMAND_LOG"
SH_OUTPUT="$TMP_DIR/sh-output.txt"
run_script_with_sh env-path > "$SH_OUTPUT"
assert_contains 'environment=local' "$SH_OUTPUT"
assert_contains 'status=' "$SH_OUTPUT"

cat > "$CONFIG_ENV_FILE" <<'EOF'
EXTERNAL_AUTOMATION_ENABLED=false
EOF

: > "$COMMAND_LOG"
rm -f "$ENV_FILE"
run_script_without_module_switches start
assert_contains 'launchctl enable gui/' "$COMMAND_LOG"
assert_contains '/com.saasforge.local-backend' "$COMMAND_LOG"
assert_contains 'launchctl kickstart gui/' "$COMMAND_LOG"

cat > "$CONFIG_ENV_FILE" <<'EOF'
SCHEDULED_TASK_DEFAULT_SCHEDULER_TYPE=XXL_JOB
EXTERNAL_AUTOMATION_ENABLED=false
EOF

: > "$COMMAND_LOG"
run_script deps
assert_contains 'docker compose -f' "$COMMAND_LOG"
assert_contains 'up -d --no-recreate postgres redis minio' "$COMMAND_LOG"
assert_not_contains 'rabbitmq' "$COMMAND_LOG"
assert_not_contains 'kafka' "$COMMAND_LOG"
assert_not_contains 'rocketmq' "$COMMAND_LOG"
assert_not_contains 'xxl-job-admin' "$COMMAND_LOG"
assert_not_contains 'xxl-job-mysql' "$COMMAND_LOG"

: > "$COMMAND_LOG"
MESSAGING_ENABLED=true run_script deps
assert_contains 'up -d --no-recreate postgres redis minio rabbitmq' "$COMMAND_LOG"
assert_contains 'http://localhost:25673/api/health/checks/alarms' "$COMMAND_LOG"

: > "$COMMAND_LOG"
MESSAGING_ENABLED=true MQ_BROKER=kafka run_script deps
assert_contains 'up -d --no-recreate postgres redis minio kafka' "$COMMAND_LOG"
assert_not_contains 'rabbitmq' "$COMMAND_LOG"

: > "$COMMAND_LOG"
MESSAGING_ENABLED=true MQ_BROKER=rocketmq run_script deps
assert_contains 'up -d --no-recreate postgres redis minio rocketmq-namesrv rocketmq-broker' "$COMMAND_LOG"
assert_contains 'rocket-opts broker=[-Xms256m -Xmx512m -Xmn128m -XX:MaxDirectMemorySize=256m] namesrv=[-Xms64m -Xmx128m -Xmn32m] tools=[-Xms32m -Xmx64m]' "$COMMAND_LOG"
assert_contains 'sh /opt/saasforge/rocketmq-admin.sh --check-ready brokerStatus' "$COMMAND_LOG"
assert_contains 'sh /opt/saasforge/rocketmq-admin.sh --check-ready getNamesrvConfig' "$COMMAND_LOG"
ROCKETMQ_FAILURE_OUTPUT="$TMP_DIR/rocketmq-failure-output.txt"
if MESSAGING_ENABLED=true MQ_BROKER=rocketmq ROCKETMQ_PROBE_ERROR_FIXTURE="$SOURCE_ROOT/scripts/tests/shell/fixtures/rocketmq-cluster-error-exit-zero.txt" run_script deps > "$ROCKETMQ_FAILURE_OUTPUT" 2>&1; then
    printf 'Failed RocketMQ probe unexpectedly became ready\n' >&2
    exit 1
fi
assert_contains 'SubCommandException' "$ROCKETMQ_FAILURE_OUTPUT"
assert_contains 'RocketMQ did not become ready' "$ROCKETMQ_FAILURE_OUTPUT"
: > "$COMMAND_LOG"
MESSAGING_ENABLED=true MQ_BROKER=rocketmq ROCKETMQ_BROKER_JAVA_OPTS='-Xms192m -Xmx384m' ROCKETMQ_NAMESRV_JAVA_OPTS='-Xms48m -Xmx96m' ROCKETMQ_TOOLS_JAVA_OPTS='-Xms24m -Xmx48m' run_script deps
assert_contains 'rocket-opts broker=[-Xms192m -Xmx384m] namesrv=[-Xms48m -Xmx96m] tools=[-Xms24m -Xmx48m]' "$COMMAND_LOG"
assert_not_contains 'rabbitmq' "$COMMAND_LOG"

: > "$COMMAND_LOG"
MESSAGING_ENABLED=true run_script deps-stop
assert_contains 'stop rabbitmq minio redis postgres' "$COMMAND_LOG"

: > "$COMMAND_LOG"
MESSAGING_ENABLED=true MQ_BROKER=none run_script deps
assert_contains 'up -d --no-recreate postgres redis minio' "$COMMAND_LOG"
assert_not_contains 'rabbitmq' "$COMMAND_LOG"

: > "$COMMAND_LOG"
SCHEDULED_TASK_XXL_JOB_ENABLED=true run_script deps
assert_not_contains 'xxl-job-admin' "$COMMAND_LOG"

: > "$COMMAND_LOG"
XXL_JOB_ENABLED=true run_script deps
assert_contains 'up -d --no-recreate postgres redis minio xxl-job-mysql xxl-job-admin' "$COMMAND_LOG"
assert_contains 'http://localhost:28080/auth/login' "$COMMAND_LOG"

: > "$COMMAND_LOG"
XXL_JOB_ENABLED=true run_script deps-stop
assert_contains 'stop xxl-job-admin xxl-job-mysql minio redis postgres' "$COMMAND_LOG"

: > "$COMMAND_LOG"
rm -f "$ENV_FILE"
XXL_JOB_ENABLED=true FILE_STORAGE_MINIO_REGION=us-east-1 run_script start
assert_contains 'export FILE_STORAGE_MINIO_REGION=us-east-1' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ENABLED=true' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES=http://localhost:28080' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ADMIN_USERNAME=admin' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ADMIN_PASSWORD=CHANGE_ME_LOCAL_XXL_JOB_ADMIN_PASSWORD' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ADMIN_JOB_GROUP_ID=3' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS=http://host.docker.internal:29999' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT=29999' "$ENV_FILE"
assert_contains "export SPRING_APPLICATION_JSON=''" "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_DEFAULT_SCHEDULER_TYPE=XXL_JOB' "$ENV_FILE"
assert_contains 'export EXTERNAL_AUTOMATION_ENABLED=false' "$ENV_FILE"

: > "$COMMAND_LOG"
rm -f "$ENV_FILE"
MESSAGING_ENABLED=true MESSAGING_CONSUMER_ENABLED=true run_script start
assert_contains 'export MESSAGING_ENABLED=true' "$ENV_FILE"
assert_contains 'export MESSAGING_OUTBOX_ENABLED=true' "$ENV_FILE"
assert_contains 'export MESSAGING_CONSUMER_ENABLED=true' "$ENV_FILE"
assert_not_contains 'export MESSAGING_CONSUMER_WORKER_GROUP=' "$ENV_FILE"
assert_not_contains 'export MESSAGING_NODE_REF=' "$ENV_FILE"
for retired in MESSAGING_CREDENTIAL_ACTIVE_KEY_VERSION SPRING_RABBITMQ_HOST SPRING_RABBITMQ_PASSWORD SPRING_KAFKA_BOOTSTRAP_SERVERS MESSAGING_DEFAULT_PUBLISH_MODE MESSAGING_DOMAIN_EVENT_BROKER MESSAGING_ASYNC_JOB_BROKER MESSAGING_RABBITMQ_CONSUMER_ENABLED; do
    assert_not_contains "export $retired=" "$ENV_FILE"
done

: > "$COMMAND_LOG"
run_script_with_build start
assert_contains 'mvn -pl saasforge-app -am -Dmaven.test.skip=true clean package' "$COMMAND_LOG"
assert_not_contains '-DskipTests' "$COMMAND_LOG"


: > "$COMMAND_LOG"
MESSAGING_ENABLED=true MQ_BROKER=kafka KAFKA_PORT=29192 MESSAGING_CONSUMER_WORKER_GROUP=workers run_script start
assert_contains 'export MESSAGING_CONSUMER_WORKER_GROUP=workers' "$ENV_FILE"
assert_not_contains 'export SPRING_KAFKA_BOOTSTRAP_SERVERS=' "$ENV_FILE"
: > "$COMMAND_LOG"
XXL_JOB_ENABLED=true XXL_JOB_ADMIN_PORT=28180 SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT=30099 ADMIN_WEB_PORT=15273 run_script start
assert_contains 'export SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES=http://localhost:28180' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS=http://host.docker.internal:30099' "$ENV_FILE"
assert_contains 'export SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT=30099' "$ENV_FILE"
assert_contains 'platform-admin-web=http://127.0.0.1:15273' "$ENV_FILE"
AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS= run_script start
assert_contains "export AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS=''" "$ENV_FILE"

NOHUP_FUNCTION="$TMP_DIR/nohup-function.txt"
sed -n '/^start_backend_with_nohup()/,/^}/p' "$START_SCRIPT" > "$NOHUP_FUNCTION"
assert_contains 'write_runtime_env' "$NOHUP_FUNCTION"
assert_contains 'export AUTH_TOKEN_SECRET=' "$ENV_FILE"
assert_contains 'export VERIFICATION_GRANT_SECRET=' "$ENV_FILE"
assert_contains 'export VERIFICATION_CODE_SECRET=' "$ENV_FILE"

WAIT_FUNCTION="$TMP_DIR/wait-function.txt"
sed -n '/^wait_for_backend()/,/^}/p' "$START_SCRIPT" > "$WAIT_FUNCTION"
assert_contains '/api/v1/auth/me' "$WAIT_FUNCTION"
assert_contains '2*|401|403' "$WAIT_FUNCTION"
