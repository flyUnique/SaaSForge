import { useEffect, useRef, useState } from 'react';
import type { ImActionCard, ImActionPreview } from '../../entities/im/actions';
import type { ImDecide } from '../../entities/im/requests';
import { imApi, prepareImDecision } from '../../shared/api/im/imApi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import * as w from '../../shared/api/wire';
import { readImAuthority, watchImAuthority } from './imAuthority';
import { clearImControl, rememberImControl } from './imControlRecovery';
import { imCursors } from './imHelpers';
import { imError } from './imUi';
import { useImControlRecovery } from './useImControlRecovery';
import { useImControlScope } from './useImControlScope';

type PendingDecision = ImDecide & { actionId: string; operation: ReturnType<typeof prepareImDecision> };
const previewTimeout = '审批资格核验超时，请重新核验';

function parseDecision(value: unknown): PendingDecision {
  const saved = w.record({ actionId: w.id, body: w.text })(value);
  const body = w.record({ decision: w.oneOf(['APPROVE', 'REJECT'] as const), reason: w.text })(JSON.parse(saved.body));
  const operation = prepareImDecision(saved.actionId, body);
  if (operation.body !== saved.body || body.reason.length > 1000) throw new w.WireContractError('approval decision');
  return { actionId: saved.actionId, operation, ...body };
}

function matchesCard(card: ImActionCard, detail: ImActionPreview['detail']) {
  return detail.approval.approvalId === card.approvalId && detail.approval.runId === card.runId
    && detail.decisions.every(row => row.approvalId === card.approvalId);
}

async function readPreview(card: ImActionCard, signal: AbortSignal) {
  const value = await imApi.actionPreview(card.actionId, signal);
  if (!matchesCard(card, value.detail)) throw new Error('审批记录与当前卡片不匹配，请刷新审批列表');
  return value;
}

function sameReview(previous: ImActionPreview, current: ImActionPreview) {
  const before = previous.detail.approval;
  const after = current.detail.approval;
  return before.versionNo === after.versionNo && before.frozenArgumentDigest === after.frozenArgumentDigest
    && before.toolCallId === after.toolCallId && before.riskLevel === after.riskLevel
    && previous.capabilityCode === current.capabilityCode && previous.capabilityVersion === current.capabilityVersion
    && previous.argumentsAvailable === current.argumentsAvailable && previous.previewTruncated === current.previewTruncated;
}

export function useImActionDecision(id: string, canDecide: boolean, onChanged: () => void) {
  const scope = useImControlScope();
  const key = `decision:${id}`;
  const { snapshot: pending, update: setPending, issue, reload } = useImControlRecovery(key, parseDecision);
  // A saved decision can open the review, but only a current card allows preview and submission.
  const [selected, setSelected] = useState<ImActionCard | 'resume' | undefined>(pending ? 'resume' : undefined);
  const [reason, setReason] = useState('');
  const [preview, setPreview] = useState<ImActionPreview>();
  const [previewError, setPreviewError] = useState('');
  const [receipt, setReceipt] = useState('');
  const selection = useRef(0);

  function select(card?: ImActionCard | 'resume') {
    selection.current++;
    setSelected(card);
    setReason('');
    setPreview(undefined);
    setPreviewError('');
    scope.setError('');
    if (card) setReceipt('');
  }

  useEffect(() => {
    if (!selected || selected === 'resume' || scope.busy) return;
    return watchImAuthority({
      immediate: true,
      read: signal => { setPreview(undefined); return readPreview(selected, signal); },
      accept: value => { setPreview(value); setPreviewError(''); },
      fail: error => { setPreview(undefined); setPreviewError(imError(error)); },
      withdraw: () => setPreview(undefined),
      timeoutMessage: previewTimeout
    }).stop;
  }, [selected, scope.busy]);

  function complete(message: string) {
    clearImControl(key);
    setPending();
    select();
    setReceipt(message);
    onChanged();
  }

  function reconcile() {
    if (!pending || !selected || scope.busy) return;
    const revision = selection.current;
    setSelected('resume');
    setPreview(undefined);
    void scope.run(signal => readImAuthority(signal,
      request => imApi.actions(id, imCursors.target(pending.actionId), request), '审批核对超时，请重试'), cards => {
      if (selection.current !== revision) return;
      const card = cards.find(row => row.actionId === pending.actionId);
      if (!card) { scope.setError('原审批卡当前不可用，结果仍未知'); return; }
      if (card.used) { complete('原审批卡已使用；无法从此卡恢复决定详情'); return; }
      setSelected(card);
    });
  }

  function decide(decision: ImDecide['decision']) {
    if (!selected || selected === 'resume' || !canDecide || !preview?.canDecide || scope.busy || issue) return;
    if (pending ? pending.actionId !== selected.actionId || pending.decision !== decision : !reason.trim()) return;
    const { actionId } = selected;
    const request = pending ?? { actionId, decision, reason, operation: prepareImDecision(actionId, { decision, reason }) };
    const revision = selection.current;
    setPreview(undefined);
    if (pending) setSelected('resume');
    void scope.run(async signal => {
      const current = await readImAuthority(signal, check => readPreview(selected, check), previewTimeout);
      if (!scope.current() || selection.current !== revision || signal.aborted) return;
      if (!current.canDecide) throw new Error(current.decisionUnavailableReason ?? '当前不可审批');
      if (!sameReview(preview, current)) throw new Error('审批内容已变化，请核对更新后的预览');
      if (!pending) {
        rememberImControl(key, { actionId, body: request.operation.body });
        setPending(request);
        setSelected('resume');
      }
      try {
        const result = await request.operation.execute(signal);
        if (!matchesCard(selected, result.detail) || result.changed === result.idempotentReplay
          || result.detail.approval.frozenArgumentDigest !== current.detail.approval.frozenArgumentDigest) {
          throw new Error('审批回执与原请求不匹配，请核对原审批');
        }
      } catch (error) {
        // Rejection of a retry cannot resolve the outcome of the original submission.
        if (!pending && scope.current() && isMutationRejected(error)) {
          clearImControl(key);
          setPending();
          if (selection.current === revision) setSelected(selected);
        }
        throw error;
      }
      if (scope.current()) complete('审批决定已接收');
    });
  }

  return {
    selected, select, reason, setReason, preview, pending, receipt, reconcile, decide,
    busy: scope.busy, error: scope.error || previewError, issue, reload,
    canRetry: !!pending && selected !== 'resume' && canDecide && preview?.canDecide && !scope.busy
  };
}
