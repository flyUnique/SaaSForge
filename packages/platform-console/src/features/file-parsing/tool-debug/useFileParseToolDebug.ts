import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/httpClient';
import type { FileParsingToolDebugApi, ToolDebugCapability, ToolDebugCommand, ToolDebugFile, ToolDebugRun, ToolDebugSession } from '../../../shared/api/fileParsingToolDebugApi';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { parseJsonSource } from '../../../shared/utils/jsonSource';

export type ToolDebugInputArtifact = ToolDebugRun['artifacts'][number] & { sourceRunId: string; sourceToolCode: string; sourceToolVersion: string };
export const activeToolDebugStates = new Set<ToolDebugRun['state']>(['PENDING', 'WAITING_RESOURCE', 'RUNNING']);
export function toolDebugError(error: unknown) { return error instanceof Error ? error.message : '操作失败，请重试'; }
export function mergeToolDebugSources(...sources: string[]) {
  const members = new Map<string, string>();
  for (const source of sources) {
    const node = parseJsonSource(source);
    if (!node.literal.startsWith('{')) throw new Error('执行配置必须为 JSON 对象');
    for (const { key, value } of node.entries) {
      if (members.has(key)) throw new Error(`执行配置重复字段：${key}`);
      members.set(key, value.literal);
    }
  }
  return `{${[...members].map(([key, value]) => `${JSON.stringify(key)}:${value}`).join(',')}}`;
}
export function useFileParseToolDebug(tool: FileParseToolOption, api: FileParsingToolDebugApi, canExecute: boolean, canRead: boolean) {
  const epoch = useRequestEpoch();
  const controller = useRef(new AbortController());
  useEffect(() => () => controller.current.abort(), []);
  const [capability, setCapability] = useState<ToolDebugCapability>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [validationError, setValidationError] = useState<string>();
  const clearValidation = useCallback(() => setValidationError(undefined), []);
  const [pending, setPending] = useState(false);
  const lock = useRef(false);
  const [session, setSession] = useState<ToolDebugSession>();
  const [file, setFile] = useState<ToolDebugFile>();
  const [sourceArtifact, setSourceArtifact] = useState<ToolDebugInputArtifact>();
  const [run, setRun] = useState<ToolDebugRun>();
  const [acceptedId, setAcceptedId] = useState<string>();
  const [output, setOutput] = useState<string>();
  const [pollRevision, setPollRevision] = useState(0);
  const [outputRevision, setOutputRevision] = useState(0);
  const [uncertain, setUncertain] = useState(false);
  const frozen = useRef<ToolDebugCommand>();
  const load = useCallback(() => {
    const current = epoch.begin('capability'); setLoading(true); setError(undefined);
    void api.capabilities(tool.descriptor.code, tool.descriptor.version, controller.current.signal).then(value => {
      if (!current()) return;
      if (value.toolCode !== tool.descriptor.code || value.toolVersion !== tool.descriptor.version) throw new Error('工具版本响应不匹配');
      if (value.implementationDigest !== tool.descriptor.implementationDigest) throw new Error('工具实现摘要已变化，请刷新目录后重新打开');
      setCapability(value);
    }).catch(failure => { if (current()) setError(toolDebugError(failure)); }).finally(() => { if (current()) setLoading(false); });
  }, [api, epoch, tool.descriptor.code, tool.descriptor.version, tool.descriptor.implementationDigest]);
  useEffect(load, [load]);
  const expired = () => !!session && Date.parse(session.expiresAt) <= Date.now();
  function clearSession() {
    setSession(undefined);
    setFile(undefined);
    frozen.current = undefined;
    setUncertain(false);
  }
  async function ensureSession(renew: boolean) {
    if (session && !renew) return session;
    if (!capability?.supported || !canExecute) throw new Error('当前工具不可执行');
    const owner = await api.createSession({
      toolCode: capability.toolCode,
      toolVersion: capability.toolVersion,
      implementationDigest: capability.implementationDigest
    }, controller.current.signal);
    if (owner.toolCode !== capability.toolCode || owner.toolVersion !== capability.toolVersion || owner.implementationDigest !== capability.implementationDigest)
      throw new ApiError('validation', '调试会话与固定工具不匹配，请重新打开');
    return owner;
  }
  async function upload(value: File) {
    if (lock.current || uncertain || !canExecute || !capability) return;
    const maximum = BigInt(capability.maximumInputBytes);
    if (BigInt(value.size) > maximum) { setError(`文件超出大小限制（${capability.maximumInputBytes} 字节）`); return; }
    if (capability.contentTypes.length && !capability.contentTypes.includes(value.type)) { setError('文件类型不符合此工具要求'); return; }
    lock.current = true; setPending(true); setError(undefined); const current = epoch.begin('action');
    const renew = expired();
    if (renew) clearSession();
    try {
      const owner = await ensureSession(renew);
      if (!current()) return;
      const uploaded = await api.upload(owner.sessionId, value, controller.current.signal);
      if (!current()) return;
      setSession(owner);
      if (uploaded.status !== 'AVAILABLE') throw new Error('文件尚不可用，请重新上传');
      setFile(uploaded);
      setSourceArtifact(undefined);
      frozen.current = undefined;
    } catch (failure) {
      if (!current()) return;
      if (failure instanceof ApiError && failure.code === 'TOOL_DEBUG_SESSION_EXPIRED') {
        clearSession();
        setError('调试会话已过期，请重新上传文件');
      } else setError(toolDebugError(failure));
    } finally {
      if (current()) {
        lock.current = false;
        setPending(false);
      }
    }
  }
  async function submit(command?: Omit<ToolDebugCommand, 'idempotencyKey' | 'fileCode' | 'inputArtifactId'>) {
    if (lock.current || !canExecute || !capability?.supported) return;
    if (!uncertain && !command) return;
    // A retry must address the original session, even after its upload window closed.
    const renew = !uncertain && expired();
    if (renew && file) {
      clearSession();
      setError('调试会话已过期，请重新上传文件');
      return false;
    }
    if (sourceArtifact && !canRead) { setError('使用既有产物需要当前结果读取权限'); return; }
    lock.current = true; setPending(true); setError(undefined); clearValidation(); epoch.invalidate('run'); const current = epoch.begin('action');
    if (!uncertain && command) frozen.current = { ...command, idempotencyKey: crypto.randomUUID(), fileCode: file?.fileCode ?? null, inputArtifactId: sourceArtifact?.artifactId ?? null };
    let submitted = false;
    try {
      const owner = await ensureSession(renew);
      if (!current()) return;
      setSession(owner);
      submitted = true;
      const accepted = await api.submit(owner.sessionId, frozen.current!, controller.current.signal);
      if (!current()) return;
      if (accepted.sessionId !== owner.sessionId || accepted.toolCode !== tool.descriptor.code || accepted.toolVersion !== tool.descriptor.version) throw new Error('运行所属工具或会话不匹配');
      setUncertain(false); setAcceptedId(accepted.runId); setOutput(undefined);
      if (canRead) {
        setRun(accepted);
        if ((accepted.state === 'SUCCEEDED' && !accepted.resultAvailable) ||
            (accepted.state === 'FAILED' && !accepted.errorCode && !accepted.errorMessage)) {
          void refreshRun(accepted.runId);
        }
      }
      return true;
    } catch (failure) {
      if (!current()) return;
      if (failure instanceof ApiError && failure.code === 'TOOL_DEBUG_SESSION_EXPIRED') {
        clearSession();
        setError(file ? '调试会话已过期，请重新上传文件' : '调试会话已过期，请重新执行');
        return false;
      }
      // A timeout, response decoding error or server failure may follow a committed command.
      const knownRejection = failure instanceof ApiError && ['validation', 'permission', 'auth'].includes(failure.kind);
      setUncertain(submitted && !knownRejection);
      if (failure instanceof ApiError && failure.kind === 'validation') setValidationError(toolDebugError(failure));
      else setError(toolDebugError(failure));
      return false;
    } finally { if (current()) { lock.current = false; setPending(false); } }
  }
  function selectArtifact(artifact: ToolDebugRun['artifacts'][number], sourceRun: ToolDebugRun) {
    if (!canRead || !canExecute || lock.current || uncertain || !capability?.supported || capability.inputKind !== 'FILE' || !sourceRun.resultAvailable) return;
    const actual = sourceRun.artifacts.find(item => item.artifactId === artifact.artifactId);
    if (!actual || (capability.contentTypes.length && !capability.contentTypes.includes(actual.contentType)) || BigInt(actual.sizeBytes) > BigInt(capability.maximumInputBytes)) return;
    setSourceArtifact({ ...actual, sourceRunId: sourceRun.runId, sourceToolCode: sourceRun.toolCode, sourceToolVersion: sourceRun.toolVersion });
    clearSession();
  }
  const refreshRun = useCallback(async (id: string) => {
    if (!canRead) return;
    const current = epoch.begin('run');
    try {
      const value = await api.run(id, controller.current.signal);
      if (!current()) return;
      if (value.toolCode !== tool.descriptor.code || value.toolVersion !== tool.descriptor.version) throw new Error('运行不属于当前精确工具');
      if (value.runId !== id) throw new Error('运行编号响应不匹配');
      if (!value.resultAvailable || value.runId !== run?.runId) setOutput(undefined);
      setRun(value); setAcceptedId(value.runId); setError(undefined);
      if (value.resultAvailable) setOutputRevision(revision => revision + 1);
    } catch (failure) { if (current()) setError(toolDebugError(failure)); }
    finally { if (current()) setPollRevision(value => value + 1); }
  }, [api, canRead, epoch, tool.descriptor.code, tool.descriptor.version, run?.runId]);
  useEffect(() => {
    if (!canRead || !run || !activeToolDebugStates.has(run.state)) return;
    const timer = window.setTimeout(() => { void refreshRun(run.runId); }, 1500);
    return () => window.clearTimeout(timer);
  }, [run, canRead, refreshRun, pollRevision]);
  useEffect(() => {
    if (!canRead || !run?.resultAvailable) return;
    const current = epoch.begin('output');
    void api.output(run.runId, controller.current.signal).then(value => { if (current()) setOutput(value.literal); }).catch(failure => { if (current()) setError(toolDebugError(failure)); });
    return () => epoch.invalidate('output');
  }, [api, canRead, epoch, run?.runId, run?.resultAvailable, outputRevision]);
  return { capability, loading, reload: load, error: error ?? validationError, clearValidation, pending, uncertain, session, file, sourceArtifact, selectArtifact, upload, submit, run, acceptedId, output, refreshRun };
}
