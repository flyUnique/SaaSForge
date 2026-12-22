#!/usr/bin/env bash
set -euo pipefail

require_all=false
if [[ "${1:-}" == "--require-all" ]]; then
  require_all=true
  shift
fi
if (($# > 0)); then
  echo "unknown argument: $1" >&2
  exit 2
fi

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)

require_env() {
  local name="$1"
  if [[ -z "${!name:-}" ]]; then
    if [[ "$require_all" == true ]]; then
      echo "required real-gate input is missing: $name" >&2
      exit 1
    fi
    return 1
  fi
}

run_maven_test() {
  local module="$1"
  local test_name="$2"
  JAVA_HOME="$(/usr/libexec/java_home -v 21)" \
    mvn -f "$repo_root/backend/pom.xml" -pl "$module" -am \
    -Dtest="$test_name" -Dsurefire.failIfNoSpecifiedTests=false test
}

if [[ "${OPEN_SANDBOX_REAL_TEST:-false}" == true ]]; then
  for name in OPEN_SANDBOX_API_BASE_URI OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST; do
    if ! require_env "$name"; then
      echo "requested OpenSandbox real gate input is missing: $name" >&2
      exit 1
    fi
  done
  if [[ -n "${OPEN_SANDBOX_API_KEY:-}" ]]; then
    echo 'The local OpenSandbox real gate uses authMode=NONE; unset OPEN_SANDBOX_API_KEY' >&2
    exit 1
  fi
  run_maven_test saasforge-modules/sandbox/opensandbox OpenSandboxDockerRuntimeSmokeTest
elif [[ "$require_all" == true ]]; then
  echo 'required real gate is not enabled: OPEN_SANDBOX_REAL_TEST=true' >&2
  exit 1
fi

if require_env E2B_REAL_SMOKE_API_KEY && require_env E2B_REAL_SMOKE_TEMPLATE_ID; then
  E2B_REAL_TEST=true run_maven_test saasforge-modules/sandbox/e2b E2bRealSmokeTest
fi

run_cloud_runtime_gate() {
  local prefix="$1"
  local url_name="${prefix}_SANDBOX_RUNTIME_GATE_URL"
  local token_name="${prefix}_SANDBOX_RUNTIME_GATE_TOKEN"
  local routing_type_name="${prefix}_SANDBOX_SESSION_ROUTING_TYPE"
  local routing_key_name="${prefix}_SANDBOX_SESSION_ROUTING_KEY_NAME"
  local routing_value_name="${prefix}_SANDBOX_SESSION_ROUTING_VALUE"
  local physical_instance_id_name="${prefix}_SANDBOX_PHYSICAL_INSTANCE_ID"
  local workspace_binding_name="${prefix}_SANDBOX_WORKSPACE_BINDING"
  if ! require_env "$url_name" || ! require_env "$token_name" \
      || ! require_env "$routing_type_name" || ! require_env "$routing_key_name" \
      || ! require_env "$routing_value_name" || ! require_env "$physical_instance_id_name" \
      || ! require_env "$workspace_binding_name"; then
    return
  fi
  SANDBOX_RUNTIME_GATE_URL="${!url_name}" \
  SANDBOX_RUNTIME_GATE_TOKEN="${!token_name}" \
  SANDBOX_SESSION_ROUTING_TYPE="${!routing_type_name}" \
  SANDBOX_SESSION_ROUTING_KEY_NAME="${!routing_key_name}" \
  SANDBOX_SESSION_ROUTING_VALUE="${!routing_value_name}" \
  SANDBOX_WORKSPACE_BINDING="${!workspace_binding_name}" \
  SANDBOX_PHYSICAL_SESSION_ID="${!physical_instance_id_name}" \
    python3.12 -m pytest -q \
      "$repo_root/functions/sandbox-runtime/tests/test_session_instance_container.py"
}

run_cloud_runtime_gate ALIYUN
run_cloud_runtime_gate TENCENT

if [[ "$require_all" == true ]]; then
  if [[ "${ALIYUN_FC_SESSION_CONTROLLER_READY:-false}" != true ]]; then
    echo "Aliyun FC Session lifecycle canary evidence is missing; real gate fails closed" >&2
    exit 1
  fi
  if [[ "${TENCENT_SCF_SESSION_CONTROLLER_READY:-false}" != true ]]; then
    echo "Tencent SCF Session Controller metadata/client is not approved; real gate fails closed" >&2
    exit 1
  fi
fi
