"""Opt-in real kernel regressions; image must be built from the code under test."""

import json
import os
import subprocess

import pytest


IMAGE = os.environ.get("SANDBOX_AUDIT_IMAGE")
pytestmark = pytest.mark.skipif(not IMAGE, reason="sandbox audit Docker image is required")


def _probe(body: str, cpus: str | None = "1", *, delegated: bool = False) -> dict:
    script = """
import json,os,pathlib,time
from saasforge_sandbox_runtime.launcher import ProcessLaunchSpec, ProcessLauncher
from saasforge_sandbox_runtime.processes import _process_limits
from saasforge_sandbox_runtime.security import RuntimeFailure
workspace = pathlib.Path('/workspace')
workspace.mkdir(mode=0o700)
os.chown(workspace,60000,60000)
def launch(executable='/usr/bin/true', args=(), env=None, cpu=1, limits=None):
    spec = ProcessLaunchSpec(executable,args,workspace,env or {},
                            _process_limits({'limits':{'cpuCount':cpu,**(limits or {})}}))
    return ProcessLauncher(60000,60000).launch(spec)
""" + body
    command = ["docker", "run", "--rm", "--network=none"]
    if cpus:
        command += ["--cpus=" + cpus]
    if delegated:
        # Audit only: remount this disposable container's private cgroup namespace.
        # Production receives a preconfigured delegated subtree, never SYS_ADMIN.
        command += ["--cap-add=SYS_ADMIN", "--security-opt=apparmor=unconfined",
                    "--entrypoint", "/bin/sh", IMAGE, "-c",
                    'mount -o remount,rw /sys/fs/cgroup && exec /opt/saasforge-runtime/bin/python -c "$1"',
                    "audit", script]
    else:
        command += ["--entrypoint", "/opt/saasforge-runtime/bin/python", IMAGE, "-c", script]
    result = subprocess.run(command, capture_output=True, text=True, timeout=45)
    assert result.returncode == 0, result.stderr
    return json.loads(result.stdout)


def test_pythonpath_cannot_execute_sitecustomize_before_the_guard():
    result = _probe("""
(workspace/'sitecustomize.py').write_text("import pathlib,os;pathlib.Path('unguarded').write_text('ran');os._exit(42)")
p=launch(env={'PYTHONPATH':str(workspace)})
out,err=p.communicate(timeout=10)
print(json.dumps({'exit':p.returncode,'marker':(workspace/'unguarded').exists(),'stderr':err.decode()}))
""")
    assert result["exit"] == 0, result
    assert result["marker"] is False


def test_user_python_environment_runs_only_after_network_policy():
    result = _probe("""
hook='''import json,os,socket
try:
    socket.socket()
    blocked=False
except PermissionError:
    blocked=True
print(json.dumps({'blocked':blocked,'value':os.environ.get('USER_VALUE')}),flush=True)
os._exit(42)
'''
(workspace/'sitecustomize.py').write_text(hook)
p=launch('/usr/local/bin/python3',('-c','raise Exception("hook must exit first")'),
         {'PYTHONPATH':str(workspace),'USER_VALUE':'user-✓'})
out,err=p.communicate(timeout=10)
print(json.dumps({'exit':p.returncode,'hook':json.loads(out),'stderr':err.decode()}))
""")
    assert result["exit"] == 42, result
    assert result["hook"] == {"blocked": True, "value": "user-✓"}


def test_dynamic_loader_environment_is_applied_only_to_final_exec():
    result = _probe("""
p=launch(env={'LD_PRELOAD':'/nonexistent-user-preload.so'})
out,err=p.communicate(timeout=10)
print(json.dumps({'exit':p.returncode,'loaderAttempts':err.decode().count('cannot be preloaded'),'stderr':err.decode()}))
""")
    assert result["exit"] == 0, result
    assert result["loaderAttempts"] == 1, result


@pytest.mark.parametrize('cpus,requested', [('4', .25), (None, 1)])
def test_unavailable_or_looser_kernel_cpu_quota_rejects_before_user_code(cpus, requested):
    result = _probe(f"""
try:
    p=launch('/usr/bin/touch',('executed',),cpu={requested})
    p.communicate(timeout=10)
    code=None
except RuntimeFailure as exc:
    code=exc.code
print(json.dumps({{'code':code,'executed':(workspace/'executed').exists()}}))
""", cpus)
    assert result == {"code": "SANDBOX_CPU_LIMIT_UNAVAILABLE", "executed": False}


def test_fractional_cpu_quota_changes_actual_cpu_rate():
    measurements = []
    for cpus in ("0.25", "4"):
        result = _probe("""
cpu=float(pathlib.Path('/sys/fs/cgroup/cpu.max').read_text().split()[0])/100000
work='''import json,time
start=time.monotonic(); cpu_start=time.process_time()
while time.monotonic()-start<2:
    sum(range(1000))
print(json.dumps({'cpu':time.process_time()-cpu_start,'wall':time.monotonic()-start}))
'''
p=launch('/usr/local/bin/python3',('-c',work),cpu=cpu)
out,err=p.communicate(timeout=15)
print(json.dumps({'exit':p.returncode,'measurement':json.loads(out),'stderr':err.decode()}))
""", cpus)
        assert result['exit'] == 0, result
        measurements.append(result['measurement']['cpu'] / result['measurement']['wall'])
    assert measurements[0] < .4, measurements
    assert measurements[1] > measurements[0] * 2, measurements


def test_configured_non_cgroup_delegation_is_not_treated_as_enforcement():
    result = _probe("""
os.environ['SANDBOX_CPU_CGROUP_ROOT']='/workspace'
try:
    p=launch('/usr/bin/touch',('executed',))
    p.communicate(timeout=10)
    code=None
except RuntimeFailure as exc:
    code=exc.code
print(json.dumps({'code':code,'executed':(workspace/'executed').exists()}))
""")
    assert result == {"code": "SANDBOX_CPU_LIMIT_UNAVAILABLE", "executed": False}


def test_delegated_command_quota_limits_descendants_and_cleans_up():
    result = _probe("""
mount=pathlib.Path('/sys/fs/cgroup')
supervisor=mount/'supervisor'; supervisor.mkdir()
(supervisor/'cgroup.procs').write_text(str(os.getpid()))
(mount/'cgroup.subtree_control').write_text('+cpu')
delegation=mount/'commands'; delegation.mkdir(mode=0o700)
(delegation/'cgroup.subtree_control').write_text('+cpu')
os.environ['SANDBOX_CPU_CGROUP_ROOT']=str(delegation)
work='''import json,subprocess,sys,time
script="import time; start=time.monotonic(); cpu=time.process_time(); exec('while time.monotonic()-start<2: sum(range(1000))'); print(time.process_time()-cpu)"
start=time.monotonic()
children=[subprocess.Popen([sys.executable,'-c',script],stdout=subprocess.PIPE) for _ in range(2)]
used=sum(float(child.communicate()[0]) for child in children)
print(json.dumps({'rate':used/(time.monotonic()-start)}))
'''
p=launch('/usr/local/bin/python3',('-c',work),cpu=.25)
configured=[(entry/'cpu.max').read_text().strip() for entry in delegation.iterdir() if entry.is_dir()]
out,err=p.communicate(timeout=15)
deadline=time.monotonic()+3
while any(entry.is_dir() for entry in delegation.iterdir()) and time.monotonic()<deadline:
    time.sleep(.05)
print(json.dumps({'exit':p.returncode,'configured':configured,'result':json.loads(out),
                 'groupsRemain':any(entry.is_dir() for entry in delegation.iterdir()),'stderr':err.decode()}))
""", "4", delegated=True)
    assert result['exit'] == 0, result
    assert result['configured'] == ['25000 100000'], result
    assert result['result']['rate'] < .4, result
    assert result['groupsRemain'] is False, result


def test_memory_and_file_size_limits_still_reject_real_excess():
    result = _probe("""
work='''try:
    bytearray(512*1024*1024)
except MemoryError:
    print('memory-blocked')
'''
p=launch('/usr/local/bin/python3',('-c',work),limits={'memoryBytes':128*1024*1024})
out,err=p.communicate(timeout=10)
memory=out.decode().strip()
p=launch('/usr/local/bin/python3',('-c',"with open('oversized','wb') as target: target.write(b'x'*8192)"),limits={'outputBytes':4096})
out,err=p.communicate(timeout=10)
print(json.dumps({'memory':memory,'fileExit':p.returncode,'size':(workspace/'oversized').stat().st_size}))
""")
    assert result['memory'] == 'memory-blocked', result
    assert result['fileExit'] != 0, result
    assert result['size'] == 4096, result


def test_killing_the_user_guard_cannot_leave_unapproved_background_children():
    result = _probe("""
work='''import os,signal,subprocess,sys
subprocess.Popen([sys.executable,'-c',"import pathlib,time;time.sleep(.6);pathlib.Path('escaped').write_text('escaped')"])
os.kill(os.getppid(),signal.SIGKILL)
'''
p=launch('/usr/local/bin/python3',('-c',work))
p.wait(timeout=10)
time.sleep(1)
remaining=[]
for path in pathlib.Path('/proc').glob('[0-9]*/stat'):
    try:
        fields=path.read_text().split(') ',1)[1].split()
        if int(fields[2])==p.pid: remaining.append(int(path.parent.name))
    except FileNotFoundError: pass
print(json.dumps({'escaped':(workspace/'escaped').exists(),'remaining':remaining}))
""")
    assert result['escaped'] is False, result
    assert result['remaining'] == [], result


def test_provider_can_select_a_trusted_installed_guard_path():
    result = _probe("""
import shutil
shutil.copyfile('/usr/local/libexec/saasforge-sandbox-guard.py','/provider-guard.py')
os.chmod('/provider-guard.py',0o555)
spec=ProcessLaunchSpec('/usr/bin/env',(),workspace,{'PROVIDER_VALUE':'delivered'},_process_limits({}))
p=ProcessLauncher(60000,60000,guard_path='/provider-guard.py',python_path='/usr/local/bin/python3').launch(spec)
out,err=p.communicate(timeout=10)
print(json.dumps({'exit':p.wait_supervised(5),'delivered':'PROVIDER_VALUE=delivered' in out.decode()}))
""")
    assert result == {'exit': 0, 'delivered': True}
