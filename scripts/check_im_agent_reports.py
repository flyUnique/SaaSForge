#!/usr/bin/env python3
"""Classify Surefire XML for the IM Agent regression gate without running tests."""
from pathlib import Path
import argparse
import re
import xml.etree.ElementTree as ET

# These are explicit opt-in external checks, not an exemption for unavailable Docker.
EXTERNAL_LIVE_SKIPS = {
    ('io.saasforge.notification.adapter.channel.email.NeteaseEnterpriseEmailLiveTest',
     'sendsEmailThroughNotificationApplicationChain'):
        'Environment variable [NOTIFICATION_EMAIL_LIVE_TEST] does not exist',
    ('io.saasforge.sandbox.opensandbox.integration.OpenSandboxDockerRuntimeSmokeTest',
     'javaSdkServerDockerAndSessionRuntimeSurviveServerRestartWithoutScopeLeakage'):
        'Environment variable [OPEN_SANDBOX_REAL_TEST] does not exist',
    ('io.saasforge.sandbox.opensandbox.OpenSandboxProtocolDriftGateTest',
     'reviewedServerCommitStillPublishesPinnedSpecifications'):
        'Environment variable [OPEN_SANDBOX_PROTOCOL_LIVE_TEST] does not exist',
    ('io.saasforge.sandbox.e2b.integration.E2bRealSmokeTest',
     'skippedUnlessExplicitlyEnabled'):
        'Assumption failed: E2B real smoke is disabled by default',
}


def container_classes(root):
    result, parents = set(), {}
    for source in (root / 'backend').rglob('src/test/java/**/*.java'):
        text = source.read_text()
        package = re.search(r'^\s*package\s+([\w.]+)\s*;', text, re.MULTILINE)
        if not package:
            continue
        namespace = package.group(1)
        name = namespace + '.' + source.stem
        if re.search(r'@(?:[\w.]+\.)?(?:Testcontainers|Container)\b', text):
            result.add(name)
        declaration = re.search(r'\bclass\s+' + re.escape(source.stem)
                                + r'(?:\s*<[^{}]+>)?\s+extends\s+([\w.]+)', text)
        if declaration:
            parent = declaration.group(1)
            imports = re.findall(r'\bimport\s+([\w.]+(?:\*)?)\s*;', text)
            # Java resolves explicit imports or same-package names, then wildcard imports.
            candidates = {parent, namespace + '.' + parent}
            candidates.update(value for value in imports if value.endswith('.' + parent))
            candidates.update(value[:-1] + parent for value in imports if value.endswith('.*'))
            parents[name] = candidates
    # @Testcontainers is inherited; a concrete child may declare no annotation or field.
    while True:
        inherited = {name for name, candidates in parents.items() if candidates & result}
        if inherited <= result:
            return result
        result.update(inherited)


def skip_kind(case, reason):
    key = (case.get('classname'), case.get('name'))
    reason = reason.removeprefix('org.opentest4j.TestAbortedException: ')
    if key in EXTERNAL_LIVE_SKIPS and reason == EXTERNAL_LIVE_SKIPS[key]:
        return 'SKIPPED_EXTERNAL_LIVE'
    return 'SKIPPED'


NATIVE_REQUIRED = {'AgentScopeOutputPersistenceTest', 'AgentScopeNativeInputTest', 'AgentScopeHostRecoveryTest', 'AgentScopeToolApprovalTest', 'AgentScopeAssemblyTest', 'AgentScopeLeaseConcurrencyTest', 'AgentScopeHostLifecycleTest', 'AgentScopeStatePersistenceTest', 'CurrentPlatformSchemaPostgresTest', 'AgentScopeModelGovernanceTest', 'AgentScopeTurnCommitTest', 'AgentScopeResultAcceptanceTest', 'AgentRuntimePhaseOneAcceptanceTest', 'AgentScopeNativeApprovalTest', 'AgentScopeContextLineageTest', 'AgentScopeNativeExecutionTest'}


def check_reports(root: Path, marker: Path, reports_root=None, scope="all"):
    since = marker.stat().st_mtime
    reports = [p for p in (reports_root or root / 'backend').rglob('target/surefire-reports/TEST-*.xml')
               if p.stat().st_mtime >= since]
    if not reports:
        raise SystemExit('No fresh Surefire evidence')
    totals = dict.fromkeys(('tests', 'failures', 'errors', 'skipped'), 0)
    containers = container_classes(root)
    required = {'ImUnattendedRecoveryTest', 'ImSseLifecyclePostgresTest', 'JdbcImOperationalQueryTest',
                'ImStreamingFlowTest', 'ImProductionFlowTest', 'AgentEvaluationPortTest', 'ImAgentSourceAccessTest', 'ImStreamingConfigurationTest', 'ExternalAgentServicesSchemaPostgresTest', 'BiApplicationContextSmokeTest'}
    required = NATIVE_REQUIRED | (required if scope == 'all' else set())
    for path in reports:
        suite = ET.parse(path).getroot()
        for key in totals:
            totals[key] += int(suite.get(key, 0))
        qualified_name = suite.get('name', '')
        name = qualified_name.split('.')[-1]
        skipped_cases = [case for case in suite.findall('testcase') if case.find('skipped') is not None]
        if name in required:
            if int(suite.get('tests', 0)) == 0 or int(suite.get('skipped', 0)) or skipped_cases:
                raise SystemExit('Required isolated regression missing/skipped: ' + name)
            required.remove(name)
        uses_container = qualified_name.split('$')[0] in containers
        allowed_external_skips = 0
        for case in skipped_cases:
            skipped = case.find('skipped')
            raw_reason = skipped.get('message', '').strip() or (skipped.text or '').strip()
            reason = raw_reason.splitlines()[0] if raw_reason else '(no reason recorded)'
            kind = skip_kind(case, reason)
            print(kind, case.get('classname'), case.get('name'), reason)
            if uses_container:
                if kind != 'SKIPPED_EXTERNAL_LIVE':
                    raise SystemExit('Container fixture skipped: ' + qualified_name)
                allowed_external_skips += 1
        # A summary-only skip cannot disappear because its testcase or reason was omitted.
        if uses_container and int(suite.get('skipped', 0)) != allowed_external_skips:
            raise SystemExit('Container fixture skipped: ' + qualified_name)
    if required:
        raise SystemExit('Missing required fresh suites: ' + ','.join(sorted(required)))
    print('Fresh Surefire totals:', totals)
    if totals['failures'] or totals['errors']:
        raise SystemExit('Failed backend evidence')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=Path(__file__).resolve().parent.parent)
    parser.add_argument('--since-marker', type=Path, required=True)
    parser.add_argument('--reports-root', type=Path, help='Optional retained XML snapshot, not a new test run')
    parser.add_argument('--scope', choices=('all', 'agent'), default='all')
    args = parser.parse_args()
    check_reports(args.root, args.since_marker, args.reports_root, args.scope)


if __name__ == '__main__':
    main()
