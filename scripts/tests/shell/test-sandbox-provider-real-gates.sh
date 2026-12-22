#!/usr/bin/env bash
set -euo pipefail
repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)
test_root=$(mktemp -d)
trap 'rm -rf "$test_root"' EXIT
mkdir -p "$test_root/bin"
cat > "$test_root/bin/mvn" <<'EOF'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$GATE_CAPTURE"
EOF
chmod +x "$test_root/bin/mvn"
run_gate() {
  env -i PATH="$test_root/bin:$PATH" GATE_CAPTURE="$test_root/calls" "$@" \
    bash "$repo_root/scripts/sandbox/run-provider-real-gates.sh" > "$test_root/output" 2>&1
}
run_gate OPEN_SANDBOX_REAL_TEST=false
[[ ! -e "$test_root/calls" ]]
run_gate OPEN_SANDBOX_REAL_TEST=true OPEN_SANDBOX_API_BASE_URI=http://127.0.0.1:18088 \
  OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST="sha256:$(printf 'a%.0s' {1..64})"
[[ -f "$test_root/calls" ]] || { echo 'Local NONE-mode gate was silently skipped' >&2; exit 1; }
[[ $(wc -l < "$test_root/calls") -eq 1 ]]
rg -q -- '-Dtest=OpenSandboxDockerRuntimeSmokeTest' "$test_root/calls"
rm "$test_root/calls"
if run_gate OPEN_SANDBOX_REAL_TEST=true; then
  echo 'An explicitly requested real gate must fail when its inputs are missing' >&2
  exit 1
fi
[[ ! -e "$test_root/calls" ]]
if run_gate OPEN_SANDBOX_REAL_TEST=true OPEN_SANDBOX_API_BASE_URI=http://127.0.0.1:18088 \
  OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST="sha256:$(printf 'a%.0s' {1..64})" OPEN_SANDBOX_API_KEY=fixture; then
  echo 'The local NONE-mode gate must reject ambient SDK API keys' >&2
  exit 1
fi
[[ ! -e "$test_root/calls" ]]
echo 'Sandbox provider gate shell checks passed'
