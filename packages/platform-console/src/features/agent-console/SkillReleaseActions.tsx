import { Alert, Button, Input, Space, Typography } from 'antd';
import { useLayoutEffect, useRef, useState } from 'react';
import type {
  AgentSkillRelease, AgentSkillRetirementImpact, AgentSkillSummary, SkillLifecycleTarget,
  SkillOperationIntent, SkillOperationReceipt
} from '../../entities/agent/types';
import { getAgentSkillRetirementImpact } from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { createIdempotencyKey } from './createIdempotencyKey';
import {
  executeSkillOperation, missingSkillOperation, pendingSkillOperations, reconcileSkillOperation,
  skillActionNames, UnconfirmedSkillOperation
} from './skillOperations';
import { SkillImpactDetails, SkillImpactSummary, impactSummary } from './SkillImpactDetails';

type Action = SkillLifecycleTarget['action'];
type Props = {
  definition: AgentSkillSummary;
  release?: AgentSkillRelease;
  manage: boolean;
  publish: boolean;
  security: boolean;
  remove: boolean;
  busy: boolean;
  reason: string;
  onReason: (value: string) => void;
  onBegin: (trigger: HTMLElement) => (attached: boolean) => void;
  onEditing: (value: boolean) => void;
  onPublish: (trigger: HTMLElement) => Promise<void>;
  onComplete: (receipt: SkillOperationReceipt) => Promise<void>;
  onStale: (explanation?: string) => Promise<void>;
};

const consequence = {
  ABANDON: '废弃后该候选版本无法发布。版本内容和操作记录会保留，已发布的其他版本不受影响。',
  RETIRE: '停用后，新执行将无法使用该版本，已有记录会保留。',
  SECURITY_RETIRE: '即使仍有引用，也会立即阻断对该版本的后续使用。在途执行可能失败，已发生的外部操作无法撤回。',
  DELETE_EMPTY: '仅能删除从未产生版本和引用的空目录。删除后无法恢复，操作记录将保留。'
};

function operationError(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.code) {
      case 'AGENT_SKILL_RELEASE_IN_USE': return '该版本已被引用。请取消后重新检查，处理依赖再操作。';
      case 'AGENT_SKILL_RELEASE_NOT_STAGED': return '仅可废弃待发布的版本。请核对最新状态。';
      case 'AGENT_SKILL_DEFINITION_NOT_EMPTY': return '目录已有版本或引用，无法删除。请核对最新状态。';
      case 'AGENT_SKILL_DEFINITION_VERSION_CONFLICT':
      case 'AGENT_SKILL_RELEASE_VERSION_CONFLICT': return '版本已变化。请取消后核对最新状态。';
      case 'AGENT_SKILL_OPERATION_KEY_CONFLICT': return '操作信息与原请求不符，请核对原操作结果。';
    }
  }
  return error instanceof Error ? error.message : '操作失败，请重新检查';
}

export function SkillReleaseActions({
  definition, release, manage, publish, security, remove, busy, reason, onReason, onBegin, onEditing,
  onPublish, onComplete, onStale
}: Props) {
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const [target, setTarget] = useState<SkillLifecycleTarget>();
  const [impact, setImpact] = useState<AgentSkillRetirementImpact>();
  const [checking, setChecking] = useState(false);
  const feedback = useRef<HTMLDivElement>(null);
  const [error, setError] = useState<string>();
  const [pending, setPending] = useState<SkillOperationIntent>();
  const [retry, setRetry] = useState(false);

  const [retryReason, setRetryReason] = useState<string>();

  const started = useRef<Action>();
  const actions = useRef<Partial<Record<Action, HTMLElement | null>>>({});
  const notice = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    if (target) {
      (feedback.current ?? notice.current)?.focus();
      return;
    }
    const action = started.current;
    started.current = undefined;
    if (action) actions.current[action]?.focus();
  }, [target]);

  function actionButton(action: Action, label: string, disabled = false) {
    return <Button ref={node => { actions.current[action] = node; }} danger
      disabled={busy || disabled} onClick={() => start(action)}>{label}</Button>;
  }

  async function check(next: SkillLifecycleTarget, page = 1) {
    feedback.current?.focus();
    const current = requests.begin('impact');
    setChecking(true);
    setImpact(undefined);
    setError(undefined);
    try {
      const result = await getAgentSkillRetirementImpact(next, page);
      if (!current()) return;
      if (result.status !== release?.status || result.versionNo !== next.expectedVersionNo) {
        await onStale();
      } else setImpact(result);
    } catch (caught) {
      if (current()) setError(operationError(caught));
    } finally {
      if (current()) setChecking(false);
    }
  }

  function start(action: Action) {
    const next = {
      action, metadataScope: definition.metadataScope, definitionId: definition.definitionId,
      releaseId: release?.releaseId, expectedVersionNo: release?.versionNo ?? definition.versionNo
    };
    try {
      const existing = pendingSkillOperations().find(item => item.definitionId === next.definitionId
        && item.metadataScope === next.metadataScope && item.releaseId === next.releaseId);
      setError(undefined);
      setPending(existing);
      setRetryReason(undefined);
      setRetry(false);
      started.current = action;
      setTarget(existing ?? next);
      onEditing(true);
      if (!existing && release) void check(next);
    } catch {
      setError('无法核对待处理操作，请检查浏览器存储后重试。');
    }
  }

  function cancel() {
    requests.invalidate('impact');
    setChecking(false);
    setError(undefined);
    setTarget(undefined);
    setPending(undefined);
    setRetryReason(undefined);
    setImpact(undefined);
    onReason('');
    onEditing(false);
  }

  function unresolved(intent: SkillOperationIntent, lookupError: unknown) {
    setPending(intent);
    setImpact(undefined);
    const missing = missingSkillOperation(lookupError);
    setRetry(missing && intent.expectedVersionNo === (release?.versionNo ?? definition.versionNo)
      && { ABANDON: manage, RETIRE: publish, SECURITY_RETIRE: security, DELETE_EMPTY: remove }[intent.action]);
    setError(missing ? '暂未查到回执，请稍后再查。重试时须使用原操作原因。' : '暂时无法核对结果，请稍后再查。');
  }

  async function lookup(intent: SkillOperationIntent, trigger: HTMLElement) {
    const current = requests.begin('write');
    const finish = onBegin(trigger);
    try {
      const result = await reconcileSkillOperation(intent);
      if (current()) await onComplete(result);
    } catch (caught) {
      if (current()) unresolved(intent, caught);
    } finally {
      finish(current());
    }
  }

  const ready = target && (!pending || retry) && !checking && !busy && reason.trim().length > 0
    && !reason.includes('\0')
    && (target.action === 'DELETE_EMPTY' ? !error || retry : target.action === 'ABANDON' ? impact?.canAbandon : impact?.canRetire);

  async function submit(trigger: HTMLElement) {
    if (!target || !ready) return;
    const action = target.action;
    const label = skillActionNames[action];
    const intent = pending ?? { ...target, idempotencyKey: createIdempotencyKey('skill-action') };
    await confirm({
      title: `${label} ${definition.skillName}${release ? ' r' + release.releaseNo : ''}？`,
      content: <div style={{ overflowWrap: 'anywhere' }}>
        <p>{target.metadataScope === 'APP' ? '应用' : '租户'} · 目录 ID {target.definitionId}
          {release && ` · 版本 ID ${release.releaseId}`} · 修订 {target.expectedVersionNo}</p>
        <p>{consequence[action]}</p>
        {impact && <p>{impactSummary(impact)}{impact.hasOtherBlockers && '，另有不可见的阻断项'}。</p>}
        <p>操作原因 · {reason.trim()}</p>
      </div>,
      danger: true, okText: `确认${label}`, canRetry: () => false, getErrorMessage: operationError,
      onConfirm: async () => {
        const current = requests.begin('write');
        const finish = onBegin(trigger);
        setError(undefined);
        setImpact(undefined);
        try {
          const result = await executeSkillOperation({ ...intent, reason: reason.trim() });
          if (current()) await onComplete(result);
        } catch (caught) {
          if (!current()) return;
          if (caught instanceof UnconfirmedSkillOperation) {
            setRetryReason(reason);
            unresolved(intent, caught.lookupError);
          } else {
            setRetryReason(undefined);
            setPending(undefined);
            setRetry(false);
            if (caught instanceof ApiError && caught.status === 409) {
              if (action === 'DELETE_EMPTY') setError('请重新加载目录详情，核对版本与关联后再操作。');
              await onStale(operationError(caught));
            } else setError(operationError(caught));
          }
          throw caught;
        } finally {
          finish(current());
        }
      }
    });
  }

  return <Space direction="vertical" style={{ width: '100%' }}>
    {!target && <Space wrap>
      {release && publish && <>
        <Button disabled={busy || release.status !== 'STAGED'} onClick={event => void onPublish(event.currentTarget)}>发布所选版本</Button>
        {actionButton('RETIRE', '停用所选版本', release.status !== 'ACTIVE')}
      </>}
      {release && manage && release.status === 'STAGED' &&
        actionButton('ABANDON', '废弃所选版本')}
      {release && security && release.status === 'ACTIVE' &&
        actionButton('SECURITY_RETIRE', '安全退役')}
      {!release && remove && actionButton('DELETE_EMPTY', '删除空目录')}
    </Space>}
    {target && <div ref={notice} tabIndex={-1}>
      <Alert type={target.action === 'RETIRE' ? 'info' : 'warning'} showIcon
        message={skillActionNames[target.action] + (release ? ' r' + release.releaseNo : '空目录')}
        description={consequence[target.action]} />
      {pending && <Alert type="warning" message="操作结果待核对" description={`请求标识 ${pending.idempotencyKey}`}
        style={{ overflowWrap: 'anywhere' }} action={<Button disabled={busy || checking} onClick={event => void lookup(pending, event.currentTarget)}>查询操作结果</Button>} />}
    </div>}
    {target && release && (!pending || retry) ? <div ref={feedback} tabIndex={-1} role="group" aria-label="引用检查">
      {error && <Alert type="error" message={error} showIcon />}
      {checking && <div role="status">正在检查版本引用和在途执行…</div>}
      {impact && <SkillImpactSummary impact={impact} />}
    </div> : error && <Alert type="error" message={error} showIcon />}
    {target && (!pending || retry) && <>
      {impact && <SkillImpactDetails impact={impact} busy={busy} onPage={page => void check(target, page)} />}
      {release && <Button disabled={checking || busy} onClick={() => void check(target)}>重新检查</Button>}
      <label>
        <Typography.Text strong>操作原因（必填）</Typography.Text>
        <Input.TextArea aria-label="操作原因" value={reason} maxLength={1000} showCount rows={3}
          disabled={busy} readOnly={Boolean(pending && retryReason)} onChange={event => onReason(event.target.value)} />
      </label>
      {reason.includes('\0') && <div role="alert">请移除操作原因中的空字符。</div>}
      <Button danger type="primary" disabled={!ready} onClick={event => void submit(event.currentTarget)}>
        继续{skillActionNames[target.action]}
      </Button>
    </>}
    {target && <Button onClick={cancel} disabled={busy}>取消操作</Button>}
  </Space>;
}
