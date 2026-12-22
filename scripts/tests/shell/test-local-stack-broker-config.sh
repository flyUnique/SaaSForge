#!/usr/bin/env bash
set -Eeuo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
TEST_ROOT="$(mktemp -d)"
trap 'rm -rf "$TEST_ROOT"' EXIT
# Compose rendering is read-only; use only the public example, never private env.
docker compose --env-file "$REPO_ROOT/config/env/.env.local.example" -f "$REPO_ROOT/docker-compose.local.yml" --profile mq config --format json > "$TEST_ROOT/default.json"
KAFKA_HOST=127.0.0.1 KAFKA_PORT=29192 ROCKETMQ_HOST=127.0.0.1 ROCKETMQ_BROKER_PORT=31011 ROCKETMQ_BROKER_FAST_PORT=31009 \
    ROCKETMQ_BROKER_JAVA_OPTS='-Xms192m -Xmx384m -Xmn96m -XX:MaxDirectMemorySize=128m' \
    ROCKETMQ_NAMESRV_JAVA_OPTS='-Xms48m -Xmx96m -Xmn24m' ROCKETMQ_TOOLS_JAVA_OPTS='-Xms24m -Xmx48m' \
    docker compose --env-file "$REPO_ROOT/config/env/.env.local.example" -f "$REPO_ROOT/docker-compose.local.yml" --profile mq config --format json > "$TEST_ROOT/custom.json"
python3 - "$TEST_ROOT" "$REPO_ROOT" <<'PY'
import json,pathlib,sys,subprocess,os
root=pathlib.Path(sys.argv[1]); repo=pathlib.Path(sys.argv[2])
for case,kafka_host,kafka_port,broker_port in [('default','localhost',29092,30911),('custom','127.0.0.1',29192,31011)]:
    services=json.loads((root/(case+'.json')).read_text())['services']
    kafka=services['kafka']; env=kafka['environment']
    assert env['KAFKA_ADVERTISED_LISTENERS']==f'INTERNAL://kafka:9092,EXTERNAL://{kafka_host}:{kafka_port}',env
    assert env['KAFKA_LISTENERS']=='INTERNAL://:9092,EXTERNAL://:9094,CONTROLLER://:9093',env
    assert env['KAFKA_INTER_BROKER_LISTENER_NAME']=='INTERNAL',env
    assert 'kafka:9092' in kafka['healthcheck']['test'][-1]
    assert kafka['ports'][0]['target']==9094 and int(kafka['ports'][0]['published'])==kafka_port,kafka['ports']
    broker=services['rocketmq-broker']; env=broker['environment']
    namesrv=services['rocketmq-namesrv']
    if case=='default':
        broker_opts='-Xms256m -Xmx512m -Xmn128m -XX:MaxDirectMemorySize=256m'
        namesrv_opts='-Xms64m -Xmx128m -Xmn32m'
        tools_opts='-Xms32m -Xmx64m'
    else:
        broker_opts='-Xms192m -Xmx384m -Xmn96m -XX:MaxDirectMemorySize=128m'
        namesrv_opts='-Xms48m -Xmx96m -Xmn24m'
        tools_opts='-Xms24m -Xmx48m'
    assert env['JAVA_OPT_EXT']==broker_opts,env
    assert namesrv['environment']['JAVA_OPT_EXT']==namesrv_opts,namesrv
    for service in [broker,namesrv]:
        # Real successful MQAdminStartup probes take ~8s, including shutdown.
        health=service['healthcheck']
        assert health['timeout']=='20s',health
        assert health['interval']=='30s',health
        assert health['start_period'] in ('60s','1m','1m0s'),health
        assert health['retries']==6,health
        assert service['environment']['ROCKETMQ_TOOLS_JAVA_OPTS']==tools_opts
        assert '/opt/saasforge/rocketmq-admin.sh --check-ready' in service['healthcheck']['test'][-1]
        assert '>/dev/null' not in service['healthcheck']['test'][-1]
        assert any(v['target']=='/opt/saasforge/rocketmq-admin.sh' and v['read_only'] for v in service['volumes'])
    assert '--check-ready getNamesrvConfig -n localhost:9876' in namesrv['healthcheck']['test'][-1]
    assert 'clusterList' not in namesrv['healthcheck']['test'][-1]
    # Health/admin commands use a distinct bounded JVM, regardless of broker EXT.
    java_bin=root/'java-home'/'bin'; java_bin.mkdir(parents=True,exist_ok=True)
    java_probe=java_bin/'java'; java_probe.write_text('#!/bin/sh\nprintf "%s\n" "$@" > "$JAVA_COMMAND_LOG"\nif [ -n "${PROBE_FIXTURE:-}" ]; then cat "$PROBE_FIXTURE"; fi\nexit "${PROBE_EXIT:-0}"\n'); java_probe.chmod(0o755)
    java_log=root/(case+'.java.args')
    tools_env={**os.environ,'JAVA_HOME':str(java_bin.parent),'ROCKETMQ_HOME':'/fixture/rocketmq','JAVA_OPT_EXT':'-Xms8g -Xmx8g','ROCKETMQ_TOOLS_JAVA_OPTS':tools_opts,'JAVA_COMMAND_LOG':str(java_log)}
    subprocess.run(['sh',str(repo/'scripts/lib/rocketmq-admin.sh'),'brokerStatus','-b','127.0.0.1:'+str(broker_port)],env=tools_env,check=True)
    java_args=java_log.read_text().splitlines()
    assert java_args[:2]==tools_opts.split(),java_args
    assert '-Xmx8g' not in java_args and '-Xmx1g' not in java_args,java_args
    assert 'org.apache.rocketmq.tools.command.MQAdminStartup' in java_args
    assert '/fixture/rocketmq/conf:/fixture/rocketmq/lib/*' in java_args
    assert '-Drmq.logback.configurationFile=/fixture/rocketmq/conf/rmq.tools.logback.xml' in java_args
    fixture_dir=repo/'scripts/tests/shell/fixtures'
    probe=['sh',str(repo/'scripts/lib/rocketmq-admin.sh'),'--check-ready']
    # Real root-captured success/error output; the failing Java probe still exits 0.
    failed_fixture=fixture_dir/'rocketmq-cluster-error-exit-zero.txt'
    for subcommand,success_name in [('getNamesrvConfig','rocketmq-namesrv-config-success.txt'),('brokerStatus','rocketmq-broker-status-success.txt')]:
        ready_env={**tools_env,'PROBE_FIXTURE':str(fixture_dir/success_name)}
        accepted=subprocess.run(probe+[subcommand],env=ready_env,text=True,capture_output=True)
        assert accepted.returncode==0,(subcommand,accepted.stdout,accepted.stderr)
        rejected=subprocess.run(probe+[subcommand],env={**ready_env,'PROBE_FIXTURE':str(failed_fixture)},text=True,capture_output=True)
        assert rejected.returncode!=0,(subcommand,'accepted SubCommandException despite Java exit 0')
        assert 'SubCommandException' in rejected.stdout+rejected.stderr, rejected
        empty=subprocess.run(probe+[subcommand],env={**ready_env,'PROBE_FIXTURE':''},capture_output=True)
        assert empty.returncode!=0,(subcommand,'accepted empty output')
        nonzero=subprocess.run(probe+[subcommand],env={**ready_env,'PROBE_EXIT':'7'},capture_output=True)
        assert nonzero.returncode==7,(subcommand,nonzero.returncode)
    # NameServer must probe itself; clusterList visits host-facing broker loopback.
    wrong_cluster_fixture=fixture_dir/'rocketmq-namesrv-cluster-error-exit-zero.txt'
    assert subprocess.run(probe+['getNamesrvConfig'],env={**tools_env,'PROBE_FIXTURE':str(wrong_cluster_fixture)},capture_output=True).returncode!=0
    missing_port=root/'missing-port.txt'
    missing_port.write_text((fixture_dir/'rocketmq-namesrv-config-success.txt').read_text().replace('listenPort','missingPort'))
    assert subprocess.run(probe+['getNamesrvConfig'],env={**tools_env,'PROBE_FIXTURE':str(missing_port)},capture_output=True).returncode!=0
    mixed=root/'mixed-error.txt'
    mixed.write_text((fixture_dir/'rocketmq-namesrv-config-success.txt').read_text()+wrong_cluster_fixture.read_text())
    assert subprocess.run(probe+['getNamesrvConfig'],env={**tools_env,'PROBE_FIXTURE':str(mixed)},capture_output=True).returncode!=0
    inactive=root/'inactive-broker.txt'
    inactive.write_text((fixture_dir/'rocketmq-broker-status-success.txt').read_text().replace(': true',': false'))
    assert subprocess.run(probe+['brokerStatus'],env={**tools_env,'PROBE_FIXTURE':str(inactive)},capture_output=True).returncode!=0


    assert env['ROCKETMQ_HOST']=='127.0.0.1',env
    assert int(env['ROCKETMQ_BROKER_PORT'])==broker_port,env
    assert [(p['target'],int(p['published'])) for p in broker['ports']]==[(broker_port,broker_port),(broker_port-2,broker_port-2)]
    assert f'127.0.0.1:{broker_port}' in broker['healthcheck']['test'][-1]
    # Execute the actual rendered launcher with a local stub mqbroker. No Broker starts.
    (root/'mqbroker').write_text('#!/bin/sh\nprintf "%s\\n" "$*" > "$COMMAND_LOG"\n')
    config=root/(case+'.conf'); command_log=root/(case+'.commands')
    process_env={**os.environ,**{k:str(v) for k,v in env.items()},'ROCKETMQ_BROKER_CONFIG_FILE':str(config),'COMMAND_LOG':str(command_log)}
    # Compose config output re-escapes literal dollars for a reusable Compose model.
    command=[part.replace('$$','$') for part in broker['command']]
    subprocess.run(command,cwd=root,env=process_env,check=True)
    assert 'brokerIP1=127.0.0.1\n' in config.read_text()
    assert f'listenPort={broker_port}\n' in config.read_text()
    assert '-c '+str(config) in command_log.read_text()
    process_env['ROCKETMQ_BROKER_FAST_PORT']=str(broker_port-3)
    command_log.unlink()
    assert subprocess.run(command,cwd=root,env=process_env).returncode!=0
    assert not command_log.exists(), 'Invalid VIP port started broker'
print('PASS: default/custom Kafka inner/outer listeners and Rocket route/listen/VIP config; invalid VIP refused')
PY
