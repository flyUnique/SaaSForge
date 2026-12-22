#!/usr/bin/env python3
"""Drive CredentialOAuthHttpsLiveTest's temporary HTTPS fixture using the project's Playwright."""
import argparse
import json
import os
from pathlib import Path
import stat
import subprocess
import tempfile
import re
import uuid

ROOT = Path(__file__).resolve().parent.parent
TEMPLATE = ROOT / "scripts/credential_oauth_browser.template.js"
CHROME = Path("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
PROJECT_RUNNER = """
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const project = require('node:module').createRequire(join(process.cwd(), 'admin-web/package.json'));
const { chromium } = project('@playwright/test');
const { metadata, options } = JSON.parse(readFileSync(0, 'utf8'));
(async () => {
  const browser = await chromium.launch(options.launchOptions);
  let result;
  try {
    const context = await browser.newContext(options.contextOptions);
    result = await scenario(metadata)(await context.newPage());
  } finally {
    await browser.close();
  }
  // A Playwright timer can outlive Chromium. Exit only after the complete result is flushed.
  process.stdout.write(JSON.stringify(result), error => process.exit(error ? 1 : process.exitCode ?? 0));
})().catch(() => process.exit(1));
"""


def load_metadata(ready, console_dir):
    info = ready.lstat()
    if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
        raise ValueError("Expected a private controlled HTTPS fixture file")
    metadata = json.loads(ready.read_text())
    if not isinstance(metadata, dict):
        raise ValueError("Expected controlled HTTPS fixture metadata")
    port = metadata.get("port")
    issuer = re.fullmatch(r"https://as\.oauth\.test:([1-9][0-9]{0,4})", str(metadata.get("issuer")))
    if not (type(port) is int and 0 < port <= 65535 and issuer and int(issuer.group(1)) <= 65535
            and metadata.get("origin") == f"https://console.saasforge.test:{port}"
            and metadata.get("account") == "admin" and str(metadata.get("password")).startswith("Synthetic-")):
        raise ValueError("Expected the controlled HTTPS fixture created by CredentialOAuthHttpsLiveTest")
    metadata.pop("consoleAssets", None)
    if console_dir is not None:
        console = console_dir.resolve(strict=True)
        if not (console / "index.html").is_file() or not (console / "assets").is_dir():
            raise ValueError("Build the console before passing --console-dir")
        metadata["consoleAssets"] = str(console)
    return metadata


def expected_result(console):
    return {
        "consoleAuthorization": console, "query": "SUCCEEDED", "formPost": "SUCCEEDED",
        "crossSitePostInitialCookie": False, "originalInitiatorRace": "DENIED_WITHOUT_COOKIE_CLEAR",
        "otherBrowser": "FAILED_BROWSER_MISMATCH",
        "clientCredentialModes": {"browser-basic": 204, "browser-post": 204, "browser-jwt": 204},
        "protectedResource": 204, "refreshAfterExpiry": 204, "refreshLoss": "REAUTH_REQUIRED",
        "unifiedScannerCompleted": True, "reauthorizedResource": 204, "revokedResource": "DENIED",
    }


def run_project(directory, options, metadata):
    # Only repository code is written to disk. The synthetic account travels over stdin.
    script = directory / "check.cjs"
    script.write_text("const scenario = __CONTROLLED_FIXTURE_METADATA__ => (\n" + TEMPLATE.read_text()
                      + "\n);\n" + PROJECT_RUNNER)
    return subprocess.run(["node", str(script)], cwd=ROOT, capture_output=True, text=True, timeout=240,
                          input=json.dumps({"options": options, "metadata": metadata}))


def run_cli(directory, options, metadata, output, cli):
    config = directory / "config.json"
    config.write_text(json.dumps({"browser": {"browserName": "chromium", "isolated": True, **options},
                                  "outputDir": str(output)}))
    script = directory / "check.js"
    with open(script, "x", opener=lambda path, flags: os.open(path, flags, 0o600)) as file:
        file.write(TEMPLATE.read_text().replace("__CONTROLLED_FIXTURE_METADATA__", json.dumps(metadata)))
    command = [str(cli.resolve(strict=True)), "-s=credential-oauth-" + uuid.uuid4().hex[:10]]

    def invoke(action, *args, timeout=60):
        return subprocess.run([*command, action, *args], cwd=ROOT, capture_output=True, text=True, timeout=timeout)

    try:
        if invoke("open", "about:blank", "--config=" + str(config)).returncode:
            raise RuntimeError("Controlled browser could not start")
        checked = invoke("run-code", "--filename=" + str(script), timeout=180)
        lines = checked.stdout.splitlines()
        if len(lines) < 2 or lines[0] != "### Result":
            raise RuntimeError("Missing controlled browser result")
        checked.stdout = lines[1]
        return checked
    finally:
        invoke("close", timeout=30)


def verify(ready, output, *, console_dir, executable, cli):
    metadata = load_metadata(ready, console_dir)
    marker = Path(str(ready) + ".done")
    if marker.exists():
        raise ValueError("This controlled HTTPS fixture is already complete")
    launch = {"args": ["--host-resolver-rules=MAP console.saasforge.test 127.0.0.1,MAP as.oauth.test 127.0.0.1",
                       "--no-proxy-server"]}
    if executable is not None:
        launch["executablePath"] = str(executable.resolve(strict=True))
    options = {"launchOptions": launch, "contextOptions": {"ignoreHTTPSErrors": True}}
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="saasforge-oauth-browser-") as directory:
        if cli:
            checked = run_cli(Path(directory), options, metadata, output, cli)
        else:
            checked = run_project(Path(directory), options, metadata)
    if checked.returncode:
        raise RuntimeError("Controlled browser failed. Check the browser, project dependencies and fixture")
    try:
        result = json.loads(checked.stdout)
    except json.JSONDecodeError:
        raise RuntimeError("Invalid controlled browser result") from None
    if json.dumps(result, sort_keys=True) != json.dumps(expected_result(console_dir is not None), sort_keys=True):
        raise RuntimeError("Controlled browser result did not match the expected lifecycle")
    if load_metadata(ready, console_dir) != metadata:
        raise RuntimeError("Controlled HTTPS fixture changed while verification was running")
    (output / "verification.json").write_text(json.dumps({
        "fixture": "controlled HTTPS + PostgreSQL + actual IAM and native worker",
        "browser": "isolated Chrome via playwright-cli" if cli else "isolated Chromium via project Playwright",
        "result": result,
        "raceControl": "AS redirect and callback response paused only for the race; ordinary query and form_post use automatic browser navigation",
    }, indent=2) + "\n")
    with marker.open("x") as file:
        file.write("verified\n")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ready", type=Path)
    parser.add_argument("--playwright-cli", type=Path, help="Use this Playwright CLI wrapper instead of admin-web")
    parser.add_argument("--console-dir", type=Path, help="Serve the built console from this directory during the browser check")
    parser.add_argument("--browser", type=Path, default=os.environ.get("PW_CHROMIUM_EXECUTABLE_PATH")
                        or (CHROME if CHROME.is_file() else None))
    args = parser.parse_args()
    try:
        result = verify(args.ready, ROOT / "output/playwright/credential-oauth", console_dir=args.console_dir,
                        executable=args.browser, cli=args.playwright_cli)
    except (ValueError, RuntimeError) as error:
        parser.error(str(error))
    except (OSError, subprocess.TimeoutExpired):
        parser.error("Could not access or finish the controlled HTTPS fixture. Check paths, Node and the running test")
    print(json.dumps(result))


if __name__ == "__main__":
    main()
