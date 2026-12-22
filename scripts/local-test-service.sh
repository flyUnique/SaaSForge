#!/usr/bin/env bash
case ":${SHELLOPTS:-}:" in
    *:posix:*)
        exec /usr/bin/env bash "$0" "$@"
        ;;
esac

if [ -z "${BASH_VERSION:-}" ]; then
    exec /usr/bin/env bash "$0" "$@"
fi

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
BACKEND_DIR="$REPO_ROOT/backend"
LOG_DIR="$REPO_ROOT/logs"

COMMAND="${1:-help}"
if [[ "$COMMAND" == "--env" ]]; then
    if [[ $# -lt 3 ]]; then
        printf 'Usage: scripts/local-test-service.sh --env <local|test|prod> <command>\n' >&2
        exit 1
    fi
    APP_ENV="$2"
    COMMAND="$3"
fi

# shellcheck source=lib/local-stack-env.sh
source "$SCRIPT_DIR/lib/local-stack-env.sh"
export APP_ENV
SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-$APP_ENV}"
export SPRING_PROFILES_ACTIVE
FLYWAY_ENABLED="${FLYWAY_ENABLED:-true}"
export FLYWAY_ENABLED
SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS="${SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS:-}"
export SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS
SPRING_APPLICATION_JSON="${SPRING_APPLICATION_JSON:-}"
export SPRING_APPLICATION_JSON

if [[ "$APP_ENV" == "local" ]]; then
    DEFAULT_LOG_FILE="$LOG_DIR/saasforge-backend.log"
    DEFAULT_PID_FILE="$LOG_DIR/saasforge-backend.pid"
    DEFAULT_RUNTIME_ENV_FILE="$LOG_DIR/saasforge-backend.env"
else
    DEFAULT_LOG_FILE="$LOG_DIR/saasforge-backend-${APP_ENV}.log"
    DEFAULT_PID_FILE="$LOG_DIR/saasforge-backend-${APP_ENV}.pid"
    DEFAULT_RUNTIME_ENV_FILE="$LOG_DIR/saasforge-backend-${APP_ENV}.env"
fi
LOG_FILE="${LOG_FILE:-$DEFAULT_LOG_FILE}"
PID_FILE="${PID_FILE:-$DEFAULT_PID_FILE}"
ENV_FILE="${ENV_FILE:-$DEFAULT_RUNTIME_ENV_FILE}"

repo_absolute_path() {
    local path="$1"
    case "$path" in
        /*)
            printf '%s\n' "$path"
            ;;
        *)
            printf '%s/%s\n' "$REPO_ROOT" "$path"
            ;;
    esac
}

LOG_FILE="$(repo_absolute_path "$LOG_FILE")"
PID_FILE="$(repo_absolute_path "$PID_FILE")"
ENV_FILE="$(repo_absolute_path "$ENV_FILE")"
export LOG_FILE PID_FILE ENV_FILE
LAUNCH_LABEL="${LAUNCH_LABEL:-com.saasforge.${APP_ENV}-backend}"
LAUNCH_AGENT_PLIST="${LAUNCH_AGENT_PLIST:-$HOME/Library/LaunchAgents/${LAUNCH_LABEL}.plist}"
START_MODE="${START_MODE:-auto}"
COMPOSE_FILE="${COMPOSE_FILE:-$REPO_ROOT/docker-compose.local.yml}"
COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-saasforge-${APP_ENV}}"
export COMPOSE_PROJECT_NAME

POSTGRES_CONTAINER="${POSTGRES_CONTAINER:-saasforge-postgres}"
POSTGRES_IMAGE="${POSTGRES_IMAGE:-postgres:18-alpine}"

REDIS_CONTAINER="${REDIS_CONTAINER:-saasforge-redis}"
REDIS_IMAGE="${REDIS_IMAGE:-redis:7-alpine}"

MINIO_CONTAINER="${MINIO_CONTAINER:-saasforge-minio}"
MINIO_IMAGE="${MINIO_IMAGE:-minio/minio:RELEASE.2025-09-07T16-13-09Z}"

MESSAGING_ENABLED="${MESSAGING_ENABLED:-false}"
MQ_BROKER="${MQ_BROKER:-rabbitmq}"
MQ_BROKER="$(printf '%s' "$MQ_BROKER" | tr '[:upper:]' '[:lower:]' | tr '_' '-')"
case "$MQ_BROKER" in
    none|rabbitmq|kafka|rocketmq)
        ;;
    *)
        printf 'Invalid MQ_BROKER: %s (expected none, rabbitmq, kafka or rocketmq)\n' "$MQ_BROKER" >&2
        exit 1
        ;;
esac

RABBITMQ_CONTAINER="${RABBITMQ_CONTAINER:-saasforge-rabbitmq}"
RABBITMQ_IMAGE="${RABBITMQ_IMAGE:-rabbitmq:3.13-management-alpine}"
RABBITMQ_AMQP_PORT="${RABBITMQ_AMQP_PORT:-25672}"
RABBITMQ_MANAGEMENT_PORT="${RABBITMQ_MANAGEMENT_PORT:-25673}"
RABBITMQ_USERNAME="${RABBITMQ_USERNAME:-saasforge}"
RABBITMQ_PASSWORD="${RABBITMQ_PASSWORD:-CHANGE_ME_LOCAL_RABBITMQ_PASSWORD}"
RABBITMQ_VIRTUAL_HOST="${RABBITMQ_VIRTUAL_HOST:-/}"
RABBITMQ_HEALTH_URL="${RABBITMQ_HEALTH_URL:-http://localhost:${RABBITMQ_MANAGEMENT_PORT}/api/health/checks/alarms}"

KAFKA_CONTAINER="${KAFKA_CONTAINER:-saasforge-kafka}"
KAFKA_IMAGE="${KAFKA_IMAGE:-apache/kafka:3.9.0}"
KAFKA_HOST="${KAFKA_HOST:-localhost}"
KAFKA_PORT="${KAFKA_PORT:-29092}"

ROCKETMQ_NAMESRV_CONTAINER="${ROCKETMQ_NAMESRV_CONTAINER:-saasforge-rocketmq-namesrv}"
ROCKETMQ_BROKER_CONTAINER="${ROCKETMQ_BROKER_CONTAINER:-saasforge-rocketmq-broker}"
ROCKETMQ_IMAGE="${ROCKETMQ_IMAGE:-apache/rocketmq:5.3.2}"
ROCKETMQ_BROKER_JAVA_OPTS="${ROCKETMQ_BROKER_JAVA_OPTS:--Xms256m -Xmx512m -Xmn128m -XX:MaxDirectMemorySize=256m}"
ROCKETMQ_NAMESRV_JAVA_OPTS="${ROCKETMQ_NAMESRV_JAVA_OPTS:--Xms64m -Xmx128m -Xmn32m}"
ROCKETMQ_TOOLS_JAVA_OPTS="${ROCKETMQ_TOOLS_JAVA_OPTS:--Xms32m -Xmx64m}"
ROCKETMQ_HOST="${ROCKETMQ_HOST:-127.0.0.1}"
ROCKETMQ_NAMESRV_PORT="${ROCKETMQ_NAMESRV_PORT:-29876}"
ROCKETMQ_BROKER_PORT="${ROCKETMQ_BROKER_PORT:-30911}"
ROCKETMQ_BROKER_FAST_PORT="${ROCKETMQ_BROKER_FAST_PORT:-30909}"
LOCAL_ROCKETMQ_NAME_SERVER="${ROCKETMQ_HOST}:${ROCKETMQ_NAMESRV_PORT}"

XXL_JOB_ENABLED="${XXL_JOB_ENABLED:-false}"
XXL_JOB_MYSQL_CONTAINER="${XXL_JOB_MYSQL_CONTAINER:-saasforge-xxl-job-mysql}"
XXL_JOB_MYSQL_IMAGE="${XXL_JOB_MYSQL_IMAGE:-mysql:8.4}"
XXL_JOB_MYSQL_ROOT_PASSWORD="${XXL_JOB_MYSQL_ROOT_PASSWORD:-CHANGE_ME_LOCAL_XXL_JOB_MYSQL_ROOT_PASSWORD}"
XXL_JOB_MYSQL_PORT="${XXL_JOB_MYSQL_PORT:-23306}"
XXL_JOB_DB_NAME="${XXL_JOB_DB_NAME:-xxl_job}"
XXL_JOB_DB_USERNAME="${XXL_JOB_DB_USERNAME:-xxl_job}"
XXL_JOB_DB_PASSWORD="${XXL_JOB_DB_PASSWORD:-CHANGE_ME_LOCAL_XXL_JOB_DB_PASSWORD}"
XXL_JOB_ADMIN_CONTAINER="${XXL_JOB_ADMIN_CONTAINER:-saasforge-xxl-job-admin}"
XXL_JOB_ADMIN_IMAGE="${XXL_JOB_ADMIN_IMAGE:-xuxueli/xxl-job-admin:3.4.2}"
XXL_JOB_ADMIN_PLATFORM="${XXL_JOB_ADMIN_PLATFORM:-linux/amd64}"
XXL_JOB_ADMIN_PORT="${XXL_JOB_ADMIN_PORT:-28080}"
XXL_JOB_ADMIN_BASE_URL="${XXL_JOB_ADMIN_BASE_URL:-http://localhost:${XXL_JOB_ADMIN_PORT}}"
XXL_JOB_ADMIN_HEALTH_URL="${XXL_JOB_ADMIN_HEALTH_URL:-${XXL_JOB_ADMIN_BASE_URL}/auth/login}"

SERVER_PORT="${SERVER_PORT:-$(local_stack_default 19080)}"
DB_HOST="${DB_HOST:-localhost}"
DB_PORT="${DB_PORT:-$(local_stack_default 15432)}"
DB_NAME="${DB_NAME:-saasforge}"
DB_USERNAME="${DB_USERNAME:-saasforge}"
DB_PASSWORD="${DB_PASSWORD:-CHANGE_ME_LOCAL_DB_PASSWORD}"
REDIS_PORT="${REDIS_PORT:-$(local_stack_default 16379)}"
MINIO_API_PORT="${MINIO_API_PORT:-$(local_stack_default 19000)}"
MINIO_CONSOLE_PORT="${MINIO_CONSOLE_PORT:-$(local_stack_default 19001)}"
MINIO_ROOT_USER="${MINIO_ROOT_USER:-saasforge}"
MINIO_ROOT_PASSWORD="${MINIO_ROOT_PASSWORD:-CHANGE_ME_LOCAL_MINIO_PASSWORD}"
MINIO_BUCKET="${MINIO_BUCKET:-saasforge}"
REDIS_ENABLED="${REDIS_ENABLED:-true}"
REDIS_ADDRESS="${REDIS_ADDRESS:-redis://127.0.0.1:${REDIS_PORT}}"
FILE_STORAGE_PROVIDER="${FILE_STORAGE_PROVIDER:-minio}"
FILE_STORAGE_ENDPOINT="${FILE_STORAGE_ENDPOINT:-http://localhost:${MINIO_API_PORT}}"
FILE_STORAGE_REGION="${FILE_STORAGE_REGION:-ap-hongkong}"
FILE_STORAGE_MINIO_REGION="${FILE_STORAGE_MINIO_REGION:-}"
FILE_STORAGE_BUCKET="${FILE_STORAGE_BUCKET:-$MINIO_BUCKET}"
FILE_STORAGE_ACCESS_KEY="${FILE_STORAGE_ACCESS_KEY:-$MINIO_ROOT_USER}"
FILE_STORAGE_SECRET_KEY="${FILE_STORAGE_SECRET_KEY:-$MINIO_ROOT_PASSWORD}"
MESSAGING_OUTBOX_ENABLED="${MESSAGING_OUTBOX_ENABLED:-$MESSAGING_ENABLED}"
MESSAGING_CONSUMER_ENABLED="${MESSAGING_CONSUMER_ENABLED:-false}"
AUTH_TOKEN_SECRET="${AUTH_TOKEN_SECRET:-}"
AUTH_TOKEN_TTL="${AUTH_TOKEN_TTL:-2h}"
if [[ "$APP_ENV" == local ]]; then
    AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS="${AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS-platform-admin-web=http://127.0.0.1:${ADMIN_WEB_PORT},http://localhost:${ADMIN_WEB_PORT}}"
    export AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS
fi
SECURITY_API_KEY_PEPPER="${SECURITY_API_KEY_PEPPER:-}"
VERIFICATION_GRANT_SECRET="${VERIFICATION_GRANT_SECRET:-}"
VERIFICATION_CODE_SECRET="${VERIFICATION_CODE_SECRET:-}"
MANAGED_FUNCTION_ALLOW_INSECURE_HTTP="${MANAGED_FUNCTION_ALLOW_INSECURE_HTTP:-false}"
SANDBOX_ENABLED="${SANDBOX_ENABLED:-false}"
SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION="${SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION:-}"
SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1="${SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1:-}"
EXTERNAL_AUTOMATION_ENABLED="${EXTERNAL_AUTOMATION_ENABLED:-false}"
truthy() {
    local value
    value="$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')"
    case "$value" in
        true|1|yes|y|on)
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

# Only the local Compose Admin needs these derived executor settings.
if truthy "$XXL_JOB_ENABLED"; then
    export SCHEDULED_TASK_XXL_JOB_ENABLED="${SCHEDULED_TASK_XXL_JOB_ENABLED:-true}"
    export SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES="${SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES:-$XXL_JOB_ADMIN_BASE_URL}"
    export SCHEDULED_TASK_XXL_JOB_ADMIN_USERNAME="${SCHEDULED_TASK_XXL_JOB_ADMIN_USERNAME:-admin}"
    export SCHEDULED_TASK_XXL_JOB_ADMIN_PASSWORD="${SCHEDULED_TASK_XXL_JOB_ADMIN_PASSWORD:-CHANGE_ME_LOCAL_XXL_JOB_ADMIN_PASSWORD}"
    export SCHEDULED_TASK_XXL_JOB_ADMIN_JOB_GROUP_ID="${SCHEDULED_TASK_XXL_JOB_ADMIN_JOB_GROUP_ID:-3}"
    export SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT="${SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT:-29999}"
    export SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS="${SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS:-http://host.docker.internal:${SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT}}"
    export SCHEDULED_TASK_XXL_JOB_EXECUTOR_LOG_PATH="${SCHEDULED_TASK_XXL_JOB_EXECUTOR_LOG_PATH:-$LOG_DIR/xxl-job}"
fi
NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED="${NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED:-false}"
NOTIFICATION_SMS_ALIYUN_WRAPPER_PROVIDER_CODE="${NOTIFICATION_SMS_ALIYUN_WRAPPER_PROVIDER_CODE:-aliyun-wrapper-sms}"
NOTIFICATION_SMS_ALIYUN_WRAPPER_ENDPOINT="${NOTIFICATION_SMS_ALIYUN_WRAPPER_ENDPOINT:-}"
NOTIFICATION_SMS_ALIYUN_WRAPPER_API_CODE="${NOTIFICATION_SMS_ALIYUN_WRAPPER_API_CODE:-959}"
NOTIFICATION_SMS_ALIYUN_WRAPPER_REQUEST_TIMEOUT="${NOTIFICATION_SMS_ALIYUN_WRAPPER_REQUEST_TIMEOUT:-10s}"
NOTIFICATION_EMAIL_ENABLED="${NOTIFICATION_EMAIL_ENABLED:-false}"
NOTIFICATION_EMAIL_PROVIDER_CODE="${NOTIFICATION_EMAIL_PROVIDER_CODE:-smtp-email}"
NOTIFICATION_EMAIL_HOST="${NOTIFICATION_EMAIL_HOST:-}"
NOTIFICATION_EMAIL_PORT="${NOTIFICATION_EMAIL_PORT:-587}"
NOTIFICATION_EMAIL_OWNER_SCOPE="${NOTIFICATION_EMAIL_OWNER_SCOPE:-GLOBAL}"
NOTIFICATION_EMAIL_OWNER_APP_ID="${NOTIFICATION_EMAIL_OWNER_APP_ID:-}"
NOTIFICATION_EMAIL_CONNECTION_ID="${NOTIFICATION_EMAIL_CONNECTION_ID:-2026110917000001}"
NOTIFICATION_EMAIL_CONNECTION_REVISION="${NOTIFICATION_EMAIL_CONNECTION_REVISION:-1}"
NOTIFICATION_EMAIL_FROM_ADDRESS="${NOTIFICATION_EMAIL_FROM_ADDRESS:-}"
NOTIFICATION_EMAIL_FROM_NAME="${NOTIFICATION_EMAIL_FROM_NAME:-}"
NOTIFICATION_EMAIL_TO_ADDRESS="${NOTIFICATION_EMAIL_TO_ADDRESS:-}"
NOTIFICATION_EMAIL_SSL_ENABLED="${NOTIFICATION_EMAIL_SSL_ENABLED:-false}"
NOTIFICATION_EMAIL_START_TLS_ENABLED="${NOTIFICATION_EMAIL_START_TLS_ENABLED:-true}"
NOTIFICATION_EMAIL_AUTH_ENABLED="${NOTIFICATION_EMAIL_AUTH_ENABLED:-true}"
NOTIFICATION_EMAIL_HTML_ENABLED="${NOTIFICATION_EMAIL_HTML_ENABLED:-true}"
NOTIFICATION_EMAIL_CONNECTION_TIMEOUT="${NOTIFICATION_EMAIL_CONNECTION_TIMEOUT:-10s}"
NOTIFICATION_EMAIL_READ_TIMEOUT="${NOTIFICATION_EMAIL_READ_TIMEOUT:-10s}"
NOTIFICATION_EMAIL_WRITE_TIMEOUT="${NOTIFICATION_EMAIL_WRITE_TIMEOUT:-10s}"
DOCUMENT_ALLOW_LOCAL_TEMPLATE_SOURCE="${DOCUMENT_ALLOW_LOCAL_TEMPLATE_SOURCE:-true}"
DOCUMENT_LOCAL_TEMPLATE_ROOT="${DOCUMENT_LOCAL_TEMPLATE_ROOT:-$REPO_ROOT}"
APP_JAR="$BACKEND_DIR/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar"

export SERVER_PORT DB_HOST DB_PORT DB_NAME DB_USERNAME DB_PASSWORD
export REDIS_ENABLED REDIS_ADDRESS
export FILE_STORAGE_PROVIDER FILE_STORAGE_ENDPOINT
export FILE_STORAGE_REGION FILE_STORAGE_MINIO_REGION FILE_STORAGE_BUCKET
export FILE_STORAGE_ACCESS_KEY FILE_STORAGE_SECRET_KEY
export MESSAGING_ENABLED
export MESSAGING_OUTBOX_ENABLED MESSAGING_CONSUMER_ENABLED
export AUTH_TOKEN_SECRET AUTH_TOKEN_TTL SECURITY_API_KEY_PEPPER
export VERIFICATION_GRANT_SECRET VERIFICATION_CODE_SECRET
export MANAGED_FUNCTION_ALLOW_INSECURE_HTTP
export SANDBOX_ENABLED SANDBOX_CREDENTIALS_ACTIVE_KEY_VERSION
export SANDBOX_CREDENTIALS_KEYS_BY_VERSION_V1
export EXTERNAL_AUTOMATION_ENABLED
export NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED
export NOTIFICATION_SMS_ALIYUN_WRAPPER_PROVIDER_CODE
export NOTIFICATION_SMS_ALIYUN_WRAPPER_ENDPOINT
export NOTIFICATION_SMS_ALIYUN_WRAPPER_API_CODE
export NOTIFICATION_SMS_ALIYUN_WRAPPER_REQUEST_TIMEOUT
export NOTIFICATION_EMAIL_ENABLED NOTIFICATION_EMAIL_PROVIDER_CODE
export NOTIFICATION_EMAIL_HOST NOTIFICATION_EMAIL_PORT
export NOTIFICATION_EMAIL_OWNER_SCOPE NOTIFICATION_EMAIL_OWNER_APP_ID
export NOTIFICATION_EMAIL_CONNECTION_ID NOTIFICATION_EMAIL_CONNECTION_REVISION
export NOTIFICATION_EMAIL_FROM_ADDRESS NOTIFICATION_EMAIL_FROM_NAME
export NOTIFICATION_EMAIL_TO_ADDRESS
export NOTIFICATION_EMAIL_SSL_ENABLED NOTIFICATION_EMAIL_START_TLS_ENABLED
export NOTIFICATION_EMAIL_AUTH_ENABLED NOTIFICATION_EMAIL_HTML_ENABLED
export NOTIFICATION_EMAIL_CONNECTION_TIMEOUT NOTIFICATION_EMAIL_READ_TIMEOUT
export NOTIFICATION_EMAIL_WRITE_TIMEOUT
export DOCUMENT_ALLOW_LOCAL_TEMPLATE_SOURCE
export DOCUMENT_LOCAL_TEMPLATE_ROOT

usage() {
    cat <<'EOF'
Usage:
  scripts/local-test-service.sh <command>
  scripts/local-test-service.sh --env <local|test|prod> <command>

Commands:
  start       Start Docker dependencies, build backend, then run backend in background
  run         Start dependencies, build backend, then run backend in foreground
  stop        Stop the backend process started by this script
  restart     Stop then start the backend
  deps        Start PostgreSQL, Redis and MinIO containers; also MQ/XXL-JOB when enabled
  deps-stop   Stop PostgreSQL, Redis and MinIO containers; also MQ/XXL-JOB when enabled
  status      Show backend and dependency status
  logs        Tail backend logs
  env-init    Create the selected editable environment file from its example
  env-path    Show the selected environment and environment file path
  help        Show this help

Environment overrides:
  APP_ENV=local|test|prod
  APP_ENV_FILE=/path/to/.env.custom
  SERVER_PORT=19080 ADMIN_WEB_PORT=15173 ADMIN_WEB_HOST=127.0.0.1
  DB_PORT=15432 DB_NAME=saasforge DB_USERNAME=saasforge DB_PASSWORD=CHANGE_ME_LOCAL_DB_PASSWORD
  METADATA_RELEASE_ALLOW_LOOPBACK_HTTP=true|false
  REDIS_PORT=16379 REDIS_ENABLED=true
  MINIO_API_PORT=19000 MINIO_CONSOLE_PORT=19001 MINIO_BUCKET=saasforge
  MESSAGING_ENABLED=false MQ_BROKER=rabbitmq MESSAGING_CONSUMER_ENABLED=false
  MESSAGING_OUTBOX_ENABLED=true|false
  RABBITMQ_AMQP_PORT=25672 RABBITMQ_MANAGEMENT_PORT=25673
  KAFKA_PORT=29092
  ROCKETMQ_NAMESRV_PORT=29876 ROCKETMQ_BROKER_PORT=30911
  XXL_JOB_ENABLED=false
  XXL_JOB_ADMIN_PORT=28080 XXL_JOB_MYSQL_PORT=23306
  SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT=29999 SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS=http://host.docker.internal:29999
  SKIP_BUILD=1
  START_MODE=auto|launchctl|nohup
  COMPOSE_FILE=/path/to/docker-compose.local.yml
  LOG_FILE=/path/to/saasforge-backend.log
  PID_FILE=/path/to/saasforge-backend.pid
EOF
}

log() {
    printf '[local-test] %s\n' "$*"
}

fail() {
    printf '[local-test] ERROR: %s\n' "$*" >&2
    exit 1
}

xxl_job_enabled() {
    truthy "$XXL_JOB_ENABLED"
}

mq_enabled() {
    [[ "$MQ_BROKER" != none ]] && truthy "$MESSAGING_ENABLED"
}

mq_services() {
    case "$MQ_BROKER" in
        rabbitmq)
            printf '%s\n' rabbitmq
            ;;
        kafka)
            printf '%s\n' kafka
            ;;
        rocketmq)
            printf '%s\n' rocketmq-namesrv rocketmq-broker
            ;;
    esac
}

mq_stop_services() {
    case "$MQ_BROKER" in
        rabbitmq)
            printf '%s\n' rabbitmq
            ;;
        kafka)
            printf '%s\n' kafka
            ;;
        rocketmq)
            printf '%s\n' rocketmq-broker rocketmq-namesrv
            ;;
    esac
}

require_command() {
    command -v "$1" >/dev/null 2>&1 || fail "missing required command: $1"
}

require_docker() {
    require_command docker
    docker info >/dev/null 2>&1 || fail "Docker is not running"
    docker compose version >/dev/null 2>&1 || fail "docker compose is not available"
}

resolve_java() {
    local java_home
    if command -v /usr/libexec/java_home >/dev/null 2>&1; then
        java_home="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
        if [[ -n "$java_home" && -x "$java_home/bin/java" ]]; then
            printf '%s\n' "$java_home/bin/java"
            return
        fi
    fi

    if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
        printf '%s\n' "$JAVA_HOME/bin/java"
        return
    fi

    command -v java >/dev/null 2>&1 || fail "Java 21 is required but java was not found"
    printf '%s\n' "$(command -v java)"
}

repository_is_in_macos_protected_user_directory() {
    case "$REPO_ROOT" in
        "$HOME/Documents"|"$HOME/Documents/"*|\
        "$HOME/Desktop"|"$HOME/Desktop/"*|\
        "$HOME/Downloads"|"$HOME/Downloads/"*)
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

use_launchctl() {
    case "$START_MODE" in
        launchctl)
            command -v launchctl >/dev/null 2>&1
            ;;
        nohup)
            return 1
            ;;
        auto)
            [[ "$(uname -s)" == "Darwin" ]] \
                && ! repository_is_in_macos_protected_user_directory \
                && command -v launchctl >/dev/null 2>&1
            ;;
        *)
            fail "invalid START_MODE: $START_MODE"
            ;;
    esac
}

launchctl_domain() {
    printf 'gui/%s\n' "$(id -u)"
}

launchctl_loaded() {
    launchctl print "$(launchctl_domain)/$LAUNCH_LABEL" >/dev/null 2>&1
}

assert_launchctl_ownership() {
    local state
    if ! command -v launchctl >/dev/null 2>&1; then return; fi
    if state="$(launchctl print "$(launchctl_domain)/$LAUNCH_LABEL" 2>/dev/null)"; then
        [[ "$state" == *"$SCRIPT_DIR/local-test-service.sh"* ]] \
            || fail "launchctl label $LAUNCH_LABEL belongs to another repository"
    elif [[ -f "$LAUNCH_AGENT_PLIST" ]]; then
        grep -F -- "$(xml_escape "$SCRIPT_DIR/local-test-service.sh")" "$LAUNCH_AGENT_PLIST" >/dev/null \
            || fail "launchctl plist $LAUNCH_AGENT_PLIST belongs to another repository"
    fi
}

xml_escape() {
    local value="$1"
    value="${value//&/&amp;}"
    value="${value//</&lt;}"
    value="${value//>/&gt;}"
    value="${value//\"/&quot;}"
    value="${value//\'/&apos;}"
    printf '%s\n' "$value"
}

shell_export_line() {
    local key="$1"
    local value="$2"
    printf 'export %s=%q\n' "$key" "$value"
}

ensure_directories() {
    mkdir -p "$LOG_DIR"
}

compose_cmd() {
    env \
        COMPOSE_PROJECT_NAME="$COMPOSE_PROJECT_NAME" \
        POSTGRES_CONTAINER="$POSTGRES_CONTAINER" \
        POSTGRES_IMAGE="$POSTGRES_IMAGE" \
        REDIS_CONTAINER="$REDIS_CONTAINER" \
        REDIS_IMAGE="$REDIS_IMAGE" \
        MINIO_CONTAINER="$MINIO_CONTAINER" \
        MINIO_IMAGE="$MINIO_IMAGE" \
        RABBITMQ_CONTAINER="$RABBITMQ_CONTAINER" \
        RABBITMQ_IMAGE="$RABBITMQ_IMAGE" \
        RABBITMQ_AMQP_PORT="$RABBITMQ_AMQP_PORT" \
        RABBITMQ_MANAGEMENT_PORT="$RABBITMQ_MANAGEMENT_PORT" \
        RABBITMQ_USERNAME="$RABBITMQ_USERNAME" \
        RABBITMQ_PASSWORD="$RABBITMQ_PASSWORD" \
        RABBITMQ_VIRTUAL_HOST="$RABBITMQ_VIRTUAL_HOST" \
        KAFKA_CONTAINER="$KAFKA_CONTAINER" \
        KAFKA_IMAGE="$KAFKA_IMAGE" \
        KAFKA_PORT="$KAFKA_PORT" \
        KAFKA_HOST="$KAFKA_HOST" \
        ROCKETMQ_NAMESRV_CONTAINER="$ROCKETMQ_NAMESRV_CONTAINER" \
        ROCKETMQ_BROKER_CONTAINER="$ROCKETMQ_BROKER_CONTAINER" \
        ROCKETMQ_IMAGE="$ROCKETMQ_IMAGE" \
        ROCKETMQ_BROKER_JAVA_OPTS="$ROCKETMQ_BROKER_JAVA_OPTS" \
        ROCKETMQ_NAMESRV_JAVA_OPTS="$ROCKETMQ_NAMESRV_JAVA_OPTS" \
        ROCKETMQ_TOOLS_JAVA_OPTS="$ROCKETMQ_TOOLS_JAVA_OPTS" \
        ROCKETMQ_HOST="$ROCKETMQ_HOST" \
        ROCKETMQ_NAMESRV_PORT="$ROCKETMQ_NAMESRV_PORT" \
        ROCKETMQ_BROKER_PORT="$ROCKETMQ_BROKER_PORT" \
        ROCKETMQ_BROKER_FAST_PORT="$ROCKETMQ_BROKER_FAST_PORT" \
        XXL_JOB_MYSQL_CONTAINER="$XXL_JOB_MYSQL_CONTAINER" \
        XXL_JOB_MYSQL_IMAGE="$XXL_JOB_MYSQL_IMAGE" \
        XXL_JOB_MYSQL_ROOT_PASSWORD="$XXL_JOB_MYSQL_ROOT_PASSWORD" \
        XXL_JOB_MYSQL_PORT="$XXL_JOB_MYSQL_PORT" \
        XXL_JOB_DB_NAME="$XXL_JOB_DB_NAME" \
        XXL_JOB_DB_USERNAME="$XXL_JOB_DB_USERNAME" \
        XXL_JOB_DB_PASSWORD="$XXL_JOB_DB_PASSWORD" \
        XXL_JOB_ADMIN_CONTAINER="$XXL_JOB_ADMIN_CONTAINER" \
        XXL_JOB_ADMIN_IMAGE="$XXL_JOB_ADMIN_IMAGE" \
        XXL_JOB_ADMIN_PLATFORM="$XXL_JOB_ADMIN_PLATFORM" \
        XXL_JOB_ADMIN_PORT="$XXL_JOB_ADMIN_PORT" \
        DB_PORT="$DB_PORT" \
        DB_NAME="$DB_NAME" \
        DB_USERNAME="$DB_USERNAME" \
        DB_PASSWORD="$DB_PASSWORD" \
        REDIS_PORT="$REDIS_PORT" \
        MINIO_API_PORT="$MINIO_API_PORT" \
        MINIO_CONSOLE_PORT="$MINIO_CONSOLE_PORT" \
        MINIO_ROOT_USER="$MINIO_ROOT_USER" \
        MINIO_ROOT_PASSWORD="$MINIO_ROOT_PASSWORD" \
        docker compose -f "$COMPOSE_FILE" "$@"
}

wait_for_dependencies() {
    # initdb's temporary socket server is not the final TCP service.
    log "Waiting for PostgreSQL on localhost:$DB_PORT"
    for _ in {1..60}; do
        if compose_cmd exec -T postgres pg_isready -h 127.0.0.1 -U "$DB_USERNAME" -d "$DB_NAME" >/dev/null 2>&1; then
            break
        fi
        sleep 1
    done
    compose_cmd exec -T postgres pg_isready -h 127.0.0.1 -U "$DB_USERNAME" -d "$DB_NAME" >/dev/null 2>&1 \
        || fail "PostgreSQL did not become ready"

    log "Waiting for Redis on localhost:$REDIS_PORT"
    for _ in {1..60}; do
        if compose_cmd exec -T redis redis-cli ping >/dev/null 2>&1; then
            break
        fi
        sleep 1
    done
    compose_cmd exec -T redis redis-cli ping >/dev/null 2>&1 \
        || fail "Redis did not become ready"

    log "Waiting for MinIO on localhost:$MINIO_API_PORT"
    for _ in {1..60}; do
        if curl -fsS "http://localhost:${MINIO_API_PORT}/minio/health/ready" >/dev/null 2>&1; then
            break
        fi
        sleep 1
    done
    curl -fsS "http://localhost:${MINIO_API_PORT}/minio/health/ready" >/dev/null 2>&1 \
        || fail "MinIO did not become ready"

    if mq_enabled; then
        wait_for_mq_dependency
    fi

    if xxl_job_enabled; then
        log "Waiting for XXL-JOB MySQL on localhost:$XXL_JOB_MYSQL_PORT"
        for _ in {1..90}; do
            if compose_cmd exec -T xxl-job-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"$XXL_JOB_MYSQL_ROOT_PASSWORD" >/dev/null 2>&1; then
                break
            fi
            sleep 1
        done
        compose_cmd exec -T xxl-job-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"$XXL_JOB_MYSQL_ROOT_PASSWORD" >/dev/null 2>&1 \
            || fail "XXL-JOB MySQL did not become ready"

        log "Waiting for XXL-JOB Admin on $XXL_JOB_ADMIN_HEALTH_URL"
        for _ in {1..120}; do
            if curl -fsS "$XXL_JOB_ADMIN_HEALTH_URL" >/dev/null 2>&1; then
                return
            fi
            sleep 1
        done
        fail "XXL-JOB Admin did not become ready"
    fi
}

wait_for_mq_dependency() {
    case "$MQ_BROKER" in
        rabbitmq)
            log "Waiting for RabbitMQ on localhost:$RABBITMQ_AMQP_PORT"
            for _ in {1..90}; do
                if curl -fsS -u "${RABBITMQ_USERNAME}:${RABBITMQ_PASSWORD}" "$RABBITMQ_HEALTH_URL" >/dev/null 2>&1; then
                    return
                fi
                sleep 1
            done
            fail "RabbitMQ did not become ready"
            ;;
        kafka)
            log "Waiting for Kafka on localhost:$KAFKA_PORT"
            for _ in {1..90}; do
                if compose_cmd exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --list >/dev/null 2>&1; then
                    return
                fi
                sleep 1
            done
            fail "Kafka did not become ready"
            ;;
        rocketmq)
            local probe_output=""
            log "Waiting for RocketMQ on localhost:$ROCKETMQ_NAMESRV_PORT"
            for _ in {1..120}; do
                if probe_output="$(compose_cmd exec -T rocketmq-namesrv sh /opt/saasforge/rocketmq-admin.sh --check-ready getNamesrvConfig -n localhost:9876 2>&1)" \
                    && probe_output="$(compose_cmd exec -T rocketmq-broker sh /opt/saasforge/rocketmq-admin.sh --check-ready brokerStatus -n rocketmq-namesrv:9876 -b "127.0.0.1:$ROCKETMQ_BROKER_PORT" 2>&1)"; then
                    return
                fi
                sleep 1
            done
            printf '%s\n' "$probe_output" >&2
            fail "RocketMQ did not become ready"
            ;;
    esac
}

prepare_local_dependency_images() {
    require_command python3
    local prepare="$SCRIPT_DIR/lib/local-component-images.py"
    python3 "$prepare" "$POSTGRES_IMAGE" saasforge-local/postgres:container-storage
    python3 "$prepare" "$REDIS_IMAGE" saasforge-local/redis:container-storage
    python3 "$prepare" "$MINIO_IMAGE" saasforge-local/minio:container-storage
    if mq_enabled; then
        case "$MQ_BROKER" in
            rabbitmq) python3 "$prepare" "$RABBITMQ_IMAGE" saasforge-local/rabbitmq:container-storage ;;
            kafka) python3 "$prepare" "$KAFKA_IMAGE" saasforge-local/kafka:container-storage ;;
            rocketmq) python3 "$prepare" "$ROCKETMQ_IMAGE" saasforge-local/rocketmq:container-storage ;;
        esac
    fi
    if xxl_job_enabled; then
        python3 "$prepare" "$XXL_JOB_MYSQL_IMAGE" saasforge-local/xxl-job-mysql:container-storage
        python3 "$prepare" "$XXL_JOB_ADMIN_IMAGE" saasforge-local/xxl-job-admin:container-storage --platform "$XXL_JOB_ADMIN_PLATFORM"
    fi
}

start_dependencies() {
    preflight_backend
    require_docker
    preflight_dependencies
    require_command curl
    [[ -f "$COMPOSE_FILE" ]] || fail "compose file not found: $COMPOSE_FILE"
    log "Starting Docker dependencies with compose: $COMPOSE_FILE"
    local services=(postgres redis minio)
    if mq_enabled; then
        while IFS= read -r service; do
            services+=("$service")
        done < <(mq_services)
    fi
    if xxl_job_enabled; then
        services+=(xxl-job-mysql xxl-job-admin)
    fi
    prepare_local_dependency_images
    # Local dependency data lives in writable container layers.
    compose_cmd up -d --no-recreate "${services[@]}"
    wait_for_dependencies
}

stop_dependencies() {
    require_docker
    [[ -f "$COMPOSE_FILE" ]] || fail "compose file not found: $COMPOSE_FILE"
    local entry service container state
    local owned=("postgres:$POSTGRES_CONTAINER" "redis:$REDIS_CONTAINER" "minio:$MINIO_CONTAINER")
    if mq_enabled; then
        case "$MQ_BROKER" in
            rabbitmq) owned+=("rabbitmq:$RABBITMQ_CONTAINER") ;;
            kafka) owned+=("kafka:$KAFKA_CONTAINER") ;;
            rocketmq) owned+=("rocketmq-namesrv:$ROCKETMQ_NAMESRV_CONTAINER" "rocketmq-broker:$ROCKETMQ_BROKER_CONTAINER") ;;
        esac
    fi
    if xxl_job_enabled; then owned+=("xxl-job-mysql:$XXL_JOB_MYSQL_CONTAINER" "xxl-job-admin:$XXL_JOB_ADMIN_CONTAINER"); fi
    for entry in "${owned[@]}"; do
        service="${entry%%:*}"; container="${entry#*:}"
        state="$(container_state "$container" || true)"
        [[ -z "$state" || "$state" == "$COMPOSE_PROJECT_NAME|$service|true" || "$state" == "$COMPOSE_PROJECT_NAME|$service|false" ]] \
            || fail "Container $container belongs to another project/service"
    done
    log "Stopping Docker dependencies with compose: $COMPOSE_FILE"
    local services=(minio redis postgres)
    if mq_enabled; then
        local mq_services_to_stop=()
        while IFS= read -r service; do
            mq_services_to_stop+=("$service")
        done < <(mq_stop_services)
        services=("${mq_services_to_stop[@]}" "${services[@]}")
    fi
    if xxl_job_enabled; then
        services=(xxl-job-admin xxl-job-mysql "${services[@]}")
    fi
    compose_cmd stop "${services[@]}"
}

build_backend() (
    if [[ "${SKIP_BUILD:-0}" == "1" && -f "$APP_JAR" ]]; then
        log "Skipping backend build because SKIP_BUILD=1"
        return
    fi

    require_command mvn
    require_command rsync
    local build_root build_dir built_jar staged_jar
    build_root="$(mktemp -d "${TMPDIR:-/tmp}/saasforge-backend-build.XXXXXX")"
    build_dir="$build_root/backend"
    staged_jar="$APP_JAR.build.$$"
    trap 'rm -rf -- "$build_root"; rm -f -- "$staged_jar"' EXIT
    mkdir -p "$build_dir"
    # VS Code's Java language server can write Eclipse error stubs to Maven target/classes.
    # Keep the reactor build outside the editor-managed workspace.
    rsync -a --exclude='target/' "$BACKEND_DIR/" "$build_dir/"
    # The host packages the same menu declaration that the browser navigation uses.
    mkdir -p "$build_root/packages/platform-console/src/iam"
    cp "$REPO_ROOT/packages/platform-console/src/iam/console-menus.json" \
        "$build_root/packages/platform-console/src/iam/console-menus.json"
    # The E2B artifact packages the trusted launcher and guard from the sandbox runtime.
    mkdir -p "$build_root/functions/sandbox-runtime"
    cp "$REPO_ROOT/functions/sandbox-runtime/runtime_guard.py" "$build_root/functions/sandbox-runtime/"
    rsync -a --exclude='__pycache__/' "$REPO_ROOT/functions/sandbox-runtime/src/" \
        "$build_root/functions/sandbox-runtime/src/"
    log "Building backend jar in isolated directory"
    (cd "$build_dir" && JAVA_HOME="$(dirname "$(dirname "$(resolve_java)")")" mvn -pl saasforge-app -am -Dmaven.test.skip=true clean package)
    built_jar="$build_dir/saasforge-app/target/$(basename "$APP_JAR")"
    [[ -s "$built_jar" ]] || fail "Backend build did not produce jar: $built_jar"
    mkdir -p "$(dirname "$APP_JAR")"
    cp "$built_jar" "$staged_jar"
    mv -f "$staged_jar" "$APP_JAR"
)

backend_pid() {
    if [[ -f "$PID_FILE" ]]; then
        cat "$PID_FILE"
    fi
}

backend_running() {
    local pid command
    pid="$(backend_pid || true)"
    [[ "$pid" =~ ^[1-9][0-9]*$ ]] || return 1
    kill -0 "$pid" >/dev/null 2>&1 || return 1
    command="$(ps -p "$pid" -o command= 2>/dev/null)" || return 1
    [[ "$command" == *" -Dsaasforge.runtime.owner=$REPO_ROOT:$APP_ENV "* ]] || return 1
    [[ "$command" == *" -jar $APP_JAR" || "$command" == *" -jar $APP_JAR "* ]]
}

port_in_use_by_other_process() {
    require_command lsof
    local listeners pid
    listeners="$(lsof -t -nP -iTCP:"$SERVER_PORT" -sTCP:LISTEN 2>/dev/null || true)"
    [[ -n "$listeners" ]] || return 1
    pid="$(backend_pid || true)"
    if backend_running && [[ "$listeners" == "$pid" ]]; then return 1; fi
    return 0
}

preflight_backend() {
    validate_port SERVER_PORT
    validate_port ADMIN_WEB_PORT
    assert_launchctl_ownership
    if port_in_use_by_other_process; then fail "Port $SERVER_PORT is already in use by another process"; fi
}

# Match both the project and service before reusing or stopping a named container.
container_state() {
    docker inspect --format '{{ index .Config.Labels "com.docker.compose.project" }}|{{ index .Config.Labels "com.docker.compose.service" }}|{{ .State.Running }}' "$1" 2>/dev/null
}

check_dependency() {
    local service="$1" container="$2" port_key="$3" internal_port="$4" state published
    validate_port "$port_key"
    state="$(container_state "$container" || true)"
    if [[ -n "$state" && "$state" != "$COMPOSE_PROJECT_NAME|$service|true" && "$state" != "$COMPOSE_PROJECT_NAME|$service|false" ]]; then
        fail "Container $container belongs to another project/service"
    fi
    if lsof -nP -iTCP:"${!port_key}" -sTCP:LISTEN >/dev/null 2>&1; then
        [[ "$state" == "$COMPOSE_PROJECT_NAME|$service|true" ]] || fail "Port ${!port_key} is already in use by another process"
        published="$(docker port "$container" "$internal_port/tcp" 2>/dev/null || true)"
        [[ "$published" == "127.0.0.1:${!port_key}" ]] || fail "Port ${!port_key} is not the configured local binding for $container"
    fi
}

preflight_dependencies() {
    require_command lsof
    local ports="$SERVER_PORT $ADMIN_WEB_PORT" port
    local keys=(DB_PORT REDIS_PORT MINIO_API_PORT MINIO_CONSOLE_PORT)
    if mq_enabled; then
        case "$MQ_BROKER" in
            rabbitmq) keys+=(RABBITMQ_AMQP_PORT RABBITMQ_MANAGEMENT_PORT) ;;
            kafka) keys+=(KAFKA_PORT) ;;
            rocketmq) keys+=(ROCKETMQ_NAMESRV_PORT ROCKETMQ_BROKER_PORT ROCKETMQ_BROKER_FAST_PORT) ;;
        esac
    fi
    if xxl_job_enabled; then keys+=(XXL_JOB_MYSQL_PORT XXL_JOB_ADMIN_PORT SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT); fi
    if mq_enabled && [[ "$MQ_BROKER" == rocketmq ]]; then
        validate_port ROCKETMQ_BROKER_PORT
        validate_port ROCKETMQ_BROKER_FAST_PORT
        (( ROCKETMQ_BROKER_FAST_PORT == ROCKETMQ_BROKER_PORT - 2 )) \
            || fail "ROCKETMQ_BROKER_FAST_PORT must equal ROCKETMQ_BROKER_PORT - 2"
    fi
    for port in "${keys[@]}"; do
        validate_port "$port"
        [[ " $ports " != *" ${!port} "* ]] || fail "Conflicting configured port ${!port} ($port)"
        ports="$ports ${!port}"
    done
    [[ "$SERVER_PORT" != "$ADMIN_WEB_PORT" ]] || fail "SERVER_PORT and ADMIN_WEB_PORT must differ"
    check_dependency postgres "$POSTGRES_CONTAINER" DB_PORT 5432
    check_dependency redis "$REDIS_CONTAINER" REDIS_PORT 6379
    check_dependency minio "$MINIO_CONTAINER" MINIO_API_PORT 9000
    check_dependency minio "$MINIO_CONTAINER" MINIO_CONSOLE_PORT 9001
    if mq_enabled; then
        case "$MQ_BROKER" in
            rabbitmq)
                check_dependency rabbitmq "$RABBITMQ_CONTAINER" RABBITMQ_AMQP_PORT 5672
                check_dependency rabbitmq "$RABBITMQ_CONTAINER" RABBITMQ_MANAGEMENT_PORT 15672 ;;
            kafka) check_dependency kafka "$KAFKA_CONTAINER" KAFKA_PORT 9094 ;;
            rocketmq)
                check_dependency rocketmq-namesrv "$ROCKETMQ_NAMESRV_CONTAINER" ROCKETMQ_NAMESRV_PORT 9876
                check_dependency rocketmq-broker "$ROCKETMQ_BROKER_CONTAINER" ROCKETMQ_BROKER_PORT "$ROCKETMQ_BROKER_PORT"
                check_dependency rocketmq-broker "$ROCKETMQ_BROKER_CONTAINER" ROCKETMQ_BROKER_FAST_PORT "$ROCKETMQ_BROKER_FAST_PORT" ;;
        esac
    fi
    if xxl_job_enabled; then
        check_dependency xxl-job-mysql "$XXL_JOB_MYSQL_CONTAINER" XXL_JOB_MYSQL_PORT 3306
        check_dependency xxl-job-admin "$XXL_JOB_ADMIN_CONTAINER" XXL_JOB_ADMIN_PORT 8080
        if ! backend_running; then require_free_port "$SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT"; fi
    fi
}

wait_for_backend() {
    local expected_pid="${1:-}"
    local pid
    local status health
    require_command python3
    log "Waiting for backend on http://localhost:$SERVER_PORT"
    for _ in {1..360}; do
        pid="$expected_pid"
        if [[ -z "$pid" && -f "$PID_FILE" ]]; then
            pid="$(backend_pid || true)"
        fi
        if [[ -n "$pid" ]] && ! kill -0 "$pid" >/dev/null 2>&1; then
            if ! use_launchctl || ! launchctl_loaded; then
                tail -n 120 "$LOG_FILE" >&2 || true
                fail "Backend process exited during startup"
            fi
        fi

        health="$(curl -fsS --connect-timeout 2 --max-time 5 "http://127.0.0.1:${SERVER_PORT}/actuator/health" 2>/dev/null || true)"
        if [[ -z "$health" ]] || ! printf '%s' "$health" | python3 -c 'import json,sys; sys.exit(0 if json.load(sys.stdin).get("status") == "UP" else 1)' 2>/dev/null; then
            sleep 1
            continue
        fi
        status="$(curl -s --connect-timeout 2 --max-time 5 -o /dev/null -w '%{http_code}' "http://127.0.0.1:${SERVER_PORT}/api/v1/auth/me" || true)"
        case "$status" in
            2*|401|403)
                # A reachable foreign HTTP server is not our backend readiness.
                if backend_running && ! port_in_use_by_other_process; then
                    log "Backend is ready, probe status: $status"
                    return
                fi
                ;;
        esac
        sleep 1
    done
    tail -n 120 "$LOG_FILE" >&2 || true
    fail "Backend did not become ready"
}

write_runtime_env() {
    ensure_directories
    # Persist every exported configuration key, including future module options.
    # Only generated %q assignments are sourced by the detached launchctl worker.
    local key
    (umask 077; : > "$ENV_FILE")
    chmod 600 "$ENV_FILE"
    while IFS= read -r key; do
        [[ "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || continue
        case "$key" in PWD|OLDPWD|SHLVL|_|SHELLOPTS|BASHOPTS) continue ;; esac
        shell_export_line "$key" "${!key}" >> "$ENV_FILE"
    done < <(compgen -e | sort -u)
}

serve_backend() {
    ensure_directories
    local java_bin
    java_bin="$(resolve_java)"
    if [[ -f "$ENV_FILE" ]]; then
        # shellcheck source=/dev/null
        source "$ENV_FILE"
    fi
    printf '%s\n' "$$" > "$PID_FILE"
    cd "$BACKEND_DIR"
    exec "$java_bin" "-Dsaasforge.runtime.owner=$REPO_ROOT:$APP_ENV" -jar "$APP_JAR"
}

write_launch_agent() {
    mkdir -p "$(dirname "$LAUNCH_AGENT_PLIST")"
    local label script_path log_path error_log_path
    label="$(xml_escape "$LAUNCH_LABEL")"
    script_path="$(xml_escape "$SCRIPT_DIR/local-test-service.sh")"
    log_path="$(xml_escape "$LOG_FILE")"
    error_log_path="$(xml_escape "$LOG_FILE")"
    cat > "$LAUNCH_AGENT_PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>$label</string>
    <key>ProgramArguments</key>
    <array>
        <string>$script_path</string>
        <string>--env</string>
        <string>$(xml_escape "$APP_ENV")</string>
        <string>serve</string>
    </array>
    <key>EnvironmentVariables</key>
    <dict>
        <key>APP_ENV_FILE</key><string>$(xml_escape "$CONFIG_ENV_FILE")</string>
        <key>ENV_FILE</key><string>$(xml_escape "$ENV_FILE")</string>
        <key>PID_FILE</key><string>$(xml_escape "$PID_FILE")</string>
        <key>LOG_FILE</key><string>$(xml_escape "$LOG_FILE")</string>
    </dict>
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <false/>
    <key>StandardOutPath</key>
    <string>$log_path</string>
    <key>StandardErrorPath</key>
    <string>$error_log_path</string>
</dict>
</plist>
EOF
}

start_backend_with_launchctl() {
    assert_launchctl_ownership
    write_runtime_env
    write_launch_agent
    : > "$LOG_FILE"
    rm -f "$PID_FILE"
    if launchctl_loaded; then
        launchctl bootout "$(launchctl_domain)" "$LAUNCH_AGENT_PLIST" >/dev/null 2>&1 || true
    fi
    log "Starting backend with launchctl label: $LAUNCH_LABEL"
    launchctl enable "$(launchctl_domain)/$LAUNCH_LABEL"
    launchctl bootstrap "$(launchctl_domain)" "$LAUNCH_AGENT_PLIST"
    launchctl kickstart "$(launchctl_domain)/$LAUNCH_LABEL"
    wait_for_backend ""
}

start_backend_with_nohup() {
    local java_bin
    java_bin="$(resolve_java)"
    write_runtime_env
    : > "$LOG_FILE"
    log "Starting backend with Java: $java_bin"
    (
        cd "$BACKEND_DIR"
        nohup "$java_bin" "-Dsaasforge.runtime.owner=$REPO_ROOT:$APP_ENV" -jar "$APP_JAR" >> "$LOG_FILE" 2>&1 &
        printf '%s\n' "$!" > "$PID_FILE"
    )
    wait_for_backend "$(backend_pid)"
}

start_backend() {
    ensure_directories
    require_command curl
    log "Using environment: $APP_ENV ($CONFIG_ENV_FILE)"

    if backend_running; then
        log "Backend is already running, pid: $(backend_pid)"
        return
    fi

    if port_in_use_by_other_process; then
        lsof -nP -iTCP:"$SERVER_PORT" -sTCP:LISTEN >&2 || true
        fail "Port $SERVER_PORT is already in use by another process"
    fi

    [[ -f "$APP_JAR" ]] || fail "Backend jar not found: $APP_JAR"

    if use_launchctl; then
        start_backend_with_launchctl
    else
        start_backend_with_nohup
    fi
}

start_service() {
    preflight_backend
    if backend_running; then
        log "Backend is already running, pid: $(backend_pid)"
        return
    fi
    start_dependencies

    if backend_running || port_in_use_by_other_process; then
        start_backend
        return
    fi

    build_backend
    start_backend
}

run_backend_foreground() {
    preflight_backend
    if backend_running; then fail "Backend is already running, pid: $(backend_pid)"; fi
    start_dependencies
    if backend_running; then
        fail "Backend is already running, pid: $(backend_pid)"
    fi
    if port_in_use_by_other_process; then
        lsof -nP -iTCP:"$SERVER_PORT" -sTCP:LISTEN >&2 || true
        fail "Port $SERVER_PORT is already in use by another process"
    fi
    build_backend
    require_command curl
    local java_bin
    java_bin="$(resolve_java)"
    log "Running backend in foreground with Java: $java_bin"
    cd "$BACKEND_DIR"
    "$java_bin" "-Dsaasforge.runtime.owner=$REPO_ROOT:$APP_ENV" -jar "$APP_JAR"
}

stop_backend() {
    assert_launchctl_ownership
    if command -v launchctl >/dev/null 2>&1 && launchctl_loaded; then
        log "Stopping launchctl service: $LAUNCH_LABEL"
        launchctl bootout "$(launchctl_domain)" "$LAUNCH_AGENT_PLIST" >/dev/null 2>&1 || true
    fi

    if ! backend_running; then
        log "Backend is not running from pid file: $PID_FILE"
        rm -f "$PID_FILE"
        return
    fi

    local pid
    pid="$(backend_pid)"
    log "Stopping backend pid: $pid"
    kill "$pid"
    for _ in {1..30}; do
        if ! backend_running; then
            rm -f "$PID_FILE"
            log "Backend stopped"
            return
        fi
        sleep 1
    done

    log "Backend did not stop gracefully, sending SIGKILL"
    if backend_running; then kill -9 "$pid" >/dev/null 2>&1 || true; fi
    rm -f "$PID_FILE"
}

show_status() {
    log "Environment"
    printf '  name=%s file=%s\n' "$APP_ENV" "$CONFIG_ENV_FILE"
    printf '  mq_enabled=%s broker=%s consumer=%s\n' \
        "$MESSAGING_ENABLED" "$MQ_BROKER" "$MESSAGING_CONSUMER_ENABLED"
    printf '  xxl_job_enabled=%s admin=%s executor=%s\n' \
        "$XXL_JOB_ENABLED" "$XXL_JOB_ADMIN_BASE_URL" "${SCHEDULED_TASK_XXL_JOB_EXECUTOR_ADDRESS:-}"

    log "Docker dependencies"
    if command -v docker >/dev/null 2>&1; then
        compose_cmd ps || true
    else
        printf '  docker not found\n'
    fi

    log "Backend"
    if backend_running; then
        printf '  running pid=%s port=%s\n' "$(backend_pid)" "$SERVER_PORT"
    else
        printf '  stopped pid_file=%s\n' "$PID_FILE"
    fi
    if use_launchctl && launchctl_loaded; then
        printf '  launchctl loaded label=%s\n' "$LAUNCH_LABEL"
    fi
    if command -v lsof >/dev/null 2>&1; then
        lsof -nP -iTCP:"$SERVER_PORT" -sTCP:LISTEN || true
    fi
}

tail_logs() {
    ensure_directories
    touch "$LOG_FILE"
    tail -f "$LOG_FILE"
}

initialize_environment_file() {
    local example_file="${CONFIG_ENV_FILE}.example"
    [[ -f "$example_file" ]] || fail "environment example not found: $example_file"
    if [[ -f "$CONFIG_ENV_FILE" ]]; then
        log "Environment file already exists: $CONFIG_ENV_FILE"
        return
    fi
    mkdir -p "$(dirname "$CONFIG_ENV_FILE")"
    cp "$example_file" "$CONFIG_ENV_FILE"
    chmod 600 "$CONFIG_ENV_FILE"
    log "Created editable environment file: $CONFIG_ENV_FILE"
}

show_environment_path() {
    printf 'environment=%s\n' "$APP_ENV"
    printf 'file=%s\n' "$CONFIG_ENV_FILE"
    if [[ -f "$CONFIG_ENV_FILE" ]]; then
        printf 'status=ready\n'
    else
        printf 'status=missing (run env-init)\n'
    fi
}

case "$COMMAND" in
    start)
        start_service
        ;;
    run)
        run_backend_foreground
        ;;
    stop)
        stop_backend
        ;;
    restart)
        stop_backend
        start_service
        ;;
    deps)
        start_dependencies
        ;;
    deps-stop)
        stop_dependencies
        ;;
    status)
        show_status
        ;;
    logs)
        tail_logs
        ;;
    env-init)
        initialize_environment_file
        ;;
    env-path)
        show_environment_path
        ;;
    serve)
        serve_backend
        ;;
    help|-h|--help)
        usage
        ;;
    *)
        usage >&2
        fail "unknown command: $1"
        ;;
esac
