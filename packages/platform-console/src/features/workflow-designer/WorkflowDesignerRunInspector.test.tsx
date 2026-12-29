import { selectWorkflowOption } from './workflowSelectTestUtils';
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { WorkflowNodeRun, WorkflowRunRuntime, WorkflowTemplateDetail } from '../../entities/workflow/types';
import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { fromTemplateDetail } from './workflowGraphMapper';
import { WorkflowDesignerRunInspector } from './WorkflowDesignerRunInspector';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';

const api = vi.hoisted(() => ({
  listWorkflowRuns: vi.fn(), getWorkflowRunSummary: vi.fn(), getWorkflowRunTemplate: vi.fn(),
  getWorkflowRunNodeDetail: vi.fn(), getWorkflowRunEvents: vi.fn()
}));
vi.mock('../../shared/api/workflowRunApi', () => api);

function template(): WorkflowTemplateDetail {
  return {
    flowCode: 'inspection-flow', flowName: '检查流程', metadataScope: 'APP', flowMode: 'GRAPH', version: 2, status: 'PUBLISHED',
    nodes: ['collect', 'check'].map((nodeKey, index) => ({
      nodeKey, nodeType: 'TOOL', nodeName: nodeKey, ownerType: 'PLATFORM', viewCode: '', sortNo: index,
      required: true, nextRules: {}, actionSchema: {}, config: { toolCode: nodeKey }, extension: {}
    })),
    graphDefinition: {
      edges: [{ edgeKey: 'route', sourceNodeKey: 'collect', sourcePort: 'success', targetNodeKey: 'check', inputMapping: {} }],
      limits: { maxSteps: 20 }, designerPayload: {}
    }
  };
}

function node(runId: string, nodeRunId: string, nodeKey = 'collect', iterationNo = 0): WorkflowNodeRun {
  return {
    nodeRunId, runId, nodeKey, nodeType: 'TOOL', status: 'SUCCEEDED', iterationNo,
    iterationPath: iterationNo ? `/loop/${iterationNo}` : '/', inputRefs: { source: `${nodeRunId}-input` },
    outputRefs: { value: `${nodeRunId}-output` }, selectedPorts: ['success'], error: {},
    createdAt: '2026-09-08T00:00:00Z', updatedAt: '2026-09-08T00:00:03Z', versionNo: 1
  };
}

function runtime(runId = 'run-1'): WorkflowRunRuntime {
  return {
    nodeRunsTruncated: false,
    run: {
      runId, tenantId: '1', sourceAppId: '1', flowCode: 'inspection-flow', flowMode: 'GRAPH', flowVersion: 2,
      status: 'COMPLETED', createdAt: '2026-09-08T00:00:00Z', updatedAt: '2026-09-08T00:00:03Z', versionNo: 1
    },
    summary: {
      nodeRunStatusCounts: { SUCCEEDED: 3 }, attemptStatusCounts: {}, tokenStatusCounts: {}, signalSubscriptionStatusCounts: {},
      hasReadyNode: false, hasRunningNode: false, hasWaitingNode: false, hasRetryScheduledNode: false
    },
    nodeRuns: [node(runId, `${runId}-first`), node(runId, `${runId}-second`, 'collect', 1), node(runId, `${runId}-check`, 'check')],
    attempts: [], tokens: [], signalSubscriptions: [], approvalTasks: [], approvalDecisions: [], joinSnapshots: [], branchSnapshots: [], events: []
  };
}

function auth(): PlatformConsoleAuthState {
  return {
    me: null, sessionVersion: 'session-1', availableTenants: [], permissionsSet: new Set(['workflow:run:runtime-read']), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(done => { resolve = done; });
  return { promise, resolve };
}

describe('WorkflowDesignerRunInspector', () => {
  beforeEach(() => {
    api.listWorkflowRuns.mockResolvedValue({ items: [runtime().run, runtime('run-2').run], total: 2, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    api.getWorkflowRunSummary.mockImplementation(async (runId: string) => runtime(runId));
    api.getWorkflowRunTemplate.mockResolvedValue(template());
    api.getWorkflowRunNodeDetail.mockImplementation(async (runId: string, nodeRunId: string) => ({
      nodeRun: runtime(runId).nodeRuns.find(item => item.nodeRunId === nodeRunId), attempts: [], tokens: [], approvalTasks: [], approvalDecisions: []
    }));
    api.getWorkflowRunEvents.mockResolvedValue({ events: [], nextSequence: 0, hasMore: false });
  });
  afterEach(() => { cleanup(); vi.resetAllMocks(); });

  function mount(document = fromTemplateDetail(template()), session = auth(), onRuntimeChange = vi.fn()) {
    const props = { document, selectedNodeKey: 'collect', onRuntimeChange };
    const view = render(<PlatformConsoleAuthProvider auth={session}><WorkflowDesignerRunInspector {...props} /></PlatformConsoleAuthProvider>);
    return {
      ...view, onRuntimeChange,
      update: (next: { document?: WorkflowDesignerDocument; session?: PlatformConsoleAuthState; selectedNodeKey?: string }) => view.rerender(
        <PlatformConsoleAuthProvider auth={next.session ?? session}>
          <WorkflowDesignerRunInspector {...props} document={next.document ?? document} selectedNodeKey={next.selectedNodeKey ?? props.selectedNodeKey} />
        </PlatformConsoleAuthProvider>
      )
    };
  }

  async function selectRun(runId = 'run-1') {
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: '检查历史运行' }));
    await screen.findByRole('combobox', { name: '历史运行' });
    await selectWorkflowOption(screen.getByRole('combobox', { name: '历史运行' }), new RegExp(`^${runId} ·`));
    return user;
  }

  it('loads only after opening and scopes the paged run list to the current flow', async () => {
    mount();
    expect(api.listWorkflowRuns).not.toHaveBeenCalled();
    await selectRun();
    expect(await screen.findByText(/run-1-first-output/)).toBeInTheDocument();
    expect(api.listWorkflowRuns).toHaveBeenCalledWith({ flowCode: 'inspection-flow', pageNo: 1, pageSize: 20 });
    expect(api.getWorkflowRunTemplate).toHaveBeenCalledWith('run-1');
  });

  it('makes no runtime requests when read permission is absent', async () => {
    const session = auth(); session.permissionsSet.clear();
    mount(undefined, session);
    expect(screen.queryByRole('button', { name: '检查历史运行' })).not.toBeInTheDocument();
    expect(screen.getByText(/无历史运行查看权限/)).toBeInTheDocument();
    Object.values(api).forEach(method => expect(method).not.toHaveBeenCalled());
  });

  it('never lets an older run request replace the newly selected run', async () => {
    const old = deferred<WorkflowRunRuntime>();
    api.getWorkflowRunSummary.mockImplementation((runId: string) => runId === 'run-1' ? old.promise : Promise.resolve(runtime(runId)));
    const view = mount();
    await selectRun();
    await selectWorkflowOption(screen.getByRole('combobox', { name: '历史运行' }), /^run-2 ·/);
    expect(await screen.findByText(/run-2-first-output/)).toBeInTheDocument();
    await act(async () => { old.resolve(runtime()); });
    expect(screen.queryByText(/run-1-first-output/)).not.toBeInTheDocument();
    expect(view.onRuntimeChange).toHaveBeenLastCalledWith(expect.objectContaining({ run: expect.objectContaining({ runId: 'run-2' }) }));
  });

  it('shows version mismatch and never overlays that runtime on the draft', async () => {
    api.getWorkflowRunSummary.mockResolvedValue({ ...runtime(), run: { ...runtime().run, flowVersion: 1 } });
    api.getWorkflowRunTemplate.mockResolvedValue({ ...template(), version: 1 });
    const view = mount();
    await selectRun();
    expect(await screen.findByText(/历史版本 v1.*当前草稿 v2/)).toBeInTheDocument();
    expect(view.onRuntimeChange.mock.calls.every(([value]) => value === undefined)).toBe(true);
    expect(await screen.findByText(/run-1-first-output/)).toBeInTheDocument();
  });

  it('keeps overlays for layout edits but removes them as soon as same-version content changes', async () => {
    const document = fromTemplateDetail(template());
    const view = mount(document);
    await selectRun();
    await waitFor(() => expect(view.onRuntimeChange).toHaveBeenLastCalledWith(expect.objectContaining({ run: expect.objectContaining({ runId: 'run-1' }) })));
    const moved = structuredClone(document);
    moved.nodes[0].position.x += 500; moved.nodes[0].size.width += 30;
    moved.designerPayload = { groups: [{ title: '展示分组', nodeKeys: ['collect'] }] };
    view.update({ document: moved });
    expect(screen.queryByText(/相同版本的草稿内容已变化/)).not.toBeInTheDocument();
    expect(view.onRuntimeChange).toHaveBeenLastCalledWith(expect.objectContaining({ run: expect.objectContaining({ runId: 'run-1' }) }));
    const changed = structuredClone(moved); changed.nodes[0].config.toolCode = 'different-tool';
    view.update({ document: changed });
    expect(screen.getByText(/相同版本的草稿内容已变化/)).toBeInTheDocument();
    await waitFor(() => expect(view.onRuntimeChange).toHaveBeenLastCalledWith(undefined));
  });

  it('selects repeated iterations and ignores a previous node request', async () => {
    const old = deferred<unknown>();
    api.getWorkflowRunNodeDetail.mockImplementation(async (runId: string, nodeRunId: string) => nodeRunId.endsWith('first') ? old.promise : ({
      nodeRun: runtime(runId).nodeRuns.find(item => item.nodeRunId === nodeRunId), attempts: [], tokens: [], approvalTasks: [], approvalDecisions: []
    }));
    mount();
    await selectRun();
    await screen.findByRole('combobox', { name: '节点执行记录' });
    await selectWorkflowOption(screen.getByRole('combobox', { name: '节点执行记录' }), /^run-1-second ·/);
    expect(await screen.findByText(/run-1-second-output/)).toBeInTheDocument();
    await act(async () => { old.resolve({ nodeRun: node('run-1', 'run-1-first'), attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [] }); });
    expect(screen.queryByText(/run-1-first-output/)).not.toBeInTheDocument();
    expect(screen.getByText(/执行路径：\/loop\/1/)).toBeInTheDocument();
  });

  it('retains the prior result under its own run label when the next run fails', async () => {
    mount();
    await selectRun();
    await screen.findByText(/run-1-first-output/);
    api.getWorkflowRunSummary.mockRejectedValueOnce(new Error('network'));
    await selectWorkflowOption(screen.getByRole('combobox', { name: '历史运行' }), /^run-2 ·/);
    expect(await screen.findByText(/运行 run-2 读取失败/)).toBeInTheDocument();
    expect(screen.getByText(/当前展示：运行 run-1/)).toBeInTheDocument();
    expect(screen.getByText(/run-1-first-output/)).toBeInTheDocument();
  });

  it('clears the overlay, run facts and pending selection together and ignores the late reply', async () => {
    const view = mount();
    const user = await selectRun();
    await screen.findByText(/run-1-first-output/);
    const pending = deferred<WorkflowRunRuntime>();
    api.getWorkflowRunSummary.mockReturnValueOnce(pending.promise);
    const select = screen.getByRole('combobox', { name: '历史运行' });
    await selectWorkflowOption(select, /^run-2 ·/);
    await screen.findByText(/正在读取运行 run-2/);
    await user.click(select.closest('.ant-select')!.querySelector('.ant-select-clear')!);
    expect(screen.getByText('选择一次运行开始检查')).toBeInTheDocument();
    expect(screen.queryByText(/正在读取运行|run-1-first-output|当前展示|运行事件/)).not.toBeInTheDocument();
    await act(async () => { pending.resolve(runtime('run-2')); });
    expect(screen.queryByText(/当前展示|历史节点详情/)).not.toBeInTheDocument();
    expect(view.onRuntimeChange).toHaveBeenLastCalledWith(undefined);
  });

  it('clears private history on session switch and ignores pending work from the previous session', async () => {
    const old = deferred<WorkflowRunRuntime>();
    api.getWorkflowRunSummary.mockReturnValue(old.promise);
    const view = mount();
    await selectRun();
    view.update({ session: { ...auth(), sessionVersion: 'session-2' } });
    await act(async () => { old.resolve(runtime()); });
    expect(screen.queryByText(/run-1-first-output/)).not.toBeInTheDocument();
    expect(api.getWorkflowRunTemplate).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '检查历史运行' })).toBeInTheDocument();
    expect(view.onRuntimeChange).toHaveBeenLastCalledWith(undefined);
  });

  it('pages events by the returned cursor and keeps earlier facts when a later page fails', async () => {
    api.getWorkflowRunEvents.mockResolvedValueOnce({ events: [{ sequence: 3, eventType: 'FIRST_EVENT', payload: {}, occurredAt: '2026-09-08T00:00:00Z' }], nextSequence: 3, hasMore: true });
    mount();
    const user = await selectRun();
    await screen.findByText(/FIRST_EVENT/);
    api.getWorkflowRunEvents.mockRejectedValueOnce(new Error('network'));
    await user.click(screen.getByRole('button', { name: '加载更多事件' }));
    expect(await screen.findByText(/事件读取失败/)).toBeInTheDocument();
    expect(screen.getByText(/FIRST_EVENT/)).toBeInTheDocument();
    expect(api.getWorkflowRunEvents).toHaveBeenLastCalledWith('run-1', 3, 50);
    const retry = screen.getByRole('button', { name: '重试事件' });
    expect(retry).toHaveFocus();
    api.getWorkflowRunEvents.mockResolvedValueOnce({
      events: [4, 5].map(sequence => ({ sequence, eventType: 'NEXT_EVENT', payload: {}, occurredAt: '2026-09-08T00:00:00Z' })),
      nextSequence: 5, hasMore: false
    });
    await user.keyboard('{Enter}');
    expect(await screen.findByText(/#4 NEXT_EVENT/)).toHaveFocus();
    expect(screen.getByText(/FIRST_EVENT/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '加载更多事件' })).not.toBeInTheDocument();
  });

  it('refreshes the selected node facts together with the selected run', async () => {
    mount();
    const user = await selectRun();
    await screen.findByText(/run-1-first-output/);
    api.getWorkflowRunNodeDetail.mockResolvedValue({
      nodeRun: { ...node('run-1', 'run-1-first'), outputRefs: { value: 'newly-completed-output' } },
      attempts: [], tokens: [], approvalTasks: [], approvalDecisions: []
    });
    await user.click(screen.getByRole('button', { name: '刷新运行' }));
    expect(await screen.findByText(/newly-completed-output/)).toBeInTheDocument();
    expect(screen.queryByText(/run-1-first-output/)).not.toBeInTheDocument();
  });

  it('shows attempt duration and failure facts without changing the draft', async () => {
    const document = fromTemplateDetail(template());
    const original = structuredClone(document);
    api.getWorkflowRunNodeDetail.mockResolvedValue({
      nodeRun: { ...node('run-1', 'run-1-first'), status: 'FAILED', error: { code: 'NODE_FAILURE' } },
      attempts: [{
        attemptId: 'attempt-1', runId: 'run-1', nodeRunId: 'run-1-first', nodeKey: 'collect', nodeType: 'TOOL',
        attemptNo: 1, status: 'TERMINAL_FAILED', executorType: 'MANAGED_FUNCTION', executorRef: 'extract',
        inputDigest: 'digest-1', idempotencyKey: 'key-1', deliveryKey: 'delivery-1',
        startedAt: '2026-09-08T00:00:00Z', completedAt: '2026-09-08T00:00:02.500Z',
        receipt: {}, result: { partial: true }, usage: {}, error: { message: 'external-timeout' },
        createdAt: '2026-09-08T00:00:00Z', updatedAt: '2026-09-08T00:00:02.500Z', versionNo: 1
      }], tokens: [], approvalTasks: [], approvalDecisions: [], attemptsTruncated: true
    });
    mount(document);
    await selectRun();
    expect(await screen.findByText('耗时：2.5 秒')).toBeInTheDocument();
    expect(screen.getByText(/NODE_FAILURE/)).toBeInTheDocument();
    expect(screen.getByText(/external-timeout/)).toBeInTheDocument();
    expect(screen.getByText(/执行尝试已截断/)).toBeInTheDocument();
    expect(document).toEqual(original);
  });

  it('keeps the previous page label when loading a later run page fails', async () => {
    api.listWorkflowRuns.mockResolvedValueOnce({ items: [runtime().run], total: 21, pageNo: 1, pageSize: 20, totalPages: 2, hasNext: true });
    mount();
    const user = await selectRun();
    api.listWorkflowRuns.mockRejectedValueOnce(new Error('network'));
    await user.click(screen.getByRole('button', { name: '下一页运行' }));
    expect(await screen.findByText(/第 2 页运行读取失败/)).toBeInTheDocument();
    expect(screen.getByText('第 1 / 2 页 · 21 条')).toBeInTheDocument();
    expect(screen.getByText(/^run-1 ·/, { selector: '.ant-select-selection-item' })).toBeInTheDocument();
    expect(api.listWorkflowRuns).toHaveBeenLastCalledWith({ flowCode: 'inspection-flow', pageNo: 2, pageSize: 20 });
  });
});
