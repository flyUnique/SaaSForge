#!/usr/bin/env bash
set -Eeuo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
TEST_ROOT="$(mktemp -d)"
MOCK_BIN="$TEST_ROOT/bin"
CONFIG_FILE="$TEST_ROOT/.env.local"
RUNTIME_FILE="$TEST_ROOT/backend.env"
CAPTURE_FILE="$TEST_ROOT/java.env"
PID_FILE="$TEST_ROOT/backend.pid"
FLAG=METADATA_RELEASE_ALLOW_LOOPBACK_HTTP
JAVA_DIR="${JAVA_HOME:-}"
if [[ -x /usr/libexec/java_home ]]; then
    JAVA_DIR="$(/usr/libexec/java_home -v 21)"
fi

cleanup() {
    if [[ -f "$PID_FILE" ]]; then
        kill "$(cat "$PID_FILE")" 2>/dev/null || true
    fi
    rm -rf "$TEST_ROOT"
}
trap cleanup EXIT

# Run the unmodified startup script in a disposable repository. Never replace
# the real application jar or contact the user's Docker/launchctl services.
mkdir -p "$MOCK_BIN" "$TEST_ROOT/scripts" "$TEST_ROOT/backend/saasforge-app/target"
cp "$REPO_ROOT/scripts/local-test-service.sh" "$TEST_ROOT/scripts/"
cp -R "$REPO_ROOT/scripts/lib" "$TEST_ROOT/scripts/"
: > "$TEST_ROOT/docker-compose.local.yml"
: > "$CONFIG_FILE"
cat > "$MOCK_BIN/docker" <<'EOF'
#!/usr/bin/env bash
if [[ "${1:-} ${2:-}" == 'image inspect' ]]; then
    printf '[{"Config":{"Volumes":null},"RootFS":{"Layers":[]}}]\n'
fi
exit 0
EOF
cat > "$MOCK_BIN/curl" <<'EOF'
#!/usr/bin/env bash
if [[ "$*" == *"/actuator/health"* ]]; then printf '{"status":"UP"}'; else printf '401'; fi
EOF
cat > "$MOCK_BIN/lsof" <<'EOF'
#!/usr/bin/env bash
exit 1
EOF
cat > "$MOCK_BIN/launchctl" <<'EOF'
#!/usr/bin/env bash
if [[ "$1" == kickstart ]]; then printf '%s\n' "$PPID" > "$PID_FILE"; fi
[[ "${1:-}" != print ]]
EOF
cat > "$MOCK_BIN/ps" <<EOF
#!/usr/bin/env bash
if [[ -f "$PID_FILE" && "\$2" == "\$(cat "$PID_FILE")" ]]; then
    printf 'java -Dsaasforge.runtime.owner=%s:local -jar %s/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar\n' "$TEST_ROOT" "$TEST_ROOT"
else
    /bin/ps "\$@"
fi
EOF
chmod +x "$MOCK_BIN/"*

cat > "$TEST_ROOT/EnvProbe.java" <<'EOF'
import java.nio.file.Files;
import java.nio.file.Path;

public class EnvProbe {
    public static void main(String[] args) throws Exception {
        String flag = System.getenv("METADATA_RELEASE_ALLOW_LOOPBACK_HTTP");
        String json = System.getenv("SPRING_APPLICATION_JSON");
        String paymentApp = System.getenv("PAYMENT_WECHAT_APP_ID");
        String esignProvider = System.getenv("ESIGN_PROVIDER");
        String bootstrap = System.getenv("PLATFORM_ADMIN_BOOTSTRAP_USERNAME");
        String future = System.getenv("FUTURE_MODULE_CUSTOM_SETTING");
        Files.writeString(Path.of(System.getenv("ENV_CAPTURE")),
                "flag=" + (flag == null ? "<unset>" : flag) + "\njson=" + json
                        + "\npaymentApp=" + paymentApp + "\nesignProvider=" + esignProvider
                        + "\nbootstrap=" + bootstrap + "\nfuture=" + future + "\n");
        Thread.sleep(Long.parseLong(System.getenv().getOrDefault("PROBE_LINGER_MS", "0")));
    }
}
EOF
"${JAVA_DIR:+$JAVA_DIR/bin/}javac" -d "$TEST_ROOT" "$TEST_ROOT/EnvProbe.java"
"${JAVA_DIR:+$JAVA_DIR/bin/}jar" --create \
    --file "$TEST_ROOT/backend/saasforge-app/target/saasforge-app-0.1.0-SNAPSHOT.jar" \
    --main-class EnvProbe -C "$TEST_ROOT" EnvProbe.class

run_script() {
    local action="$1"
    shift
    env -i PATH="$MOCK_BIN:$PATH" HOME="$HOME" JAVA_HOME="$JAVA_DIR" \
        APP_ENV_FILE="$CONFIG_FILE" ENV_FILE="$RUNTIME_FILE" \
        LOG_FILE="$TEST_ROOT/backend.log" PID_FILE="$PID_FILE" \
        LAUNCH_AGENT_PLIST="$TEST_ROOT/backend.plist" START_MODE=launchctl \
        ENV_CAPTURE="$CAPTURE_FILE" SKIP_BUILD=1 "$@" \
        bash "$TEST_ROOT/scripts/local-test-service.sh" --env local "$action" \
        > "$TEST_ROOT/startup.log" 2>&1 || {
        cat "$TEST_ROOT/startup.log" >&2
        return 1
    }
}

assert_flag() {
    local expected="$1"
    for _ in {1..40}; do
        [[ -f "$CAPTURE_FILE" ]] && break
        sleep 0.05
    done
    if ! grep -Fx "flag=$expected" "$CAPTURE_FILE" >/dev/null; then
        printf 'Expected Java process flag=%s\n' "$expected" >&2
        cat "$CAPTURE_FILE" >&2
        exit 1
    fi
    rm "$CAPTURE_FILE"
}

# launchctl does not inherit the shell that ran start. The actual child JVM
# must recover the flag from the persisted runtime environment in serve.
run_script start "$FLAG=true" PAYMENT_WECHAT_APP_ID=payment-app ESIGN_PROVIDER=esignbao PLATFORM_ADMIN_BOOTSTRAP_USERNAME=fixture-admin FUTURE_MODULE_CUSTOM_SETTING='literal dollar $ value'
run_script serve
grep -Fx 'bootstrap=fixture-admin' "$CAPTURE_FILE" >/dev/null
grep -Fx 'future=literal dollar $ value' "$CAPTURE_FILE" >/dev/null
grep -Fx 'paymentApp=payment-app' "$CAPTURE_FILE" >/dev/null
grep -Fx 'esignProvider=esignbao' "$CAPTURE_FILE" >/dev/null
assert_flag true

run_script restart "$FLAG=false"
run_script serve
assert_flag false

# .env values survive process recreation, while explicitly exported values win.
printf '%s=false\n' "$FLAG" > "$CONFIG_FILE"
run_script start "$FLAG=true"
run_script serve
assert_flag true
printf '%s=true\n' "$FLAG" > "$CONFIG_FILE"
run_script start
run_script serve
assert_flag true

# Existing JSON configuration is passed through verbatim, not merged or replaced.
: > "$CONFIG_FILE"
JSON_CONFIG='{"saasforge":{"metadata-release":{"allow-loopback-http":true},"other":{"value":"preserve me"}}}'
run_script start "SPRING_APPLICATION_JSON=$JSON_CONFIG"
run_script serve
grep -Fx "json=$JSON_CONFIG" "$CAPTURE_FILE" >/dev/null
assert_flag '<unset>'

run_script run "$FLAG=true" PAYMENT_WECHAT_APP_ID=payment-app ESIGN_PROVIDER=esignbao
grep -Fx 'paymentApp=payment-app' "$CAPTURE_FILE" >/dev/null
grep -Fx 'esignProvider=esignbao' "$CAPTURE_FILE" >/dev/null
assert_flag true
printf '%s=false\n' "$FLAG" > "$CONFIG_FILE"
run_script run
assert_flag false

run_script start START_MODE=nohup "$FLAG=true" PROBE_LINGER_MS=2000 PAYMENT_WECHAT_APP_ID=payment-app ESIGN_PROVIDER=esignbao
for _ in {1..40}; do
    [[ -f "$CAPTURE_FILE" ]] && break
    sleep 0.05
done
grep -Fx 'paymentApp=payment-app' "$CAPTURE_FILE" >/dev/null
grep -Fx 'esignProvider=esignbao' "$CAPTURE_FILE" >/dev/null
assert_flag true
kill "$(cat "$PID_FILE")" 2>/dev/null || true
rm "$PID_FILE"
: > "$CONFIG_FILE"
run_script run
assert_flag '<unset>'

printf 'PASS: 9 metadata environment cases (launchctl/serve, restart, .env precedence, JSON, foreground, nohup, unset)\n'
