"""Initialization failures cannot leave executing work outside runtime ownership."""
import os
import signal
import subprocess
import sys
import time

import pytest

from saasforge_sandbox_runtime import processes
from saasforge_sandbox_runtime.security import RuntimeFailure
from saasforge_sandbox_runtime.state import RuntimeStateStore


def test_process_start_rejects_removed_env_alias_before_launch(tmp_path):
    store = RuntimeStateStore(tmp_path / 'runtime')
    workspace = tmp_path / 'workspace'
    workspace.mkdir()
    session = {'sandbox_id': '7001', 'workspace_path': str(workspace), 'execution_json': '{}'}

    with pytest.raises(RuntimeFailure) as failure:
        processes.start_process(store, session, {
            'executable': sys.executable,
            'args': ['-c', 'print("must not run")'],
            'env': {'MODE': 'legacy'},
        }, '8199')

    assert failure.value.code == 'SANDBOX_PROCESS_REQUEST_INVALID'
    assert 'payload.env' in failure.value.safe_message
    assert store.process('7001', '8199') is None


@pytest.mark.parametrize('stage', ['spool', 'persistence', 'reader', 'reader_open', 'reader_thread', 'timer'])
@pytest.mark.parametrize('pty', [False, True])
def test_startup_failure_cleans_process_handles_and_never_reports_success(tmp_path, monkeypatch, stage, pty):
    store = RuntimeStateStore(tmp_path / 'runtime')
    workspace = tmp_path / 'workspace'
    workspace.mkdir()
    session = {'sandbox_id': '7001', 'workspace_path': str(workspace), 'execution_json': '{}'}
    spawned = []
    original_popen = subprocess.Popen

    class TrackedProcess(original_popen):
        supervised = False

        def __init__(self, *args, **kwargs):
            super().__init__(*args, **kwargs)
            spawned.append(self)

        def wait_supervised(self, timeout=None):
            self.supervised = True
            return self.wait(timeout=timeout)

    monkeypatch.setattr(processes.subprocess, 'Popen', TrackedProcess)
    original_save = store.save_process
    original_spool = processes._spool
    original_touch = type(workspace).touch
    original_open = type(workspace).open
    original_thread_start = processes.threading.Thread.start
    calls = []
    timers = []

    def fail_save(record):
        calls.append(record.copy())
        if len(calls) == 1:
            raise OSError('injected metadata failure')
        return original_save(record)

    def fail_touch(path, *args, **kwargs):
        if path.name == 'stdout.log':
            raise OSError('injected spool failure')
        return original_touch(path, *args, **kwargs)

    def fail_reader(*args, **kwargs):
        if pty or calls:
            raise RuntimeError('injected reader initialization failure')
        calls.append('reader')
        return original_spool(*args, **kwargs)

    def fail_open(path, *args, **kwargs):
        if path.name == 'stdout.log' and args and args[0] == 'ab':
            raise OSError('injected reader file open failure')
        return original_open(path, *args, **kwargs)

    def fail_thread_start(thread):
        if thread.name.startswith('sandbox-7001-'):
            raise RuntimeError('injected reader thread start failure')
        return original_thread_start(thread)

    class FailingTimer:
        def __init__(self, *_args, **_kwargs):
            self.cancelled = False
            timers.append(self)

        def start(self):
            raise RuntimeError('injected timer initialization failure')

        def cancel(self):
            self.cancelled = True

    if stage == 'spool':
        monkeypatch.setattr(type(workspace), 'touch', fail_touch)
    elif stage == 'persistence':
        monkeypatch.setattr(store, 'save_process', fail_save)
    elif stage == 'reader':
        monkeypatch.setattr(processes, '_spool', fail_reader)
    elif stage == 'reader_open':
        monkeypatch.setattr(type(workspace), 'open', fail_open)
    elif stage == 'reader_thread':
        monkeypatch.setattr(processes.threading.Thread, 'start', fail_thread_start)
    else:
        monkeypatch.setattr(processes.threading, 'Timer', FailingTimer)

    try:
        with pytest.raises(Exception) as failure:
            processes.start_process(store, session, {
                'executable': sys.executable,
                'args': ['-c', "import pathlib,time;time.sleep(.3);pathlib.Path('escaped').write_text('bad');time.sleep(10)"],
                'pty': pty, 'limits': {'timeoutSeconds': .1},
            }, '8200')
        assert all(process.poll() is not None for process in spawned), 'untracked user process survived startup failure'
        assert all(process.supervised for process in spawned), 'root supervisor cleanup was not awaited'
        assert all(handle is None or handle.closed for process in spawned for handle in (process.stdin, process.stdout, process.stderr))
        assert all(timer.cancelled for timer in timers)
        assert (str(store.root), '7001', '8200') not in processes.PROCESS_REGISTRY
        assert (str(store.root), '7001', '8200') not in processes.PROCESS_RUNTIME
        time.sleep(.35)
        assert not (workspace / 'escaped').exists()
        assert isinstance(failure.value, RuntimeFailure)
        assert failure.value.code == 'SANDBOX_PROCESS_START_FAILED'
        record = store.process('7001', '8200')
        if record is not None:
            assert record['status'] == 'FAILED'
    finally:
        for process in spawned:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGKILL)
            process.wait(timeout=5)
            for handle in (process.stdin, process.stdout, process.stderr):
                if handle is not None:
                    handle.close()
        processes.PROCESS_REGISTRY.pop((str(store.root), '7001', '8200'), None)
        processes.PROCESS_RUNTIME.pop((str(store.root), '7001', '8200'), None)


def test_unconfirmed_supervisor_cleanup_is_unknown_not_failed_or_successful(tmp_path, monkeypatch):
    store = RuntimeStateStore(tmp_path / 'runtime')
    workspace = tmp_path / 'workspace'
    workspace.mkdir()
    session = {'sandbox_id': '7001', 'workspace_path': str(workspace), 'execution_json': '{}'}
    spawned = []
    original_popen = subprocess.Popen

    class UnconfirmedProcess(original_popen):
        def __init__(self, *args, **kwargs):
            super().__init__(*args, **kwargs)
            spawned.append(self)

        def wait_supervised(self, timeout=None):
            self.wait(timeout=timeout)
            raise RuntimeFailure('SANDBOX_PROCESS_CLEANUP_FAILED', 'injected supervision error')

    def fail_reader(*_args, **_kwargs):
        raise OSError('injected initialization failure')

    monkeypatch.setattr(processes.subprocess, 'Popen', UnconfirmedProcess)
    monkeypatch.setattr(processes, '_spool', fail_reader)
    with pytest.raises(RuntimeFailure) as failure:
        processes.start_process(store, session, {
            'executable': sys.executable, 'args': ['-c', 'import time;time.sleep(10)'],
        }, '8200')
    assert failure.value.code == 'SANDBOX_PROCESS_CLEANUP_FAILED'
    assert failure.value.category == 'ACCEPTANCE_UNKNOWN'
    assert all(process.poll() is not None for process in spawned)
    assert (str(store.root), '7001', '8200') not in processes.PROCESS_REGISTRY
    assert (str(store.root), '7001', '8200') not in processes.PROCESS_RUNTIME
    record = store.process('7001', '8200')
    assert record['status'] == 'UNKNOWN' and record['exit_code'] is None
