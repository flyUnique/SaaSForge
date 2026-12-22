import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { AiInvocation } from '../../entities/ai/types';
import { listAiInvocations } from '../../shared/api/aiInvocationApi';
import { MAX_PAGE_SIZE, type PageResult } from '../../shared/api/pageTypes';
import { integerValue, objectValue } from '../../shared/api/strictValues';
import { stopAgentRunReads } from './useAgentRunPolling';

type Calls = Pick<PageResult<AiInvocation>, 'items' | 'pageNo' | 'total' | 'hasNext'>;
type Selection = { runId?: string; terminal: boolean };
type Result = { owner: Selection; calls?: Calls; busy: boolean; error?: string };

function mergeCalls(runId: string, page: PageResult<AiInvocation>, previous?: Calls): Calls {
  const items = [...(previous?.items ?? []), ...page.items];
  if (page.pageNo !== (previous?.pageNo ?? 0) + 1 || page.pageSize !== MAX_PAGE_SIZE
    || (previous && previous.total !== page.total) || page.totalPages !== Math.ceil(page.total / MAX_PAGE_SIZE)
    || items.length !== Math.min(page.total, page.pageNo * MAX_PAGE_SIZE) || page.hasNext !== (items.length < page.total)
    || new Set(items.map(item => item.invocationId)).size !== items.length) {
    throw new Error('模型调用列表已变化，请刷新后重试。');
  }
  if (page.items.some(item => item.bizType !== 'AGENT_RUN' || item.bizId !== runId)) {
    throw new Error('模型调用与当前运行不一致，请刷新后重试。');
  }
  return { items, pageNo: page.pageNo, total: page.total, hasNext: page.hasNext };
}

/** A partial list or a missing measurement cannot establish a token total. */
function invocationTokens(calls: Pick<Calls, 'items' | 'hasNext'>) {
  if (calls.hasNext) return undefined;
  let total = 0n;
  for (const item of calls.items) {
    try {
      const summary = objectValue(JSON.parse(item.resultSummaryPayload));
      const usage = summary.streamAccounting == null ? summary : objectValue(objectValue(summary.streamAccounting).usage);
      total += BigInt(integerValue(usage.promptTokens)) + BigInt(integerValue(usage.completionTokens));
    } catch {
      return undefined;
    }
  }
  return total;
}

/** Fetch one page at a time. Re-read once when an active run finishes. */
export function useAgentRunInvocations(runId: string | undefined, terminal: boolean) {
  const owner = useMemo(() => ({ runId, terminal }), [runId, terminal]);
  const [result, setResult] = useState<Result>();
  const controller = useRef<AbortController>();
  const load = useCallback(async (previous?: Calls) => {
    if (!owner.runId || (previous && controller.current)) return;
    controller.current?.abort();
    const request = new AbortController();
    controller.current = request;
    setResult({ owner, calls: previous, busy: true });
    try {
      const page = await listAiInvocations({
        pageNo: (previous?.pageNo ?? 0) + 1, pageSize: MAX_PAGE_SIZE, bizType: 'AGENT_RUN', bizId: owner.runId
      }, request.signal);
      if (!request.signal.aborted) setResult({ owner, calls: mergeCalls(owner.runId, page, previous), busy: false });
    } catch (error) {
      if (!request.signal.aborted) setResult({
        owner, calls: stopAgentRunReads(error) ? undefined : previous, busy: false,
        error: error instanceof Error ? error.message : '模型调用读取失败'
      });
    } finally {
      if (controller.current === request) controller.current = undefined;
    }
  }, [owner]);

  useEffect(() => {
    void load();
    return () => controller.current?.abort();
  }, [load]);

  const current = result?.owner === owner ? result : undefined;
  const calls = current?.calls;
  const tokens = useMemo(() => terminal && calls ? invocationTokens(calls) : undefined, [calls, terminal]);
  return {
    calls, tokens, error: current?.error, busy: current?.busy ?? Boolean(runId),
    refresh: () => void load(),
    next: () => { if (calls?.hasNext && !current?.busy) void load(calls); }
  };
}

export type RunInvocations = ReturnType<typeof useAgentRunInvocations>;
