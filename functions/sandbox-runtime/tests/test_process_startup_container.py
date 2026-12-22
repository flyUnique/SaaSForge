"""Opt-in source-mounted Linux tests for the runtime's fail-closed launch gate."""
import os
import pathlib
import subprocess

import pytest


RUNTIME = pathlib.Path(__file__).resolve().parents[1]
IMAGE = os.environ.get('SANDBOX_AUDIT_IMAGE')
pytestmark = pytest.mark.skipif(not IMAGE, reason='real sandbox Docker audit image required')

PRELUDE = r'''
import base64,json,os,pathlib,signal,sys,time,threading
sys.path.insert(0,'/audit-runtime/src')
from saasforge_sandbox_runtime import processes
from saasforge_sandbox_runtime.launcher import ProcessLauncher
from saasforge_sandbox_runtime.security import RuntimeFailure
from saasforge_sandbox_runtime.state import RuntimeStateStore
os.environ['SANDBOX_EXECUTION_BACKEND']='session-instance'
store=RuntimeStateStore(pathlib.Path('/private-state'))
workspace=pathlib.Path('/workspace')
workspace.mkdir(mode=0o700)
session={'sandbox_id':'7001','workspace_path':str(workspace),'execution_json':json.dumps({
    'runtimeUid':60000,'runtimeGid':60000,'policy':{'networkAllowed':False,'backgroundProcessAllowed':True}})}
spawned=[]
class AuditExecution:
    def __init__(self,uid,gid):
        self.launcher=ProcessLauncher(uid,gid,guard_path='/audit-runtime/runtime_guard.py')
    def launch(self,spec,**stdio):
        p=self.launcher.launch(spec,**stdio)
        spawned.append(p)
        return p
processes.SessionInstanceExecution=AuditExecution
def start(code,pty):
    return processes.start_process(store,session,{'executable':'/usr/local/bin/python3',
        'args':['-c',code],'pty':pty,'limits':{'timeoutSeconds':5,'cpuCount':1}},'8200')
def assert_no_children():
    children=pathlib.Path('/proc/self/task/'+str(os.getpid())+'/children').read_text().strip()
    assert not children,children
'''


def probe(body):
    result = subprocess.run([
        'docker', 'run', '--rm', '--network=none', '--cpus=1',
        '-v', f'{RUNTIME}:/audit-runtime:ro', '--entrypoint', '/usr/local/bin/python3',
        IMAGE, '-c', PRELUDE + body,
    ], capture_output=True, text=True, timeout=25)
    assert result.returncode == 0, result.stderr + result.stdout


@pytest.mark.parametrize('stage', ['spool', 'persistence', 'reader_open', 'reader_thread', 'timer', 'guard_died'])
@pytest.mark.parametrize('pty', [False, True])
def test_failed_initialization_never_releases_background_user_code_and_reaps_guard(stage, pty):
    probe(f'stage={stage!r}\npty={pty!r}\n' + r'''
original_save=store.save_process
original_touch=pathlib.Path.touch
original_open=pathlib.Path.open
original_thread_start=threading.Thread.start
timers=[]
calls=[]
def fault():
    # Give the real guard time to reach its ready/gate boundary.
    time.sleep(.15)
    raise OSError('injected initialization failure')
def save(record):
    calls.append(record.copy())
    if len(calls)==1:
        if stage=='guard_died':
            os.kill(spawned[0].pid,signal.SIGKILL)
        fault()
    return original_save(record)
def touch(path,*args,**kwargs):
    if path.name=='stdout.log':fault()
    return original_touch(path,*args,**kwargs)
def open_file(path,*args,**kwargs):
    if path.name=='stdout.log' and args and args[0]=='ab':fault()
    return original_open(path,*args,**kwargs)
def thread_start(thread):
    if thread.name.startswith('sandbox-7001-'):fault()
    return original_thread_start(thread)
class Timer:
    def __init__(self,*args,**kwargs):
        self.cancelled=False
        timers.append(self)
    def start(self):fault()
    def cancel(self):self.cancelled=True
if stage=='spool':pathlib.Path.touch=touch
elif stage in ('persistence','guard_died'):store.save_process=save
elif stage=='reader_open':pathlib.Path.open=open_file
elif stage=='reader_thread':threading.Thread.start=thread_start
else:threading.Timer=Timer
fd_count=len(os.listdir('/proc/self/fd'))
failure=None
try:
    start("import os,pathlib,time;pathlib.Path('user-ran').touch();pid=os.fork();\nif pid==0:os.setsid();pathlib.Path('background-ran').touch();time.sleep(20)\n",pty)
except RuntimeFailure as exc:
    failure=exc
assert failure is not None,'startup incorrectly reported success'
assert failure.code=='SANDBOX_PROCESS_START_FAILED',failure.code
assert all(p.poll() is not None and p.supervision_completed.is_set() and p.supervision_error is None for p in spawned)
assert all(h is None or h.closed for p in spawned for h in (p.stdin,p.stdout,p.stderr))
assert all(t.cancelled for t in timers)
assert not processes.PROCESS_REGISTRY and not processes.PROCESS_RUNTIME
assert_no_children()
assert not (workspace/'user-ran').exists()
assert not (workspace/'background-ran').exists()
assert len(os.listdir('/proc/self/fd'))==fd_count,'startup leaked pipe or PTY descriptors'
record=store.process('7001','8200')
assert record is None or record['status']=='FAILED',record
''')


@pytest.mark.parametrize('pty', [False, True])
def test_successful_initialization_releases_once_and_preserves_stdin_and_output(pty):
    probe(f'pty={pty!r}\n' + r'''
result=start("import os,sys;assert os.getuid()==60000;print('READY',flush=True);line=sys.stdin.readline().strip();print('INPUT='+line,flush=True)",pty)
assert result['status']=='RUNNING',result
processes.input_process(store,session,{'bytesBase64':base64.b64encode(b'hello\n').decode()},'8200')
assert spawned[0].wait_supervised(5)==0
result=processes.inspect_process(store,session,'8200')
assert result['status']=='EXITED' and result['exitCode']==0,result
out=processes.attach_process(store,session,{'cursor':'0:0','maxBytes':65536},'8200')
data=base64.b64decode(out['stdoutBase64'])
assert b'READY' in data and b'INPUT=hello' in data,data
assert out['eof'] and not out['gap'],out
assert_no_children()
''')
