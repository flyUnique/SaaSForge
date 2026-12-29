import { useCallback, useEffect, useRef, useState } from 'react';

import type { AgentMetadataScope, AgentRunStatus } from '../../entities/agent/types';
import * as api from '../../shared/api/agentApi';
import type { AgentConsoleAccess } from './agentConsoleAccess';

type CursorPage<T> = { items: T[]; cursor?: string };
export type ConsoleRefresh = { deletedKey: string };
export type ConsoleList<T> = {
  items: T[];
  cursor?: string;
  loading: boolean;
  error?: string;
  refresh: (change?: ConsoleRefresh) => Promise<void>;
  loadMore: () => Promise<void>;
};

/** Each query owns its stale-response generation. Runtime refreshes retain the loaded page count. */
function useCursorList<T>(
  enabled: boolean,
  queryKey: string,
  fetchPage: (cursor?: string) => Promise<CursorPage<T>>,
  itemKey: (item: T) => string,
  refreshPages: 'first' | 'loaded' = 'first'
): ConsoleList<T> {
  const [state, setState] = useState<{ items: T[]; cursor?: string; loading: boolean; error?: string }>({
    items: [],
    loading: false
  });
  const stateRef = useRef(state);
  stateRef.current = state;
  const fetchRef = useRef(fetchPage);
  fetchRef.current = fetchPage;
  const keyRef = useRef(itemKey);
  keyRef.current = itemKey;
  const generation = useRef(0);
  const cacheKey = useRef<string>();
  const dataKey = useRef<string>();
  const inFlight = useRef(false);
  const loadedPages = useRef(0);
  const invalidate = useCallback(() => {
    generation.current++;
    if (inFlight.current) cacheKey.current = undefined;
    inFlight.current = false;
  }, []);
  const enabledRef = useRef(enabled);
  enabledRef.current = enabled;
  const request = useCallback(
    async (append: boolean, change?: ConsoleRefresh) => {
      if (!enabledRef.current) {
        if (!append) {
          invalidate();
          cacheKey.current = undefined;
          dataKey.current = undefined;
          setState({ items: [], loading: false });
        }
        return;
      }
      const previous = stateRef.current;
      if (append && (!previous.cursor || previous.loading)) return;
      const version = ++generation.current;
      inFlight.current = true;
      // Remove a confirmed deletion before the drawer restores focus. A slow or failed
      // refresh must not leave the removed row actionable.
      const key = keyRef.current;
      setState((old) => ({
        ...old, loading: true, error: undefined,
        items: change ? old.items.filter(item => key(item) !== change.deletedKey) : old.items
      }));
      try {
        const keepPages = !append && refreshPages === 'loaded' && dataKey.current === queryKey;
        const count = keepPages ? Math.max(1, loadedPages.current) : 1;
        let cursor = append ? previous.cursor : undefined;
        const merged = append ? [...previous.items] : [];
        let pages = append ? loadedPages.current : 0;
        for (let page = 0; page < count; page++) {
          const result = await fetchRef.current(cursor);
          if (version !== generation.current) return;
          merged.push(...result.items);
          pages++;
          cursor = result.cursor;
          if (!cursor) break;
        }
        loadedPages.current = pages;
        cacheKey.current = queryKey;
        dataKey.current = queryKey;
        inFlight.current = false;
        const seen = new Set<string>();
        setState({
          items: merged.filter((item) => {
            const key = keyRef.current(item);
            if (seen.has(key)) return false;
            seen.add(key);
            return true;
          }),
          cursor,
          loading: false
        });
      } catch (caught) {
        if (version === generation.current) {
          inFlight.current = false;
          setState((old) => ({
            ...old,
            loading: false,
            error: caught instanceof Error ? caught.message : '数据加载失败'
          }));
        }
      }
    },
    [queryKey, invalidate, refreshPages]
  );
  useEffect(() => {
    if (dataKey.current !== queryKey) {
      // Inactive tabs may switch scopes twice before the next request. Discard the
      // cache marker together with the rows or a reopened picker will stay empty.
      cacheKey.current = undefined;
      dataKey.current = undefined;
      loadedPages.current = 0;
      setState({ items: [], loading: false });
    } else setState((old) => ({ ...old, loading: false }));
    if (enabled && cacheKey.current !== queryKey) void request(false);
    return invalidate;
  }, [enabled, queryKey, request, invalidate]);
  return {
    ...state,
    refresh: useCallback((change?: ConsoleRefresh) => request(false, change), [request]),
    loadMore: useCallback(() => request(true), [request])
  };
}

export function useAgentConsoleData({
  access,
  tab,
  capabilityScope,
  runStatuses,
  agentEditor,
  skillEditor,
  policyEditor,
  runEditor
}: {
  access: AgentConsoleAccess;
  tab: string;
  capabilityScope: AgentMetadataScope;
  runStatuses: AgentRunStatus[];
  agentEditor: boolean;
  skillEditor: boolean;
  policyEditor: boolean;
  runEditor: boolean;
}) {
  const { canDefinitions, canReadRun, canReadApproval, canCapabilities, canSkills, canMcp, canPolicies, canUsage } = access;
  const definitions = useCursorList(
    canDefinitions && (tab === 'definitions' || agentEditor || policyEditor || runEditor),
    'definitions',
    async (cursor) => {
      const page = await api.listAgentDefinitions({ pageSize: 50, afterDefinitionId: cursor });
      return { items: page.items, cursor: page.nextDefinitionId };
    },
    (item) => item.definitionId
  );
  const runs = useCursorList(
    canReadRun && tab === 'runs',
    `runs:${runStatuses.join(',')}`,
    async (cursor) => {
      const page = await api.listAgentRuns({ status: runStatuses, limit: 50, beforeRunId: cursor });
      return { items: page.items, cursor: page.nextRunId };
    },
    (item) => item.runId,
    'loaded'
  );
  const threads = useCursorList(
    canReadRun && tab === 'runs',
    'threads',
    async (cursor) => {
      const page = await api.listAgentThreads({ limit: 50, beforeThreadId: cursor });
      return { items: page.items, cursor: page.nextBeforeThreadId };
    },
    (item) => item.threadId,
    'loaded'
  );
  const approvals = useCursorList(
    canReadApproval && tab === 'approvals',
    'approvals',
    async (cursor) => {
      const page = await api.listAgentApprovals({ limit: 50, afterApprovalId: cursor });
      return { items: page.items, cursor: page.nextApprovalId };
    },
    (item) => item.approvalId
  );
  const capabilities = useCursorList(
    canCapabilities && (tab === 'capabilities' || agentEditor || skillEditor || policyEditor),
    `capabilities:${capabilityScope}`,
    async (cursor) => {
      const page = await api.listAgentCapabilities({
        metadataScope: capabilityScope,
        pageSize: 50,
        afterCapabilityVersionId: cursor
      });
      return { items: page.items, cursor: page.nextCapabilityVersionId };
    },
    (item) => item.capabilityVersionId
  );
  const models = useCursorList(
    canCapabilities && (tab === 'capabilities' || agentEditor),
    'models',
    async () => ({ items: await api.listAgentModelProfiles() }),
    (item) => item.code
  );
  const skillScope = agentEditor || skillEditor ? capabilityScope : 'TENANT';
  const skills = useCursorList(
    canSkills && (tab === 'skills-mcp' || agentEditor || skillEditor),
    `skills:${skillScope}`,
    async (cursor) => {
      const page = await api.listAgentSkills({ metadataScope: skillScope, pageSize: 50, afterDefinitionId: cursor });
      return { items: page.items, cursor: page.nextDefinitionId };
    },
    (item) => item.definitionId
  );
  const mcp = useCursorList(
    canMcp && tab === 'skills-mcp',
    'mcp',
    async (cursor) => {
      const page = await api.listAgentMcpConnections({ pageSize: 50, afterConnectionId: cursor });
      return { items: page.items, cursor: page.nextConnectionId };
    },
    (item) => item.connectionId
  );
  const policies = useCursorList(
    canPolicies && tab === 'policies-usage',
    'policies',
    async (cursor) => {
      const page = await api.listAgentPolicies({ limit: 50, afterPolicyId: cursor });
      return { items: page.items, cursor: page.nextPolicyId };
    },
    (item) => item.policyId ?? 'platform'
  );
  const platform = useCursorList(
    canPolicies && tab === 'policies-usage',
    'platform',
    async () => ({ items: [await api.getAgentPlatformPolicy()] }),
    () => 'platform'
  );
  const usage = useCursorList(
    canUsage && tab === 'policies-usage',
    'usage',
    async () => ({ items: (await api.listAgentUsage({ limit: 100 })).rows }),
    (item) => `${item.definitionId}:${item.capability?.code}:${item.capability?.version}:${item.usageCode}`
  );
  const groups = {
    definitions: [definitions],
    runs: [runs, threads],
    approvals: [approvals],
    capabilities: [capabilities, models],
    'skills-mcp': [skills, mcp],
    'policies-usage': [policies, platform, usage]
  };
  const visible = groups[tab as keyof typeof groups] ?? [];
  return {
    definitions,
    runs,
    threads,
    approvals,
    capabilities,
    models,
    skills,
    mcp,
    policies,
    platform,
    usage,
    observeRun(runId: string, status: AgentRunStatus) {
      if (!canReadRun || tab !== 'runs') return;
      const current = runs.items.find(item => item.runId === runId);
      if (runs.loading || (current ? current.status !== status : !runStatuses.length || runStatuses.includes(status))) {
        void runs.refresh();
      }
    },
    loading: visible.some((list) => list.loading),
    errors: Array.from(new Set(visible.flatMap((list) => (list.error ? [list.error] : [])))),
    refresh: async () => {
      await Promise.allSettled(visible.map((list) => list.refresh()));
    }
  };
}
