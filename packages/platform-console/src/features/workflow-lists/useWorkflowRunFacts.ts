import { useLayoutEffect, useRef, useState } from 'react';
import type { WorkflowRunRuntime } from '../../entities/workflow/types';
import { ApiError } from '../../shared/api/httpClient';
import { getWorkflowRunRuntime } from '../../shared/api/workflowRunApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';

type RuntimePanel = { runId: string } & (
  | { status: 'loading' }
  | { status: 'error'; description: string }
  | { status: 'ready'; runtime: WorkflowRunRuntime }
);

function readFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.status === 403) return '请确认当前账号具备运行态查看权限。';
    if (error.kind === 'network') return '网络异常，请检查连接后重试。';
  }
  return '暂时无法读取运行事实，请重试。';
}

export function useWorkflowRunFacts() {
  const requests = useRequestEpoch();
  const [panel, setPanel] = useState<RuntimePanel>();
  const opener = useRef<{ runId: string; trigger: HTMLButtonElement; list: HTMLElement | null }>();
  const collapse = useRef<HTMLButtonElement>(null);
  const focusPanel = useRef(false);

  useLayoutEffect(() => {
    if (!panel) {
      const origin = opener.current;
      if (!origin) return;
      opener.current = undefined;
      const { trigger, list } = origin;
      if (trigger.isConnected && !trigger.disabled) trigger.focus();
      else list?.focus();
      return;
    }
    if (focusPanel.current) {
      focusPanel.current = false;
      collapse.current?.focus();
    }
    if (document.activeElement === collapse.current) {
      collapse.current?.scrollIntoView?.({ block: 'center', inline: 'nearest' });
    }
  }, [panel]);

  async function read(runId: string) {
    const current = requests.begin('facts');
    setPanel({ runId, status: 'loading' });
    try {
      const runtime = await getWorkflowRunRuntime(runId);
      if (!current()) return;
      if (runtime.run.runId !== runId) {
        setPanel({ runId, status: 'error', description: '返回的运行编号与所选记录不一致，请刷新后重试。' });
        return;
      }
      setPanel({ runId, status: 'ready', runtime });
    } catch (error) {
      if (current()) setPanel({ runId, status: 'error', description: readFailure(error) });
    }
  }

  return {
    panel, collapse,
    open(runId: string, trigger: HTMLButtonElement) {
      opener.current = { runId, trigger, list: trigger.closest('[role="region"]') };
      focusPanel.current = true;
      return read(runId);
    },
    retry() {
      if (!opener.current) return;
      focusPanel.current = true;
      return read(opener.current.runId);
    },
    refresh(runId: string) {
      if (opener.current?.runId === runId) return read(runId);
    },
    close() {
      requests.invalidate('facts');
      setPanel(undefined);
    }
  };
}
