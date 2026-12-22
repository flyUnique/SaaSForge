import { useFeedback } from '../../shared/design/useFeedback';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Descriptions, Input, Space, Spin, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type { AgentApprovalPreview } from '../../entities/agent/types';
import { approveAgentApproval, getAgentApprovalPreview, rejectAgentApproval } from '../../shared/api/agentApi';
import { createIdempotencyKey } from './createIdempotencyKey';

export type AgentApprovalDecisionDrawerProps = {
  open: boolean;
  approvalId?: string;
  approvalPending?: boolean;
  canDecide: boolean;
  onClose: () => void;
  onDecided?: () => void | Promise<void>;
};

type DecisionAttempt = { decision: 'APPROVE' | 'REJECT'; reason: string; key: string; completed: boolean };
const unavailableReasons: Record<string, string> = {
  AGENT_APPROVAL_DECISION_FORBIDDEN: '当前账号没有审批权限。',
  AGENT_APPROVAL_NOT_PENDING: '该操作已结束等待审批。',
  AGENT_APPROVAL_EXPIRED: '审批已过期，请由发起人重新发起操作。',
  AGENT_APPROVAL_ARGUMENTS_UNAVAILABLE: '操作参数已不可用，无法继续审批。',
  AGENT_APPROVAL_SELF_DECISION_FORBIDDEN: '不能审批自己发起的操作，请交由其他审批人处理。',
  AGENT_APPROVAL_ALREADY_DECIDED: '你已提交过决定，请等待其他审批人处理。'
};

export function AgentApprovalDecisionDrawer({
  open, approvalId, approvalPending = true, canDecide, onClose, onDecided
}: AgentApprovalDecisionDrawerProps) {
  const { message } = useFeedback();
  const [preview, setPreview] = useState<AgentApprovalPreview>();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);
  const [completed, setCompleted] = useState(false);
  const [reload, setReload] = useState(0);
  const [now, setNow] = useState(Date.now);
  const expiresAt = preview?.detail.approval.expiresAt ? Date.parse(preview.detail.approval.expiresAt) : undefined;
  const expired = expiresAt !== undefined && expiresAt <= now;
  const attempt = useRef<DecisionAttempt>();
  const generation = useRef(0);
  const mutationBusy = useRef(false);

  useEffect(() => {
    generation.current += 1;
    setPreview(undefined);
    setError(undefined);
    setReason('');
    setCompleted(false);
    setBusy(false);
    setLoading(false);
    mutationBusy.current = false;
    attempt.current = undefined;
    return () => { generation.current += 1; };
  }, [open, approvalId]);

  useEffect(() => {
    if (!open || !approvalId) return;
    let current = true;
    setLoading(true);
    setError(undefined);
    getAgentApprovalPreview(approvalId).then((value) => {
      if (!current) return;
      setPreview(value);
      setNow(Date.now());
    }).catch((caught: unknown) => {
      if (!current) return;
      setPreview(undefined);
      setError(caught instanceof Error ? caught.message : '无法读取审批预览');
    }).finally(() => {
      if (current) setLoading(false);
    });
    return () => { current = false; };
  }, [open, approvalId, reload]);

  useEffect(() => {
    if (!open || expiresAt === undefined || expired) return;
    const timer = setTimeout(() => setNow(Date.now()), Math.max(0, Math.min(expiresAt - Date.now(), 2147483647)));
    return () => clearTimeout(timer);
  }, [open, expiresAt, expired, now]);

  async function decide(decision: DecisionAttempt['decision']) {
    if (!approvalId || loading || !preview?.canDecide || !canDecide || mutationBusy.current || completed || !reason.trim()) return;
    if (!attempt.current && (!approvalPending || (expiresAt !== undefined && expiresAt <= Date.now()))) return;
    if (attempt.current && attempt.current.decision !== decision) return;
    const token = generation.current;
    const current = attempt.current ?? { decision, reason: reason.trim(), key: createIdempotencyKey('agent-decision'), completed: false };
    attempt.current = current;
    mutationBusy.current = true;
    setBusy(true);
    setError(undefined);
    try {
      const submit = decision === 'APPROVE' ? approveAgentApproval : rejectAgentApproval;
      const result = await submit(approvalId, { safeReason: current.reason, decisionEventId: current.key });
      current.completed = true;
      if (generation.current !== token) return;
      setCompleted(true);
      setPreview({ ...preview, detail: result.detail, canDecide: false });
      message.success('审批决定已提交');
      try {
        await onDecided?.();
      } catch {
        if (generation.current === token) setError('决定已提交，但列表刷新失败。可关闭窗口后刷新列表。');
      }
    } catch (caught) {
      if (generation.current === token) setError(caught instanceof Error ? caught.message : '审批提交失败');
    } finally {
      if (generation.current === token) {
        mutationBusy.current = false;
        setBusy(false);
      }
    }
  }

  const unavailable = !canDecide ? '当前账号没有审批权限。'
    : !approvalPending ? unavailableReasons.AGENT_APPROVAL_NOT_PENDING
    : expired ? (attempt.current ? '审批已过期，可继续确认之前提交的同一决定。' : unavailableReasons.AGENT_APPROVAL_EXPIRED)
    : preview?.decisionUnavailableReason
      ? unavailableReasons[preview.decisionUnavailableReason] ?? `暂不可审批：${preview.decisionUnavailableReason}`
      : !preview?.canDecide && preview ? '当前操作暂不可审批。' : undefined;
  const disabled = loading || busy || completed || ((!approvalPending || expired) && !attempt.current)
    || !canDecide || !preview?.canDecide || !reason.trim();
  return (
    <Drawer title="审批操作" open={open} width={720} closable={!busy} maskClosable={!busy} keyboard={!busy}
      onClose={() => { if (!mutationBusy.current) onClose(); }} destroyOnHidden footer={
      <Space>
        <Button aria-label="关闭审批" disabled={busy} onClick={() => { if (!mutationBusy.current) onClose(); }}>关闭</Button>
        <Button disabled={busy || loading || (!!attempt.current && !completed)} onClick={() => setReload(value => value + 1)}>刷新审批</Button>
        <Button autoInsertSpace={false} disabled={disabled || attempt.current?.decision === 'APPROVE'} onClick={() => void decide('REJECT')}>拒绝执行</Button>
        <Button autoInsertSpace={false} type="primary" disabled={disabled || attempt.current?.decision === 'REJECT'} loading={busy} onClick={() => void decide('APPROVE')}>批准执行</Button>
      </Space>
    }>
      <Space direction="vertical" style={{ width: '100%' }} size={16}>
        {loading ? <div role="status" aria-live="polite"><Spin /> 正在加载审批预览…</div> : null}
        {error ? <Alert type="error" showIcon message={error} /> : null}
        {preview ? <>
          <Typography.Title level={5}>{preview.capabilityCode} · v{preview.capabilityVersion}</Typography.Title>
          <Descriptions size="small" column={1} items={[
            { key: 'risk', label: '风险等级', children: preview.detail.approval.riskLevel },
            { key: 'requester', label: '发起人', children: `${preview.requesterType} · ${preview.requesterId ?? '系统'}` },
            { key: 'progress', label: '审批进度', children: `${preview.detail.approval.acceptedDecisionCount} / ${preview.detail.approval.requiredDecisionCount}` },
            { key: 'expiry', label: '截止时间', children: preview.detail.approval.expiresAt ?? '—' }
          ]} />
          <Typography.Text strong>待执行参数</Typography.Text>
          <Typography.Text type="secondary">仅显示允许审批人查看的字段，其余字段已脱敏。</Typography.Text>
          {preview.previewTruncated ? <Alert type="warning" showIcon message="预览已截断，部分参数未完整显示。请在确认操作范围后作出决定。" /> : null}
          {preview.argumentsAvailable
            ? <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(preview.arguments, null, 2)}</pre>
            : <Alert type="warning" message="操作参数已不可用" />}
          {unavailable && !completed ? <Alert type="info" showIcon message={unavailable} /> : null}
          <label htmlFor="agent-approval-reason">审批原因</label>
          <Input.TextArea id="agent-approval-reason" value={reason} onChange={(event) => setReason(event.target.value)}
            disabled={busy || completed || !!attempt.current || !approvalPending || !preview.canDecide || !canDecide} maxLength={500} rows={3}
            placeholder="说明批准或拒绝的依据，请勿填写敏感信息" />
          {attempt.current && !completed && !busy ? <Typography.Text type="secondary">提交结果尚未确认。再次点击原操作会安全重试同一决定。</Typography.Text> : null}
          {preview.detail.decisions.length ? <>
            <Typography.Text strong>审批记录</Typography.Text>
            {preview.detail.decisions.map((item) => <div key={item.decisionId}>
              <Typography.Text>{item.decision === 'APPROVE' ? '批准' : '拒绝'} · {item.actorType} · {item.actorId ?? '系统'}</Typography.Text>
              <p>{item.safeReason}</p><Typography.Text type="secondary">{item.decidedAt}</Typography.Text>
            </div>)}
          </> : null}
        </> : null}
      </Space>
    </Drawer>
  );
}
