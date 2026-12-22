import { useEffect, useRef, useState } from 'react';

import type { AgentRunReplay } from '../../entities/agent/types';
import { getAgentRunReplayReceipt, replayAgentRun } from '../../shared/api/agentApi';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import {
  isAgentAdmissionRejection, reconcileAgentReplay, rememberAgentReplay, type ReplayIntent
} from './agentSendConfirmation';

type Options = {
  runId: string;
  target: string;
  allowed: boolean;
  terminal: boolean;
  principalId: string;
  onAccepted: (replay: AgentRunReplay, recovered: boolean) => void;
};

/** The owning drawer is keyed by session, resource, principal and access. Checking a receipt is always read-only. */
export function useAgentRunReplay({ runId, target, allowed, terminal, principalId, onAccepted }: Options) {
  const lock = useSubmissionLock();
  const confirm = useConfirmAction();
  const controller = useRef<AbortController>();
  const [session] = useState(getAuthSessionVersion);
  const [recovery, setRecovery] = useState(() => allowed ? reconcileAgentReplay(target, runId) : undefined);
  const [error, setError] = useState<string>();
  const [missing, setMissing] = useState(false);
  const pending = recovery?.pending;
  useEffect(() => () => controller.current?.abort(), []);

  function restore(acknowledged?: ReplayIntent) {
    setMissing(false);
    setError(undefined);
    setRecovery(reconcileAgentReplay(target, runId, acknowledged));
  }

  function perform(action: 'submit' | 'check' | 'retry', content?: unknown) {
    return lock.run(async () => {
      if (!allowed || !terminal || recovery?.issue || getAuthSessionVersion() !== session) return;
      if (action === 'submit' ? pending : !pending) return;
      if (action === 'retry' && (!missing || (pending?.mode === 'FORK') !== (content !== undefined))) return;
      const stored = reconcileAgentReplay(target, runId);
      if (stored?.issue || (session && (stored?.pending?.key !== pending?.key || stored?.pending?.mode !== pending?.mode))) {
        setRecovery(stored);
        setMissing(false);
        return;
      }
      const request = new AbortController();
      controller.current = request;
      const current = () => !request.signal.aborted && session === getAuthSessionVersion();
      let intent = pending;
      setError(undefined);
      setMissing(false);
      try {
        intent ??= rememberAgentReplay(target, runId, content === undefined ? 'REPLAY' : 'FORK');
        const replay = action === 'check'
          ? await getAgentRunReplayReceipt(runId, intent.key, request.signal)
          : await replayAgentRun(runId, { idempotencyKey: intent.key, ...(content === undefined ? {} : { content }) });
        if (!current()) return;
        if (!replay) {
          setMissing(true);
          return;
        }
        if (replay.sourceRunId !== runId || replay.mode !== intent.mode
          || replay.requestedByType !== 'SYS_USER' || replay.requestedById !== principalId) {
          throw new Error('回执与待核对的运行、重放方式或操作人不一致。');
        }
        restore(intent);
        onAccepted(replay, action === 'check');
      } catch (caught) {
        if (!current()) return;
        if (!intent) {
          setRecovery({ issue: { cause: caught } });
          return;
        }
        if (action === 'submit' && isAgentAdmissionRejection(caught)) restore(intent);
        else setRecovery({ pending: intent });
        setError(caught instanceof Error && caught.message ? caught.message : '暂时无法确认重放结果。');
      }
    });
  }

  async function discard() {
    if (!pending || lock.isLocked() || !allowed) return;
    const accepted = await confirm({
      title: '移除本标签页的核对记录？',
      content: '已提交的运行会继续执行。移除后再发起相同操作，可能重复创建运行。建议先查看重放记录。',
      danger: true, okText: '移除核对记录', cancelText: '保留记录'
    });
    if (accepted && !lock.isLocked() && session === getAuthSessionVersion()) restore(pending);
  }

  return {
    busy: lock.pending, error, pending, missing, issue: recovery?.issue,
    clearError: () => setError(undefined),
    restore: () => restore(), discard, check: () => perform('check'),
    submit: (content?: unknown) => perform(pending ? 'retry' : 'submit', content)
  };
}
