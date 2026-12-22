"""Behavior tests execute the same classifier used by the acceptance shell script."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

CLASSIFIER = Path(__file__).resolve().parents[1] / 'check_im_agent_reports.py'
REQUIRED = ('ImUnattendedRecoveryTest', 'ImSseLifecyclePostgresTest', 'JdbcImOperationalQueryTest',
            'ImStreamingFlowTest', 'ImProductionFlowTest', 'AgentEvaluationPortTest', 'ImAgentSourceAccessTest', 'ImStreamingConfigurationTest', 'ExternalAgentServicesSchemaPostgresTest', 'BiApplicationContextSmokeTest')
NATIVE_REQUIRED = ('AgentScopeHostRecoveryTest', 'AgentScopeNativeExecutionTest', 'AgentScopeNativeApprovalTest', 'AgentScopeLeaseConcurrencyTest', 'AgentScopeStatePersistenceTest', 'AgentScopeTurnCommitTest', 'AgentScopeContextLineageTest', 'AgentScopeToolApprovalTest', 'AgentScopeModelGovernanceTest', 'AgentScopeOutputPersistenceTest', 'AgentScopeResultAcceptanceTest', 'AgentScopeAssemblyTest', 'AgentScopeNativeInputTest', 'AgentScopeHostLifecycleTest', 'CurrentPlatformSchemaPostgresTest', 'AgentRuntimePhaseOneAcceptanceTest')
REQUIRED = REQUIRED + NATIVE_REQUIRED
EXTERNAL = (
    ('io.saasforge.notification.adapter.channel.email.NeteaseEnterpriseEmailLiveTest',
     'sendsEmailThroughNotificationApplicationChain',
     'Environment variable [NOTIFICATION_EMAIL_LIVE_TEST] does not exist'),
    ('io.saasforge.sandbox.opensandbox.integration.OpenSandboxDockerRuntimeSmokeTest',
     'javaSdkServerDockerAndSessionRuntimeSurviveServerRestartWithoutScopeLeakage',
     'Environment variable [OPEN_SANDBOX_REAL_TEST] does not exist'),
    ('io.saasforge.sandbox.opensandbox.OpenSandboxProtocolDriftGateTest',
     'reviewedServerCommitStillPublishesPinnedSpecifications',
     'Environment variable [OPEN_SANDBOX_PROTOCOL_LIVE_TEST] does not exist'),
)


class ReportClassifierTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.marker = self.root / 'marker'
        self.marker.touch()
        self.reports = self.root / 'backend/fixture/target/surefire-reports'
        self.reports.mkdir(parents=True)
        for name in REQUIRED:
            self.suite('example.' + name)

    def source(self, name, container=True):
        package, simple = name.rsplit('.', 1)
        path = self.root / 'backend/fixture/src/test/java' / Path(*package.split('.')) / (simple + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text('package ' + package + ';\n' + ('@Testcontainers\n' if container else '')
                        + 'class ' + simple + ' {}\n')

    def suite(self, name, cases=None, **counts):
        cases = cases or [('passes', None, '')]
        root = ET.Element('testsuite', name=name, tests=str(len(cases)), failures='0', errors='0',
                          skipped=str(sum(message is not None for _, message, _ in cases)))
        root.attrib.update({key: str(value) for key, value in counts.items()})
        for method, message, text in cases:
            case = ET.SubElement(root, 'testcase', classname=name, name=method)
            if message is not None:
                ET.SubElement(case, 'skipped', message=message).text = text
        path = self.reports / ('TEST-' + name + '.xml')
        ET.ElementTree(root).write(path, encoding='unicode')
        return path

    def classify(self):
        return subprocess.run([sys.executable, str(CLASSIFIER), '--root', str(self.root),
                               '--since-marker', str(self.marker)], text=True,
                              stdout=subprocess.PIPE, stderr=subprocess.STDOUT)

    def test_nonrequired_container_rejects_each_skip_reason(self):
        name = 'example.ExternalAgentSourceContextTest'
        self.source(name)
        for message, text in [('Docker unavailable', ''), ('Assumption failed: fixture disabled', ''),
                              ('', 'Assumption failed: no isolated runtime')]:
            with self.subTest(message=message, text=text):
                self.suite(name, [('actualContext', message, text)])
                result = self.classify()
                self.assertNotEqual(0, result.returncode, result.stdout)
                self.assertIn('Container fixture skipped', result.stdout)
                self.assertIn(message or text, result.stdout)

    def test_nested_container_skip_cannot_hide_behind_nested_name(self):
        self.source('example.ContainerOuterTest')
        self.suite('example.ContainerOuterTest$Nested', [('nestedContext', 'disabled intentionally', '')])
        self.assertNotEqual(0, self.classify().returncode)

    def test_inherited_container_skips_are_rejected_without_annotation_on_child(self):
        self.source('base.ContainerBase')
        cases = (
            ('base.Middle', 'class Middle extends ContainerBase {}'),
            ('child.ImportedChild', 'import base.Middle; class ImportedChild extends Middle {}'),
            ('child.QualifiedChild', 'class QualifiedChild extends base.Middle {}'),
            ('child.WildcardChild', 'import base.*; class WildcardChild extends Middle {}'),
        )
        for name, declaration in cases:
            package, simple = name.rsplit('.', 1)
            path = self.root / 'backend/fixture/src/test/java' / Path(*package.split('.')) / (simple + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text('package ' + package + ';\n' + declaration + '\n')
            with self.subTest(name=name):
                report = self.suite(name, [('inheritedFixture', 'Assumption failed: disabled fixture', '')])
                result = self.classify()
                self.assertNotEqual(0, result.returncode, result.stdout)
                self.assertIn('Container fixture skipped', result.stdout)
                report.unlink()

    def test_container_suite_skip_total_without_case_is_rejected(self):
        self.source('example.OtherContainerTest')
        self.suite('example.OtherContainerTest', skipped=1)
        self.assertNotEqual(0, self.classify().returncode)

    def test_explicit_external_inventory_includes_current_e2b_smoke(self):
        app = EXTERNAL[0][0]
        self.source(app)
        self.suite(app, [(method, reason, '') for name, method, reason in EXTERNAL if name == app])
        for name, method, reason in EXTERNAL[1:]:
            self.source(name, container=False)
            self.suite(name, [(method, reason, '')])
        self.suite('io.saasforge.sandbox.e2b.integration.E2bRealSmokeTest',
                   [('skippedUnlessExplicitlyEnabled', '',
                     'org.opentest4j.TestAbortedException: Assumption failed: E2B real smoke is disabled by default\nstack')])
        result = self.classify()
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertEqual(4, result.stdout.count('SKIPPED_EXTERNAL_LIVE'))
        self.assertIn('Assumption failed: E2B real smoke is disabled by default', result.stdout)
        self.assertIn("'skipped': 4", result.stdout)

    def test_external_container_exception_does_not_allow_docker_or_arbitrary_skip(self):
        name, method, _ = EXTERNAL[0]
        self.source(name)
        for reason in ('Docker unavailable', 'maintenance assumption'):
            with self.subTest(reason=reason):
                self.suite(name, [(method, reason, '')])
                self.assertNotEqual(0, self.classify().returncode)

    def test_required_suite_skip_and_missing_suite_fail(self):
        path = self.suite('example.ImStreamingFlowTest', [('stream', 'arbitrary reason', '')])
        self.assertNotEqual(0, self.classify().returncode)
        path.unlink()
        self.assertIn('Missing required fresh suites', self.classify().stdout)

    def test_native_runtime_evidence_is_mandatory(self):
        (self.reports / 'TEST-example.AgentScopeHostRecoveryTest.xml').unlink()
        result = self.classify()
        self.assertNotEqual(0, result.returncode, result.stdout)
        self.assertIn('AgentScopeHostRecoveryTest', result.stdout)

    def test_external_evaluation_contract_evidence_is_mandatory(self):
        (self.reports / 'TEST-example.AgentEvaluationPortTest.xml').unlink()
        result = self.classify()
        self.assertNotEqual(0, result.returncode, result.stdout)
        self.assertIn('AgentEvaluationPortTest', result.stdout)

    def test_reported_failure_and_error_fail(self):
        for kind in ('failures', 'errors'):
            with self.subTest(kind=kind):
                self.suite('example.OtherTest', **{kind: 1})
                result = self.classify()
                self.assertNotEqual(0, result.returncode)
                self.assertIn('Failed backend evidence', result.stdout)

    def test_no_fresh_report_fails(self):
        os.utime(self.marker, (4102444800, 4102444800))
        result = self.classify()
        self.assertNotEqual(0, result.returncode)
        self.assertIn('No fresh Surefire evidence', result.stdout)

    def test_executed_nonrequired_container_is_accepted(self):
        self.source('example.ExternalAgentSourceContextTest')
        self.suite('example.ExternalAgentSourceContextTest')
        result = self.classify()
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertIn(f"'tests': {len(REQUIRED) + 1}", result.stdout)


if __name__ == '__main__':
    unittest.main()
