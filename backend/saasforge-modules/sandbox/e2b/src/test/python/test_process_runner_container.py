"""Opt-in E2B bootstrap protocol regressions against real Linux isolation."""
import os
import pathlib
import subprocess

import pytest


ROOT = pathlib.Path(__file__).resolve().parents[7]
HELPERS = ROOT / "backend/saasforge-modules/sandbox/e2b/src/main/resources/e2b/helpers"
RUNTIME = ROOT / "functions/sandbox-runtime"
IMAGE = os.environ.get("SANDBOX_AUDIT_IMAGE")
pytestmark = pytest.mark.skipif(not IMAGE, reason="real sandbox Docker audit image required")

PRELUDE = r'''
import base64,json,os,pathlib,subprocess,sys,time
helpers=pathlib.Path('/audit-helpers')
bootstrap=(helpers/'bootstrap.py').read_text()
names=['process_runner.py','process_control.py','process_state.py']
files={n:base64.b64encode((helpers/n).read_bytes()).decode() for n in names}
files['runtime_guard.py']=base64.b64encode(pathlib.Path('/audit-runtime/runtime_guard.py').read_bytes()).decode()
for name in ['__init__','launcher','cpu','security','output']:
    files['saasforge_sandbox_runtime/'+name+'.py']=base64.b64encode(pathlib.Path('/audit-runtime/src/saasforge_sandbox_runtime/'+name+'.py').read_bytes()).decode()
workspace=pathlib.Path('/workspace')
workspace.mkdir(exist_ok=True)
os.chown(workspace,60000,60000)
def packet(action,request):
    return (json.dumps({'action':action,'files':files,'request':request})+'\n').encode()
def start(code, **options):
    request={'processId':'8001','executable':'/usr/local/bin/python3','args':['-c',code],
      'cwd':'/workspace','environment':{},'limits':{'cpuCount':1,'memoryBytes':134217728,
      'outputBytes':65536,'wallClockTimeoutSeconds':10},'networkAllowed':False,
      'backgroundProcessAllowed':False,'pty':False,**options}
    p=subprocess.Popen([sys.executable,'-I','-S','-c',bootstrap],stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,stderr=subprocess.PIPE,env={'PATH':'/usr/local/bin:/usr/bin:/bin'})
    p.stdin.write(packet('start',request));p.stdin.flush()
    return p
def control(p,action,**options):
    req={'processId':'8001','runnerPid':p.pid,'action':action,**options}
    c=subprocess.run([sys.executable,'-I','-S','-c',bootstrap],input=packet('control',req),
        capture_output=True,timeout=10,env={'PATH':'/usr/local/bin:/usr/bin:/bin'})
    assert c.returncode==0,(c.returncode,c.stderr,c.stdout)
    return json.loads(c.stdout)
def ready(p):
    for _ in range(100):
        value=control(p,'inspect')
        if value.get('status') in ('RUNNING','EXITED','FAILED'):return value
        time.sleep(.02)
    raise AssertionError(value)
def finished(p):
    p.stdin.close();p.stdin=None
    out,err=p.communicate(timeout=15)
    return p.returncode,out,err
'''


def probe(body, cpus="1", *, delegated=False):
    command = ["docker", "run", "--rm", "--network=none"]
    if cpus:
        command += ["--cpus=" + cpus]
    command += ["-v", f"{HELPERS}:/audit-helpers:ro", "-v", f"{RUNTIME}:/audit-runtime:ro"]
    if delegated:
        command += ["--cap-add=SYS_ADMIN", "--security-opt=apparmor=unconfined",
                    "--entrypoint", "/bin/sh", IMAGE, "-c",
                    'mount -o remount,rw /sys/fs/cgroup && exec /usr/local/bin/python3 -c "$1"',
                    "audit", PRELUDE + body]
    else:
        command += ["--entrypoint", "/usr/local/bin/python3", IMAGE, "-c", PRELUDE + body]
    result = subprocess.run(command, capture_output=True, text=True, timeout=50)
    assert result.returncode == 0, result.stderr + result.stdout


def test_bootstrap_runs_restricted_binary_output_and_retains_authoritative_cursor():
    probe(r'''
p=start("import os,socket;assert os.getuid()==60000;\ntry:socket.socket();raise AssertionError('network')\nexcept PermissionError:pass\nos.write(1,b'\\x00\\xffA');os.write(2,b'ERR')")
state=ready(p)
assert state['status'] in ('RUNNING','EXITED'),state
result=finished(p)
assert result[0]==0,(result,control(p,'output'))
assert control(p,'inspect')['status']=='EXITED'
out=bytearray();err=bytearray();cursor='0:0'
for _ in range(10):
    r=control(p,'output',cursor=cursor,maxBytes=2)
    assert not r['gap'] and not r['truncated'],r
    out.extend(base64.b64decode(r['stdout']));err.extend(base64.b64decode(r['stderr']))
    cursor=r['nextCursor']
    if r['eof']:break
assert out==b'\x00\xffA' and err==b'ERR',(out,err)
assert r['eof']
''')


def test_shared_launcher_reports_policy_readiness_without_leaking_fd():
    probe(r'''
sys.path.insert(0,'/audit-runtime/src')
from saasforge_sandbox_runtime.launcher import ProcessLauncher,ProcessLaunchSpec,ProcessLimits
r,w=os.pipe()
spec=ProcessLaunchSpec('/usr/local/bin/python3',['-c',"import os;print(os.getuid())"],workspace,{},ProcessLimits(134217728,65536,10))
p=ProcessLauncher(60000,60000,guard_path='/audit-runtime/runtime_guard.py').launch(spec,policy_ready_fd=w)
os.close(w)
assert os.read(r,2)==b'R'
assert p.communicate(timeout=10)[0]==b'60000\n'
assert p.wait_supervised(5)==0
''')


def test_stdin_is_preserved_and_configuration_never_appears_in_user_output():
    probe(r'''
p=start("import sys;print(sys.stdin.readline().strip(),flush=True)")
assert ready(p)['status']=='RUNNING'
p.stdin.write(b'ignored-native-input\n');p.stdin.flush()
assert control(p,'input',operationId='9001',dataBase64=base64.b64encode(b'only-user-input\n').decode())=={'ok':True}
p.wait(timeout=10)
assert p.returncode==0,(p.returncode,p.stderr.read())
r=control(p,'output')
assert base64.b64decode(r['stdout'])==b'only-user-input\n',r
assert r['eof'] and not r['gap']
''')


def test_logical_input_ipc_delivers_one_mib_once_and_closes_without_native_pid_input():
    probe(r'''
data=bytes(range(256))*4096
p=start("import sys,hashlib;data=sys.stdin.buffer.read();print(len(data),hashlib.sha256(data).hexdigest(),flush=True)")
assert ready(p)['status']=='RUNNING'
args={'operationId':'9001','dataBase64':base64.b64encode(data).decode()}
assert control(p,'input',**args)=={'ok':True}
assert control(p,'input',**args)=={'ok':True}
assert control(p,'input',operationId='9001',dataBase64='eA==')['error']=='SANDBOX_PROCESS_INPUT_CONFLICT'
assert control(p,'close_input',operationId='9002')=={'ok':True}
assert finished(p)[0]==0
import hashlib
assert base64.b64decode(control(p,'output')['stdout'])==(str(len(data))+' '+hashlib.sha256(data).hexdigest()+'\n').encode()
q=start("import sys;print(sys.stdin.readline(),flush=True)",processId='8002')
for _ in range(100):
    if control(q,'inspect',processId='8002').get('status')=='RUNNING':break
    time.sleep(.02)
assert control(q,'input',operationId='9003',dataBase64='YmFkCg==')['error']=='SANDBOX_PROCESS_NOT_FOUND'
assert control(p,'input',operationId='9004',dataBase64='YmFkCg==')['error']=='SANDBOX_PROCESS_NOT_RUNNING'
assert control(q,'input',processId='8002',operationId='9005',dataBase64='Z29vZAo=')=={'ok':True}
assert finished(q)[0]==0
assert base64.b64decode(control(q,'output',processId='8002')['stdout'])==b'good\n\n'
''')


def test_logical_input_honors_deadline_and_does_not_replay_partial_writes():
    probe(r'''
p=start("import sys,time;time.sleep(1);data=sys.stdin.buffer.read();print(len(data),flush=True)")
assert ready(p)['status']=='RUNNING'
args={'operationId':'9001','dataBase64':base64.b64encode(b'x'*1048576).decode()}
r=control(p,'input',**args,deadlineEpochMillis=int(time.time()*1000)+150)
assert r=={'error':'SANDBOX_PROCESS_INPUT_UNCONFIRMED','acceptanceUnknown':True},r
assert control(p,'input',**args)==r
assert control(p,'close_input',operationId='9002')=={'ok':True}
assert finished(p)[0]==0
assert 0<int(base64.b64decode(control(p,'output')['stdout']))<1048576
''')
    probe(r'''
p=start("import sys,time;time.sleep(2.2);data=sys.stdin.buffer.read();print(len(data),flush=True)")
assert ready(p)['status']=='RUNNING'
assert control(p,'input',operationId='9001',dataBase64=base64.b64encode(b'x'*1048576).decode(),
    deadlineEpochMillis=int(time.time()*1000)+5000)=={'ok':True}
assert control(p,'close_input',operationId='9002')=={'ok':True}
assert finished(p)[0]==0
assert base64.b64decode(control(p,'output')['stdout'])==b'1048576\n'
''')


def test_logical_input_pty_eof_and_nonroot_channel_denial():
    probe(r'''
code="""import sys,socket
try:
    client=socket.socket(socket.AF_UNIX);client.connect('/run/saasforge-e2b/processes/8001/input.sock')
    raise AssertionError('root channel exposed')
except PermissionError:pass
print('READY',flush=True)
data=sys.stdin.read();print('READ:'+data.strip(),flush=True)
"""
p=start(code,pty=True,networkAllowed=True)
assert ready(p)['status']=='RUNNING'
assert control(p,'input',operationId='9001',dataBase64=base64.b64encode(b'pty-data\n').decode())=={'ok':True}
assert control(p,'close_input',operationId='9002')=={'ok':True}
assert finished(p)[0]==0
result=control(p,'output')
assert b'READ:pty-data' in base64.b64decode(result['stdout']) and result['eof'],result
''')


def test_logical_input_initialization_failure_does_not_execute_user_code():
    probe(r'''
source=base64.b64decode(files['process_runner.py']).decode()
source=source.replace('        input_channel.thread.start()',
    '        time.sleep(.2);raise RuntimeError("input thread unavailable")')
files['process_runner.py']=base64.b64encode(source.encode()).decode()
p=start("open('/workspace/executed','w').write('bad')")
assert finished(p)[0]==125
assert not (workspace/'executed').exists()
assert control(p,'inspect')['status']=='FAILED'
''')


def test_logical_input_receipt_count_does_not_limit_process_lifetime():
    probe(r'''
p=start("import sys;print(sys.stdin.readline().strip(),flush=True)")
assert ready(p)['status']=='RUNNING'
path=pathlib.Path('/run/saasforge-e2b/processes/8001')
for number in range(10000,14096):
    (path/('input-'+str(number)+'.json')).write_text('{}')
assert control(p,'input',operationId='9001',dataBase64='Y29udGludWUK')=={'ok':True}
assert finished(p)[0]==0
assert base64.b64decode(control(p,'output')['stdout'])==b'continue\n'
assert len(list(path.glob('input-*.json')))==4097
''')


def test_pty_resize_input_and_eof_use_the_private_spool():
    probe(r'''
p=start("import os,sys;print('READY',flush=True);sys.stdin.readline();print(os.get_terminal_size(0),flush=True)",pty=True)
assert ready(p)['status']=='RUNNING'
assert control(p,'resize',rows=37,columns=91)=={'ok':True}
assert control(p,'input',operationId='9001',dataBase64=base64.b64encode(b'user-line\n').decode())=={'ok':True}
assert finished(p)[0]==0
r=control(p,'output')
out=base64.b64decode(r['stdout'])
assert b'columns=91, lines=37' in out,out
assert b'files' not in out and r['eof'] and r['stderr']==''
''')


def test_cpu_policy_failure_is_persistent_and_never_executes_user_code():
    probe(r'''
p=start("open('/workspace/executed','w').write('bad')")
state=ready(p)
assert state['status']=='FAILED' and state['error']=='SANDBOX_CPU_LIMIT_UNAVAILABLE',state
assert finished(p)[0]==125
assert not (workspace/'executed').exists()
q=start("open('/workspace/executed','w').write('bad')")
assert finished(q)[0]==125
assert not (workspace/'executed').exists()
''',cpus=None)


def test_output_limit_and_wallclock_kill_the_user_tree_not_the_runner():
    probe(r'''
p=start("import os;os.write(1,b'x'*131072)",limits={'cpuCount':1,'memoryBytes':134217728,'outputBytes':1024,'wallClockTimeoutSeconds':5})
finished(p)
r=control(p,'output')
assert len(base64.b64decode(r['stdout']))==1024 and r['truncated'] and r['eof'] and not r['gap'],r
assert control(p,'inspect')['status']=='EXITED'
''')
    probe(r'''
before=time.monotonic()
p=start("import time;time.sleep(30)",limits={'cpuCount':1,'memoryBytes':134217728,'outputBytes':65536,'wallClockTimeoutSeconds':.5})
finished(p)
assert time.monotonic()-before<4
assert control(p,'inspect')['status']=='EXITED'
assert control(p,'output')['eof']
''')


def test_killing_same_uid_guard_cannot_escape_the_root_supervisor():
    probe(r'''
code="""import os,signal,time
child=os.fork()
if child==0:
    open('/workspace/descendant','w').write(str(os.getpid()))
    time.sleep(30)
else:
    time.sleep(.15)
    os.kill(os.getppid(),signal.SIGKILL)
    time.sleep(30)
"""
p=start(code)
finished(p)
pid=int((workspace/'descendant').read_text())
assert not pathlib.Path('/proc/'+str(pid)).exists(),pid
assert control(p,'inspect')['status']=='EXITED'
assert control(p,'output')['eof']
''')


def test_control_identity_is_bound_and_output_loss_is_not_eof():
    probe(r'''
p=start("import time;time.sleep(30)")
assert ready(p)['status']=='RUNNING'
assert control(p,'kill',runnerStartTime='wrong')['error']=='SANDBOX_PROCESS_NOT_FOUND'
assert p.poll() is None
assert control(p,'kill')=={'ok':True}
finished(p)
(pathlib.Path('/run/saasforge-e2b/processes/8001')/'stdout.log').unlink()
r=control(p,'output')
assert r['gap'] and not r['eof'] and not r['truncated'],r
''')


def test_background_enabled_detached_children_remain_under_root_wallclock_and_kill():
    probe(r'''
code="""import os,time
child=os.fork()
if child==0:
    os.setsid()
    open('/workspace/descendant','w').write(str(os.getpid()))
    time.sleep(30)
"""
p=start(code,backgroundProcessAllowed=True)
assert ready(p)['status']=='RUNNING'
time.sleep(.2)
assert control(p,'kill')=={'ok':True}
assert finished(p)[0]==0
pid=int((workspace/'descendant').read_text())
assert not pathlib.Path('/proc/'+str(pid)).exists(),pid
assert control(p,'output')['eof']
''')


def test_policy_initialization_failure_never_reports_running_or_executes_user():
    probe(r'''
guard=base64.b64decode(files['runtime_guard.py']).decode()
guard=guard.replace('    _install_filter(denied)','    raise RuntimeError("libseccomp unavailable")')
files['runtime_guard.py']=base64.b64encode(guard.encode()).decode()
p=start("open('/workspace/executed','w').write('bad')")
state=ready(p)
assert state['status']=='FAILED' and state['error']=='SANDBOX_POLICY_UNAVAILABLE',state
assert finished(p)[0]==125
assert not (workspace/'executed').exists()
assert control(p,'output')['eof']
''')


def test_initialization_timeout_kills_the_guard_and_commits_failure():
    probe(r'''
guard=base64.b64decode(files['runtime_guard.py']).decode()
guard=guard.replace('    _install_filter(denied)','    time.sleep(30)')
files['runtime_guard.py']=base64.b64encode(guard.encode()).decode()
p=start("open('/workspace/executed','w').write('bad')",limits={'cpuCount':1,'memoryBytes':134217728,'outputBytes':65536,'wallClockTimeoutSeconds':.3})
state=ready(p)
assert state['status']=='FAILED' and state['error']=='SANDBOX_POLICY_UNAVAILABLE',state
assert finished(p)[0]==125
record=json.loads(pathlib.Path('/run/saasforge-e2b/processes/8001/state.json').read_text())
assert not pathlib.Path('/proc/'+str(record['childPid'])).exists()
assert not (workspace/'executed').exists()
''')


def test_metadata_and_helpers_are_root_private_and_user_environment_is_late():
    probe(r'''
hook="""import os,socket
try:
    socket.socket()
    raise AssertionError('network available')
except PermissionError:pass
try:
    open('/run/saasforge-e2b/processes/8001/state.json','w').write('evil')
    raise AssertionError('metadata writable')
except PermissionError:pass
assert os.environ['USER_VALUE']=='exact-value'
print('guarded-hook',flush=True)
os._exit(42)
"""
(workspace/'sitecustomize.py').write_text(hook)
p=start("raise AssertionError('hook did not exit')",environment={'PYTHONPATH':'/workspace','USER_VALUE':'exact-value'})
assert ready(p)['status'] in ('RUNNING','EXITED')
assert finished(p)[0]==42
r=control(p,'output')
assert base64.b64decode(r['stdout'])==b'guarded-hook\n',r
assert control(p,'inspect')['exitCode']==42
''')


def test_actual_cpu_bandwidth_and_memory_limit_apply_in_e2b_runner():
    probe(r'''
p=start("import time;w=time.monotonic();c=time.process_time();\nwhile time.monotonic()-w<1.2:pass\nprint(time.process_time()-c)",limits={'cpuCount':.25,'memoryBytes':134217728,'outputBytes':65536,'wallClockTimeoutSeconds':5})
assert finished(p)[0]==0
cpu=float(base64.b64decode(control(p,'output')['stdout']))
assert .12<cpu<.65,cpu
''',cpus=".25")
    probe(r'''
p=start("try: a=bytearray(268435456);print('unlimited')\nexcept MemoryError:print('limited')")
assert finished(p)[0]==0
assert base64.b64decode(control(p,'output')['stdout'])==b'limited\n'
''')


def test_readiness_pipe_is_closed_and_kernel_security_is_active_in_user_code():
    probe(r'''
sys.path.insert(0,'/audit-runtime/src')
from saasforge_sandbox_runtime.launcher import ProcessLauncher,ProcessLaunchSpec,ProcessLimits
r,w=os.pipe()
code="""import os,pathlib
try:os.fstat(%d);raise AssertionError('readiness fd leaked')
except OSError:pass
s=pathlib.Path('/proc/self/status').read_text()
assert 'NoNewPrivs:\\t1' in s and 'Seccomp:\\t2' in s
assert 'CapEff:\\t0000000000000000' in s
assert os.getuid()==60000
""" % w
spec=ProcessLaunchSpec('/usr/local/bin/python3',['-c',code],workspace,{},ProcessLimits(134217728,65536,10))
p=ProcessLauncher(60000,60000,guard_path='/audit-runtime/runtime_guard.py').launch(spec,policy_ready_fd=w)
os.close(w)
assert os.read(r,2)==b'R'
out,err=p.communicate(timeout=10)
assert p.wait_supervised(5)==0,(out,err)
''')


def test_nonfinite_wallclock_is_rejected_before_execution():
    probe(r'''
p=start("open('/workspace/executed','w').write('bad')",limits={'cpuCount':1,'memoryBytes':134217728,'outputBytes':65536,'wallClockTimeoutSeconds':float('nan')})
state=ready(p)
assert state['status']=='FAILED' and state['error']=='SANDBOX_LIMIT_INVALID',state
finished(p)
assert not (workspace/'executed').exists()
''')


def test_template_delegated_cpu_quota_is_used_by_the_same_launcher():
    probe(r'''
root=pathlib.Path('/sys/fs/cgroup')
(root/'supervisor').mkdir()
(root/'supervisor/cgroup.procs').write_text(str(os.getpid()))
(root/'cgroup.subtree_control').write_text('+cpu')
(root/'commands').mkdir()
(root/'commands/cgroup.subtree_control').write_text('+cpu')
config=pathlib.Path('/etc/saasforge-e2b')
config.mkdir(mode=0o700)
(config/'cpu-cgroup-root').write_text('/sys/fs/cgroup/commands')
p=start("import pathlib,time;print(pathlib.Path('/proc/self/cgroup').read_text(),flush=True);w=time.monotonic();c=time.process_time();\nwhile time.monotonic()-w<1.2:pass\nprint(time.process_time()-c)",limits={'cpuCount':.25,'memoryBytes':134217728,'outputBytes':65536,'wallClockTimeoutSeconds':5})
assert finished(p)[0]==0
out=base64.b64decode(control(p,'output')['stdout']).decode()
assert '/commands/saasforge-command-' in out,out
cpu=float(out.strip().splitlines()[-1])
assert .12<cpu<.65,cpu
assert list((root/'commands').glob('saasforge-command-*'))==[]
''',cpus="4",delegated=True)


def test_recover_completed_start_without_provider_pid_never_reexecutes():
    probe(r'''
p=start("print('once')")
assert finished(p)[0]==0
c=subprocess.run([sys.executable,'-I','-S','-c',bootstrap],input=packet('control',{'action':'recover','processId':'8001'}),capture_output=True,timeout=10)
assert c.returncode==0,(c.stdout,c.stderr)
r=json.loads(c.stdout)
assert r['runnerPid']==p.pid and r['status']=='EXITED' and r['exitCode']==0,r
assert base64.b64decode(control(p,'output')['stdout'])==b'once\n'
''')


def test_pty_control_c_reaches_the_foreground_user_group():
    probe(r'''
p=start("import time;print('READY',flush=True);time.sleep(30)",pty=True)
assert ready(p)['status']=='RUNNING'
for _ in range(50):
    if b'READY' in base64.b64decode(control(p,'output')['stdout']):break
    time.sleep(.02)
assert control(p,'input',operationId='9001',dataBase64='Aw==')=={'ok':True}
p.wait(timeout=2)
assert p.returncode in (130,137),p.returncode
assert control(p,'output')['eof']
''')


@pytest.mark.parametrize("name,number", [("INT", 2), ("TERM", 15), ("CTRL_C", 2), ("USR1", 10), ("USR2", 12)])
def test_user_signal_handler_can_continue_without_the_guard_exiting(name, number):
    probe(r'''
code="import signal,time;signal.signal(%d,lambda s,f:print('HANDLED',flush=True));print('READY',flush=True);time.sleep(.7);print('SURVIVED',flush=True)" % ''' + str(number) + r'''
p=start(code,pty=True)
assert ready(p)['status']=='RUNNING'
for _ in range(50):
    if b'READY' in base64.b64decode(control(p,'output')['stdout']):break
    time.sleep(.01)
if ''' + repr(name) + r'''=='CTRL_C':
    assert control(p,'input',operationId='9001',dataBase64='Aw==')=={'ok':True}
else:
    assert control(p,'signal',signal=''' + repr(name) + r''')=={'ok':True}
assert finished(p)[0]==0
out=base64.b64decode(control(p,'output')['stdout'])
assert b'HANDLED' in out and b'SURVIVED' in out,out
''')


def test_platform_kill_terminates_a_user_that_ignores_term():
    probe(r'''
p=start("import signal,time;signal.signal(signal.SIGTERM,signal.SIG_IGN);print('READY',flush=True);time.sleep(30)")
assert ready(p)['status']=='RUNNING'
for _ in range(50):
    if b'READY' in base64.b64decode(control(p,'output')['stdout']):break
    time.sleep(.01)
assert control(p,'signal',signal='TERM')=={'ok':True}
time.sleep(.1)
assert control(p,'inspect')['status']=='RUNNING'
assert control(p,'kill')=={'ok':True}
assert finished(p)[0]==137
assert control(p,'output')['eof']
''')


@pytest.mark.parametrize("release", [True, False])
def test_optional_start_gate_prevents_user_execution_until_durable_initialization(release):
    probe(r'''
sys.path.insert(0,'/audit-runtime/src')
from saasforge_sandbox_runtime.launcher import ProcessLauncher,ProcessLaunchSpec,ProcessLimits
gate_read,gate_write=os.pipe()
ready_read,ready_write=os.pipe()
code="""import os,pathlib
for fd in [%d,%d]:
    try:os.fstat(fd);raise AssertionError('trusted fd leaked')
    except OSError:pass
pathlib.Path('/workspace/executed').write_text('yes')
""" % (gate_read,ready_write)
spec=ProcessLaunchSpec('/usr/local/bin/python3',['-c',code],workspace,{},ProcessLimits(134217728,65536,10),background_process_allowed=True)
p=ProcessLauncher(60000,60000,guard_path='/audit-runtime/runtime_guard.py').launch(spec,policy_ready_fd=ready_write,start_gate_fd=gate_read)
os.close(gate_read);os.close(ready_write)
assert os.read(ready_read,2)==b'R'
time.sleep(.1)
assert p.poll() is None and not (workspace/'executed').exists()
if ''' + repr(release) + r''':os.write(gate_write,b'G')
os.close(gate_write)
out,err=p.communicate(timeout=5)
assert p.wait_supervised(5)==(0 if ''' + repr(release) + r''' else 125),(out,err)
assert (workspace/'executed').exists()==''' + repr(release) + r'''
''')


def test_launcher_supervisor_thread_failure_cleans_up_before_user_execution():
    probe(r'''
sys.path.insert(0,'/audit-runtime/src')
import threading
import saasforge_sandbox_runtime.launcher as module
from saasforge_sandbox_runtime.security import RuntimeFailure
started=[]
original=module.SupervisedProcess
def capture(*args,**kwargs):
    process=original(*args,**kwargs);started.append(process);return process
def refuse(_self):
    time.sleep(.15)
    raise RuntimeError('thread resources unavailable')
module.SupervisedProcess=capture
threading.Thread.start=refuse
spec=module.ProcessLaunchSpec('/usr/local/bin/python3',['-c',"import os,time;os.setsid();open('/workspace/executed','w').write('bad');time.sleep(30)"],workspace,{},module.ProcessLimits(134217728,65536,10),background_process_allowed=True)
try:
    module.ProcessLauncher(60000,60000,guard_path='/audit-runtime/runtime_guard.py').launch(spec)
    raise AssertionError('launch must fail')
except RuntimeFailure as error:
    assert error.code=='SANDBOX_PROCESS_START_FAILED',error
assert not (workspace/'executed').exists()
assert len(started)==1 and not pathlib.Path('/proc/'+str(started[0].pid)).exists()
''')
