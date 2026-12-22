"""Fixed root-auth envd entry point. First stdin line is trusted configuration."""
import base64
import errno
import hashlib
import json
import os
import pathlib
import stat
import sys
import tempfile


FILES = frozenset({
    "process_runner.py", "process_control.py", "process_state.py", "runtime_guard.py",
    *["saasforge_sandbox_runtime/" + name + ".py" for name in
      ("__init__", "launcher", "cpu", "security", "output")],
})
ROOT = pathlib.Path("/run/saasforge-e2b")


def trusted_directory(path, mode):
    try:
        path.mkdir(mode=mode)
        path.chmod(mode)
    except FileExistsError:
        pass
    info = path.lstat()
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != 0 or stat.S_IMODE(info.st_mode) != mode:
        raise ValueError("untrusted helper directory")


def main():
    if os.geteuid() != 0:
        raise ValueError("root bootstrap required")
    os.umask(0o066)
    line = sys.stdin.buffer.readline(2 * 1024 * 1024 + 1)
    if len(line) > 2 * 1024 * 1024 or not line.endswith(b"\n"):
        raise ValueError("invalid bootstrap packet")
    packet = json.loads(line)
    if packet.get("action") not in {"start", "control"} or set(packet.get("files", {})) != FILES:
        raise ValueError("invalid bootstrap manifest")
    if not isinstance(packet.get("request"), dict):
        raise ValueError("invalid bootstrap request")
    contents = {name: base64.b64decode(value, validate=True) for name, value in packet["files"].items()}
    if any(len(value) > 262144 for value in contents.values()):
        raise ValueError("oversized helper")
    trusted_directory(ROOT, 0o711)
    trusted_directory(ROOT / "processes", 0o700)
    trusted_directory(ROOT / "helpers", 0o711)
    digest = hashlib.sha256()
    for name in sorted(contents):
        digest.update(name.encode() + b"\0" + contents[name] + b"\0")
    target = ROOT / "helpers" / digest.hexdigest()
    if not target.exists():
        temporary = pathlib.Path(tempfile.mkdtemp(prefix=".install-", dir=target.parent))
        try:
            (temporary / "saasforge_sandbox_runtime").mkdir(mode=0o700)
            for name, content in contents.items():
                (temporary / name).write_bytes(content)
                (temporary / name).chmod(0o555 if name == "runtime_guard.py" else 0o600)
            temporary.chmod(0o711)
            try:
                temporary.rename(target)
            except OSError as exc:
                if exc.errno not in (errno.EEXIST, errno.ENOTEMPTY):
                    raise
                # A concurrent, identical root bootstrap won installation.
        finally:
            if temporary.exists():
                import shutil
                shutil.rmtree(temporary)
    trusted_directory(target, 0o711)
    for name, content in contents.items():
        path = target / name
        info = path.lstat()
        if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o022 or path.read_bytes() != content:
            raise ValueError("untrusted installed helper")
    sys.path.insert(0, str(target))
    if packet["action"] == "start":
        from process_runner import main as run
    else:
        from process_control import main as run
    return run(packet["request"])


if __name__ == "__main__":
    try:
        result = main()
    except Exception:
        print(json.dumps({"error": "SANDBOX_TEMPLATE_UNAVAILABLE"}), flush=True)
        result = 125
    # Main has drained output, reaped descendants and committed final state.
    # Do not let daemon-thread interpreter finalization override that result.
    sys.stdout.flush()
    sys.stderr.flush()
    os._exit(result)
