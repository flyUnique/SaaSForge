#!/usr/bin/env bash
set -euo pipefail

if [[ "${1:-}" != adopt ]]; then
    echo 'Usage: credential-upgrade.sh adopt --help' >&2
    exit 64
fi
shift

task_repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
task_app_jar="${SAASFORGE_CREDENTIAL_UPGRADE_APP_JAR:-${task_repo_root}/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar}"
if [[ ! -r "$task_app_jar" ]]; then
    echo 'Build the application artifact first: JAVA_HOME=$(/usr/libexec/java_home -v 21) mvn -f backend/pom.xml -DskipTests package' >&2
    exit 64
fi
if [[ -n "${JAVA_HOME:-}" ]]; then
    task_java="$JAVA_HOME/bin/java"
else
    task_java=java
fi
exec "$task_java" -Dloader.main=io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionMain \
    -cp "$task_app_jar" org.springframework.boot.loader.launch.PropertiesLauncher "$@"
