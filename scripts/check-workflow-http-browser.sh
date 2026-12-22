#!/usr/bin/env bash
set -Eeuo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
if [[ $# -eq 0 ]]; then
    goals=(-pl saasforge-app -am \
        '-Dtest=WorkflowHttpApplicationPostgresTest#servesAnIsolatedBackendForRoleGatedBrowserAcceptance' \
        -Dsurefire.failIfNoSpecifiedTests=false test)
elif [[ $# -eq 1 && "$1" == '--full-backend' ]]; then
    goals=(clean test)
else
    printf 'Usage: %s [--full-backend]\n' "$0" >&2
    exit 2
fi
if [[ -x /usr/libexec/java_home ]]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 21)"
    export JAVA_HOME
fi
docker info >/dev/null 2>&1 || { printf 'Docker is required for the isolated PostgreSQL fixture.\n' >&2; exit 1; }

work="$(mktemp -d "$(cd "${TMPDIR:-/tmp}" && pwd)/saasforge-workflow.XXXXXXXX")"
runner=''
cleanup() {
    if [[ -n "$runner" ]] && kill -0 "$runner" 2>/dev/null; then
        kill "$runner" 2>/dev/null || true
        wait "$runner" || true
    fi
    rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Fail before starting Maven if the browser or the isolated UI build is unavailable.
APP_ENV=local APP_ENV_FILE=/dev/null VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE=platform-admin-web \
    node scripts/workflow-http-browser.mjs --build "$work"
fixture="$work/fixture"
mvn -B -f backend/pom.xml "-Dsaasforge.workflow.http.browser=$fixture" "${goals[@]}" &
runner=$!
while [[ ! -s "$fixture" ]] && kill -0 "$runner" 2>/dev/null; do sleep 1; done
if [[ ! -s "$fixture" ]]; then
    wait "$runner"
    runner=''
    printf 'Maven finished without starting the workflow HTTP browser fixture.\n' >&2
    exit 1
fi
node scripts/workflow-http-browser.mjs --verify "$work"
# JUnit still has to verify the exact number of calls received by the HTTPS server.
touch "$fixture.done"
wait "$runner"
runner=''
printf '[workflow-http] Both browser roles and the single HTTPS invocation passed.\n'
