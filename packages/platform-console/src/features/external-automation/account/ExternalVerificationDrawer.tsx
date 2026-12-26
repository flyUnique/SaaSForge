import { Alert, Button, Descriptions, Input, Space } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { AsyncJobRecord } from '../../../entities/async-job/types';
import { getAsyncJob } from '../../../shared/api/asyncJobApi';
import { answerExternalAuthChallenge, getExternalAuthChallenge, type ExternalAuthChallenge } from '../../../shared/api/externalAutomationApi';
import { ApiError } from '../../../shared/api/httpClient';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

const terminalStatuses = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMEOUT']);

/** One accepted verification job. Codes stay in this open drawer and are never replayed automatically. */
export function ExternalVerificationDrawer({ jobId, accountId, accountAlias, canAnswer, onClose, onUpdated, returnFocusTo }: {
  returnFocusTo?: DrawerFocusReturnTarget;
  jobId: string; accountId: string; accountAlias: string; canAnswer: boolean; onClose: () => void; onUpdated: () => void;
}) {
  const requests = useRequestEpoch();
  const [job, setJob] = useState<AsyncJobRecord>();
  const [challenge, setChallenge] = useState<ExternalAuthChallenge>();
  const [code, setCode] = useState('');
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [unknown, setUnknown] = useState(false);
  const [now, setNow] = useState(Date.now());
  const lock = useRef(false);
  const reading = useRef(false);
  const refreshedTerminal = useRef<string>();
  const load = useCallback(async () => {
    if (lock.current || reading.current) return;
    const isCurrent = requests.begin('read');
    reading.current = true;
    setLoading(true);
    try {
      const current = await getAsyncJob(jobId);
      if (!isCurrent()) return;
      if (current.jobId !== jobId || current.jobType !== 'external-account-verify' || current.payload.externalSiteAccountId !== accountId) throw new Error('验证任务与当前账号不一致');
      const challengeId = current.status === 'WAITING_INPUT' ? current.resultPayload.challengeId : undefined;
      const next = typeof challengeId === 'string' && /^[1-9]\d*$/.test(challengeId) ? await getExternalAuthChallenge(challengeId) : undefined;
      if (!isCurrent()) return;
      if (next && (next.jobId !== jobId || next.externalSiteAccountId !== accountId)) throw new Error('验证码请求与当前任务不一致');
      setJob(current); setChallenge(next); setError(undefined); setNow(Date.now());
      if (!next || next.status !== 'PENDING') { setCode(''); setUnknown(false); }
    } catch (failure) {
      if (isCurrent()) { setChallenge(undefined); setCode(''); setError(failure instanceof Error ? failure.message : '验证状态读取失败'); }
    } finally {
      reading.current = false;
      if (isCurrent()) setLoading(false);
    }
  }, [requests, jobId, accountId]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => {
    if (!job || !terminalStatuses.has(job.status) || refreshedTerminal.current === job.status) return;
    refreshedTerminal.current = job.status;
    onUpdated();
  }, [job, onUpdated]);
  useEffect(() => {
    if (job && terminalStatuses.has(job.status)) return;
    const timer = window.setInterval(() => { setNow(Date.now()); if (document.visibilityState !== 'hidden') void load(); }, 3000);
    return () => window.clearInterval(timer);
  }, [load, job]);
  async function answer() {
    if (!challenge || !canAnswer || lock.current || unknown || challenge.status !== 'PENDING' || Date.parse(challenge.expiresAt) <= Date.now() || !code.trim()) return;
    lock.current = true; requests.invalidate('read');
    const isCurrent = requests.begin('answer');
    setBusy(true); setError(undefined);
    try {
      const answered = await answerExternalAuthChallenge(challenge.challengeId, code);
      if (!isCurrent()) return;
      if (answered.challengeId !== challenge.challengeId || answered.jobId !== jobId || answered.externalSiteAccountId !== accountId) throw new Error('验证码提交回执与当前任务不一致');
      setCode(''); setChallenge(answered); setUnknown(false); onUpdated();
    } catch (failure) {
      if (!isCurrent()) return;
      const rejected = failure instanceof ApiError && [400, 401, 403, 404, 422, 429].includes(failure.status ?? 0);
      if (!rejected) { setUnknown(true); setCode(''); }
      setError(failure instanceof Error ? failure.message : '验证码提交失败');
    } finally {
      lock.current = false;
      if (isCurrent()) setBusy(false);
    }
  }
  const expired = !!challenge && Date.parse(challenge.expiresAt) <= now;
  return <DetailDrawer open {...(returnFocusTo && { returnFocusTo })} title={`账号验证 · ${accountAlias}`} width={640} destroyOnHidden closable={!busy} maskClosable={!busy} keyboard={!busy} onClose={() => { if (!lock.current) onClose(); }}>
    <Space direction="vertical" style={{ width: '100%' }}>
      <Button loading={loading} disabled={busy} onClick={() => void load()}>刷新验证状态</Button>
      <Descriptions column={1} items={[
        { key: 'job', label: '任务 ID', children: jobId },
        { key: 'status', label: '执行状态', children: job?.status ?? '读取中' },
        { key: 'outcome', label: '验证结果', children: typeof job?.resultPayload.outcome === 'string' ? job.resultPayload.outcome : '尚未确认' }
      ]} />
      {job?.lastError && <Alert type="warning" showIcon message={job.lastError} />}
      {job?.status === 'WAITING_INPUT' && !challenge && !error && !loading && <Alert type="info" message="任务正在等待输入，尚未返回可处理的验证码请求，请刷新状态。" />}
      {error && <Alert type="error" showIcon message={error} />}
      {unknown && <Alert type="warning" showIcon message="验证码提交结果尚未确认，请刷新状态。原验证码不会自动重发。" />}
      {job?.status === 'SUCCEEDED' && <Alert type={job.resultPayload.outcome === 'VERIFIED' ? 'success' : 'info'} message={job.resultPayload.outcome === 'VERIFIED' ? '账号验证已通过' : '任务已完成，请结合验证结果与账号状态核对。'} />}
      {challenge && <>
        <p>验证码方式：{challenge.type} · 截止：{challenge.expiresAt} · 状态：{challenge.status}</p>
        {expired && <Alert type="warning" message="验证码请求已过期，请刷新任务状态。" />}
        {challenge.status === 'PENDING' && !unknown && <>
          {!canAnswer && <Alert type="info" message="需要外部账号维护权限才能提交验证码。" />}
          <label htmlFor="external-verification-code">验证码</label>
          <Input.Password id="external-verification-code" autoComplete="one-time-code" value={code} onChange={event => setCode(event.target.value)} disabled={!canAnswer || busy || expired} maxLength={256} />
          <Button type="primary" loading={busy} disabled={!canAnswer || expired || !code.trim()} onClick={() => void answer()}>确认并提交验证码</Button>
        </>}
      </>}
    </Space>
  </DetailDrawer>;
}
