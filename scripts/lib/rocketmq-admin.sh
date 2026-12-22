#!/usr/bin/env sh
set -eu

# The official image's tools.sh fixes a 1 GiB heap and ignores JAVA_OPT_EXT.
# Run its same entry point with an independent, configurable local heap.
: "${JAVA_HOME:?JAVA_HOME is required}"
: "${ROCKETMQ_HOME:?ROCKETMQ_HOME is required}"
tools_java_opts="${ROCKETMQ_TOOLS_JAVA_OPTS:--Xms32m -Xmx64m}"

run_admin() {
    # JVM options intentionally form separate arguments; never eval configuration.
    # shellcheck disable=SC2086
    exec "$JAVA_HOME/bin/java" $tools_java_opts \
        "-Drmq.logback.configurationFile=$ROCKETMQ_HOME/conf/rmq.tools.logback.xml" \
        -cp "$ROCKETMQ_HOME/conf:$ROCKETMQ_HOME/lib/*" \
        org.apache.rocketmq.tools.command.MQAdminStartup "$@"
}

if [ "${1:-}" != --check-ready ]; then
    run_admin "$@"
fi
shift
case "${1:-}" in
    getNamesrvConfig|brokerStatus) ready_command="$1" ;;
    *) printf 'Unsupported RocketMQ readiness command\n' >&2; exit 2 ;;
esac

# MQAdminStartup may print a SubCommandException and still exit 0. Validate
# the success structure as well, retaining the complete diagnostic output.
probe_output_file="$(mktemp "${TMPDIR:-/tmp}/saasforge-rocketmq-ready.XXXXXX")"
trap 'rm -f "$probe_output_file"' EXIT
trap 'exit 1' HUP INT TERM
java_status=0
if (run_admin "$@") > "$probe_output_file" 2>&1; then
    java_status=0
else
    java_status=$?
fi
cat "$probe_output_file"
[ "$java_status" -eq 0 ] || exit "$java_status"

if grep -Eq '^[[:space:]]*([[:alnum:]_.$]+\.)*[[:alnum:]_$]*(Exception|Error)(:|[[:space:]])|^[[:space:]]*Caused by:|[Cc]ommand failed' "$probe_output_file"; then
    printf 'RocketMQ %s returned an error despite Java exit 0\n' "$ready_command" >&2
    exit 1
fi
case "$ready_command" in
    getNamesrvConfig)
        # Query this NameServer directly; clusterList also connects to broker
        # advertised addresses, which may point at host loopback from here.
        if grep -Eq '^listenPort[[:space:]]*=[[:space:]]*9876[[:space:]]*$' "$probe_output_file" \
            && grep -Eq '^bindAddress[[:space:]]*=[[:space:]]*0\.0\.0\.0[[:space:]]*$' "$probe_output_file"; then
            exit 0
        fi
        ;;
    brokerStatus)
        if grep -Eq '^bootTimestamp[[:space:]]*:[[:space:]]*[0-9]+[[:space:]]*$' "$probe_output_file" \
            && grep -Eq '^brokerVersionDesc[[:space:]]*:[[:space:]]*[^[:space:]]+[[:space:]]*$' "$probe_output_file" \
            && grep -Eq '^brokerActive[[:space:]]*:[[:space:]]*true[[:space:]]*$' "$probe_output_file"; then
            exit 0
        fi
        ;;
esac
printf 'RocketMQ %s returned no valid ready response\n' "$ready_command" >&2
exit 1
