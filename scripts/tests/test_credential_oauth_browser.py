import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

from scripts import check_credential_oauth_browser as browser


class CredentialOAuthBrowserTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)
        self.ready = self.directory / "ready"
        self.metadata = {"origin": "https://console.saasforge.test:14321", "port": 14321,
                         "issuer": "https://as.oauth.test:14322", "account": "admin",
                         "password": "Synthetic-local", "consoleAssets": "/ignored"}
        self.ready.write_text(json.dumps(self.metadata))
        self.ready.chmod(0o600)

    def test_fixture_restrictions_are_enforced_even_with_python_optimization(self):
        for field, value in (("origin", "https://console.saasforge.test:12345"),
                             ("issuer", "https://as.oauth.test:14322/other"),
                             ("account", "other"), ("password", "wrong")):
            with self.subTest(field=field):
                self.ready.write_text(json.dumps({**self.metadata, field: value}))
                result = subprocess.run([sys.executable, "-BO", str(Path(browser.__file__)), str(self.ready)],
                                        capture_output=True, text=True, timeout=10)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("controlled HTTPS fixture", result.stderr)
                self.assertNotIn(self.metadata["password"], result.stderr)
                self.assertFalse(Path(str(self.ready) + ".done").exists())

    def test_rejects_shared_files_and_only_serves_explicit_console_assets(self):
        self.ready.chmod(0o644)
        with self.assertRaises(ValueError):
            browser.load_metadata(self.ready, None)
        self.ready.chmod(0o600)
        self.assertNotIn("consoleAssets", browser.load_metadata(self.ready, None))
        with self.assertRaises(ValueError):
            browser.load_metadata(self.ready, self.directory)
        (self.directory / "assets").mkdir()
        (self.directory / "index.html").touch()
        self.assertEqual(browser.load_metadata(self.ready, self.directory)["consoleAssets"], str(self.directory.resolve()))

    def test_project_launcher_keeps_fixture_out_of_arguments_and_source(self):
        def check(command, **kwargs):
            self.assertEqual(Path(command[0]).name, "node")
            source = Path(command[1]).read_text()
            self.assertIn("@playwright/test", source)
            self.assertNotIn(self.metadata["password"], source + repr(command))
            self.assertIn(self.metadata["password"], kwargs["input"])
            return subprocess.CompletedProcess(command, 0, json.dumps(browser.expected_result(False)))

        with patch.object(browser.subprocess, "run", side_effect=check) as execute:
            browser.verify(self.ready, self.directory, console_dir=None, executable=None, cli=None)
        self.assertEqual(execute.call_count, 1)
        self.assertTrue(Path(str(self.ready) + ".done").is_file())
        summary = (self.directory / "verification.json").read_text()
        self.assertNotIn(self.metadata["password"], summary)
        self.assertTrue(json.loads(summary)["result"]["unifiedScannerCompleted"])

    def run_project_stub(self, failure=None):
        # Leave a timer alive after Chromium closes. Waiting for it is a launcher failure.
        module = self.directory / "admin-web/node_modules/@playwright/test"
        module.mkdir(parents=True)
        (module / "index.js").write_text("""
            exports.chromium = { launch: async ({failure}) => ({
                newContext: async () => ({newPage: async () => ({failure})}),
                async close() {
                    await require('node:fs/promises').writeFile('closed', 'yes');
                    setTimeout(() => process.exit(91), 3000);
                    if (failure === 'close') throw new Error('close failed');
                }
            }) };
        """)
        template = self.directory / "scenario.js"
        template.write_text("""
            async page => {
                if (page.failure === 'scenario') throw new Error('scenario failed');
                return {payload: 'x'.repeat(256 * 1024)};
            }
        """)
        with patch.object(browser, "ROOT", self.directory), patch.object(browser, "TEMPLATE", template):
            result = browser.run_project(self.directory, {"launchOptions": {"failure": failure}}, {})
        self.assertEqual((self.directory / "closed").read_text(), "yes")
        return result

    def test_project_runner_flushes_the_whole_result_before_exiting(self):
        result = self.run_project_stub()
        self.assertEqual(result.returncode, 0)
        self.assertEqual(json.loads(result.stdout), {"payload": "x" * (256 * 1024)})

    def test_project_runner_closes_the_browser_after_scenario_failure(self):
        result = self.run_project_stub("scenario")
        self.assertEqual((result.returncode, result.stdout, result.stderr), (1, "", ""))

    def test_project_runner_never_reports_success_on_close_failure(self):
        result = self.run_project_stub("close")
        self.assertEqual(result.returncode, 1)
        self.assertEqual(len(result.stdout), 0)
        self.assertEqual(result.stderr, "")

    def test_mismatch_never_confirms_the_fixture_or_prints_browser_output(self):
        for value in ("invalid", "{}", json.dumps({**browser.expected_result(False), "revokedResource": "ALLOWED"}),
                      json.dumps({**browser.expected_result(False), "crossSitePostInitialCookie": 0})):
            with self.subTest(result=value), patch.object(
                browser.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, value, self.metadata["password"])
            ):
                with self.assertRaises(RuntimeError) as caught:
                    browser.verify(self.ready, self.directory, console_dir=None, executable=None, cli=None)
                self.assertNotIn(self.metadata["password"], str(caught.exception))
                self.assertFalse(Path(str(self.ready) + ".done").exists())
                self.assertFalse((self.directory / "verification.json").exists())

    def test_valid_result_cannot_confirm_a_different_or_completed_fixture(self):
        def replace_fixture(command, **kwargs):
            self.ready.write_text(json.dumps({**self.metadata, "password": "Synthetic-replaced"}))
            return subprocess.CompletedProcess(command, 0, json.dumps(browser.expected_result(False)))

        marker = Path(str(self.ready) + ".done")
        with patch.object(browser.subprocess, "run", side_effect=replace_fixture) as execute:
            with self.assertRaisesRegex(RuntimeError, "fixture changed"):
                browser.verify(self.ready, self.directory, console_dir=None, executable=None, cli=None)
            self.assertFalse(marker.exists())
            self.assertFalse((self.directory / "verification.json").exists())
            marker.touch()
            with self.assertRaisesRegex(ValueError, "already complete"):
                browser.verify(self.ready, self.directory, console_dir=None, executable=None, cli=None)
            self.assertEqual(execute.call_count, 1)

    def test_explicit_cli_is_closed_even_when_result_is_incomplete(self):
        calls = []

        def run(command, **kwargs):
            calls.append(command[2])
            if command[2] == "run-code":
                script = Path(command[3].split("=", 1)[1])
                self.assertEqual(os.stat(script).st_mode & 0o077, 0)
                return subprocess.CompletedProcess(command, 0, "### Result\n")
            return subprocess.CompletedProcess(command, 0, "")

        with patch.object(browser.subprocess, "run", side_effect=run):
            with self.assertRaises(RuntimeError):
                browser.verify(self.ready, self.directory, console_dir=None, executable=None, cli=Path(sys.executable))
        self.assertEqual(calls, ["open", "run-code", "close"])
        self.assertFalse(Path(str(self.ready) + ".done").exists())
