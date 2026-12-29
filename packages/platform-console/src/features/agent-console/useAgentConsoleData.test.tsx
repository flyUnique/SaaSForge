import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useAgentConsoleData } from './useAgentConsoleData';
import type { AgentMetadataScope, AgentRunStatus } from '../../entities/agent/types';
const api = vi.hoisted(() => ({
  listAgentSkills: vi.fn(),
  listAgentRuns: vi.fn(),
  listAgentThreads: vi.fn(),
  listAgentCapabilities: vi.fn(),
  listAgentModelProfiles: vi.fn()
}));
vi.mock('../../shared/api/agentApi', () => api);
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});
const base = {
  access: {
    canDefinitions: true, canReadRun: true, canReadApproval: true, canCapabilities: true, canSkills: true,
    canMcp: true, canPolicies: true, canUsage: true, canRun: true, canCancel: true, canDecide: true
  },
  tab: 'runs',
  capabilityScope: 'TENANT' as const,
  agentEditor: false,
  skillEditor: false,
  policyEditor: false,
  runEditor: false
};
describe('useAgentConsoleData', () => {
  it('reloads a scoped reference list when an inactive scope change cleared its rows', async () => {
    api.listAgentCapabilities
      .mockResolvedValueOnce({ items: [{ capabilityVersionId: '4' }], nextCapabilityVersionId: '4' })
      .mockResolvedValueOnce({ items: [{ capabilityVersionId: '8' }] });
    const view = renderHook(({ open }: { open: boolean }) => useAgentConsoleData({
      ...base,
      access: { ...base.access, canDefinitions: false },
      tab: 'directories',
      policyEditor: open,
      capabilityScope: open ? 'TENANT' : 'APP',
      runStatuses: []
    }), { initialProps: { open: true } });
    const list = () => view.result.current.capabilities;
    await waitFor(() => expect(list().cursor).toBe('4'));
    view.rerender({ open: false });
    expect(list().items).toEqual([]);
    expect(list().cursor).toBeUndefined();
    view.rerender({ open: true });
    await waitFor(() => expect(list().items).toEqual([{ capabilityVersionId: '8' }]));
    expect(api.listAgentCapabilities).toHaveBeenCalledTimes(2);
    expect(api.listAgentCapabilities).toHaveBeenLastCalledWith(expect.objectContaining({
      metadataScope: 'TENANT', afterCapabilityVersionId: undefined
    }));
  });

  it('ignores old filter responses and only refreshes the active data group', async () => {
    let old!: (value: unknown) => void;
    api.listAgentRuns
      .mockReturnValueOnce(
        new Promise((resolve) => {
          old = resolve;
        })
      )
      .mockResolvedValue({ items: [{ runId: '2', status: 'SUCCEEDED' }] });
    api.listAgentThreads.mockResolvedValue({ items: [] });
    const view = renderHook(
      ({ status }: { status: AgentRunStatus[] }) => useAgentConsoleData({ ...base, runStatuses: status }),
      { initialProps: { status: ['RUNNING'] } }
    );
    view.rerender({ status: ['SUCCEEDED'] });
    await waitFor(() => expect(view.result.current.runs.items[0]?.runId).toBe('2'));
    await act(async () => old({ items: [{ runId: '1', status: 'RUNNING' }] }));
    expect(view.result.current.runs.items[0]?.runId).toBe('2');
    await act(async () => view.result.current.refresh());
    expect(api.listAgentCapabilities).not.toHaveBeenCalled();
    expect(api.listAgentRuns).toHaveBeenLastCalledWith({
      status: ['SUCCEEDED'],
      limit: 50,
      beforeRunId: undefined
    });
  });
  it('rechecks loaded run and thread pages when a conversation leaves the active filter', async () => {
    api.listAgentRuns
      .mockResolvedValueOnce({ items: [{ runId: '6', status: 'RUNNING' }], nextRunId: '6' })
      .mockResolvedValueOnce({ items: [{ runId: '5', status: 'RUNNING' }], nextRunId: '5' })
      .mockResolvedValueOnce({ items: [{ runId: '5', status: 'RUNNING' }], nextRunId: '5' })
      .mockResolvedValueOnce({ items: [{ runId: '4', status: 'RUNNING' }] });
    api.listAgentThreads
      .mockResolvedValueOnce({ items: [{ threadId: '2' }], nextBeforeThreadId: '2' })
      .mockResolvedValueOnce({ items: [{ threadId: '1' }] })
      .mockResolvedValueOnce({ items: [{ threadId: '3' }], nextBeforeThreadId: '3' })
      .mockResolvedValueOnce({ items: [{ threadId: '2' }], nextBeforeThreadId: '2' });
    const view = renderHook(() => useAgentConsoleData({ ...base, runStatuses: ['RUNNING'] }));
    await waitFor(() => expect(view.result.current.runs.cursor).toBe('6'));
    await act(async () => {
      await view.result.current.runs.loadMore();
      await view.result.current.threads.loadMore();
    });
    await act(async () => view.result.current.threads.refresh());
    expect(view.result.current.threads.items.map(item => item.threadId)).toEqual(['3', '2']);
    expect(view.result.current.threads.cursor).toBe('2');
    act(() => view.result.current.observeRun('6', 'RUNNING'));
    expect(api.listAgentRuns).toHaveBeenCalledTimes(2);
    act(() => view.result.current.observeRun('6', 'SUCCEEDED'));
    await waitFor(() => expect(view.result.current.runs.items.map(item => item.runId)).toEqual(['5', '4']));
    expect(api.listAgentRuns).toHaveBeenLastCalledWith({ status: ['RUNNING'], limit: 50, beforeRunId: '5' });
    expect(view.result.current.runs.cursor).toBeUndefined();
  });

  it('discards a pending second page of a refresh when the run filter changes', async () => {
    let complete!: (page: unknown) => void;
    const pending = new Promise(resolve => { complete = resolve; });
    api.listAgentThreads.mockResolvedValue({ items: [] });
    api.listAgentRuns
      .mockResolvedValueOnce({ items: [{ runId: '8' }], nextRunId: '8' })
      .mockResolvedValueOnce({ items: [{ runId: '7' }] })
      .mockResolvedValueOnce({ items: [{ runId: '6' }], nextRunId: '6' })
      .mockReturnValueOnce(pending)
      .mockResolvedValueOnce({ items: [{ runId: '5', status: 'FAILED' }], nextRunId: '5' });
    const view = renderHook(
      (status: AgentRunStatus) => useAgentConsoleData({ ...base, runStatuses: [status] }),
      { initialProps: 'RUNNING' as AgentRunStatus }
    );
    await waitFor(() => expect(view.result.current.runs.cursor).toBe('8'));
    await act(() => view.result.current.runs.loadMore());
    let refreshing!: Promise<void>;
    act(() => { refreshing = view.result.current.runs.refresh(); });
    await waitFor(() => expect(api.listAgentRuns).toHaveBeenCalledTimes(4));
    expect(view.result.current.runs.items.map(item => item.runId)).toEqual(['8', '7']);
    view.rerender('FAILED');
    await waitFor(() => expect(view.result.current.runs.cursor).toBe('5'));
    await act(async () => {
      complete({ items: [{ runId: '4' }] });
      await refreshing;
    });
    expect(view.result.current.runs.items.map(item => item.runId)).toEqual(['5']);
    expect(view.result.current.runs.cursor).toBe('5');
    expect(api.listAgentRuns).toHaveBeenCalledTimes(5);
  });

  it('keeps successful data visible when a sibling list fails', async () => {
    api.listAgentRuns.mockResolvedValue({ items: [{ runId: '2', status: 'RUNNING' }], nextRunId: '2' });
    api.listAgentThreads.mockRejectedValue(new Error('thread access unavailable'));
    const view = renderHook(() => useAgentConsoleData({ ...base, runStatuses: ['RUNNING'] }));
    await waitFor(() => expect(view.result.current.errors).toEqual(['thread access unavailable']));
    expect(view.result.current.runs.items).toHaveLength(1);
    expect(view.result.current.runs.cursor).toBe('2');
  });
  it('discards stale actions and cursors if a directory mutation invalidates a hidden list', async () => {
    api.listAgentCapabilities.mockResolvedValueOnce({ items: [{ capabilityVersionId: '4' }], nextCapabilityVersionId: '4' })
      .mockRejectedValueOnce(new Error('重新加载失败'));
    api.listAgentModelProfiles.mockResolvedValue([]);
    const view = renderHook(({ tab }) => useAgentConsoleData({ ...base, tab, runStatuses: [] }), {
      initialProps: { tab: 'capabilities' }
    });
    await waitFor(() => expect(view.result.current.capabilities.cursor).toBe('4'));
    view.rerender({ tab: 'directories' });
    await act(async () => view.result.current.capabilities.refresh());
    expect(api.listAgentCapabilities).toHaveBeenCalledTimes(1);
    view.rerender({ tab: 'capabilities' });
    await waitFor(() => expect(view.result.current.capabilities.error).toBe('重新加载失败'));
    expect(view.result.current.capabilities.items).toEqual([]);
    expect(view.result.current.capabilities.cursor).toBeUndefined();
  });
  it('recovers a refresh interrupted by leaving and reentering the tab', async () => {
    let complete!: (value: unknown) => void;
    api.listAgentRuns
      .mockResolvedValueOnce({ items: [{ runId: '2' }] })
      .mockReturnValueOnce(
        new Promise((resolve) => {
          complete = resolve;
        })
      )
      .mockResolvedValue({ items: [{ runId: '3' }] });
    api.listAgentThreads.mockResolvedValue({ items: [] });
    api.listAgentCapabilities.mockResolvedValue({ items: [] });
    api.listAgentModelProfiles.mockResolvedValue([]);
    const view = renderHook(({ tab }) => useAgentConsoleData({ ...base, tab, runStatuses: ['RUNNING'] }), {
      initialProps: { tab: 'runs' }
    });
    await waitFor(() => expect(view.result.current.runs.items[0]?.runId).toBe('2'));
    act(() => {
      void view.result.current.runs.refresh();
    });
    view.rerender({ tab: 'capabilities' });
    await act(async () => complete({ items: [{ runId: 'stale' }] }));
    expect(view.result.current.runs.items[0]?.runId).toBe('2');
    view.rerender({ tab: 'runs' });
    await waitFor(() => expect(view.result.current.runs.loading).toBe(false));
    expect(view.result.current.runs.items[0]?.runId).toBe('3');
  });
  it('separates APP editor Skill data from the tenant override and keys the cache by metadataScope', async () => {
    api.listAgentSkills.mockImplementation(async (query: { metadataScope?: string }) => ({ items: [{ definitionId: query.metadataScope === 'APP' ? '1102' : '1101' }] }));
    api.listAgentCapabilities.mockResolvedValue({ items: [] }); api.listAgentModelProfiles.mockResolvedValue([]);
    const view = renderHook(({ metadataScope }: { metadataScope: AgentMetadataScope }) => useAgentConsoleData({ ...base, tab: 'capabilities', skillEditor: true, capabilityScope: metadataScope, runStatuses: [] }), { initialProps: { metadataScope: 'APP' } });
    await waitFor(() => expect(view.result.current.skills.items[0]?.definitionId).toBe('1102'));
    expect(api.listAgentSkills).toHaveBeenLastCalledWith({ metadataScope: 'APP', pageSize: 50, afterDefinitionId: undefined });
    view.rerender({ metadataScope: 'TENANT' });
    await waitFor(() => expect(view.result.current.skills.items[0]?.definitionId).toBe('1101'));
    expect(api.listAgentSkills).toHaveBeenLastCalledWith({ metadataScope: 'TENANT', pageSize: 50, afterDefinitionId: undefined });
  });

  it('removes only the confirmed directory even if the next list read fails', async () => {
    const keep = { definitionId: '1101' };
    api.listAgentSkills.mockResolvedValueOnce({ items: [keep, { definitionId: '1201' }] })
      .mockRejectedValueOnce(new Error('refresh unavailable'))
      .mockResolvedValueOnce({ items: [keep] });
    const view = renderHook(() => useAgentConsoleData({
      ...base, access: { ...base.access, canMcp: false }, tab: 'skills-mcp', runStatuses: []
    }));
    await waitFor(() => expect(view.result.current.skills.items).toHaveLength(2));
    await act(() => view.result.current.skills.refresh({ deletedKey: '1201' }));
    expect(view.result.current.skills).toMatchObject({ items: [keep], loading: false, error: 'refresh unavailable' });
    await act(() => view.result.current.skills.refresh());
    expect(view.result.current.skills.items).toEqual([keep]);
    expect(view.result.current.skills.error).toBeUndefined();
  });
});
