import { selectWorkflowOption } from './workflowSelectTestUtils';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { WorkflowDesignerAnalysis, WorkflowDesignerNodeTestResult } from '../../entities/workflow/designerAnalysisTypes';
import type { PlatformConsoleAuthState } from '../../types';
import { PlatformConsoleAuthProvider } from '../auth/AuthProvider';
import { WorkflowDesignerNodeTestPanel } from './WorkflowDesignerNodeTestPanel';
import type { WorkflowDesignerDocument, WorkflowDesignerSelection } from './workflowDesignerModel';

const api = vi.hoisted(() => ({ testWorkflowDesignerNode: vi.fn(), getWorkflowDesignerNodeTest: vi.fn() }));
vi.mock('../../shared/api/workflowDesignerAnalysisApi', () => api);

function document(): WorkflowDesignerDocument {
  return {
    flowCode: 'sample-flow', flowName: '样例流程', metadataScope: 'APP', flowMode: 'GRAPH', version: 2, status: 'DRAFT', limits: {},
    nodes: ['tool', 'other'].map((nodeKey, index) => ({
      nodeKey, nodeName: nodeKey, nodeType: 'TOOL', ownerType: 'PLATFORM', viewCode: '', sortNo: index, required: true,
      nextRules: {}, actionSchema: {}, config: { toolCode: nodeKey, arguments: { limit: 10 } }, extension: {},
      ports: [], position: { x: 0, y: 0 }, size: { width: 200, height: 80 }
    })), edges: [{ edgeKey: 'route', sourceNodeKey: 'tool', sourcePort: 'success', targetNodeKey: 'other', inputMapping: {} }]
  };
}

function analysis(): WorkflowDesignerAnalysis {
  return {
    templateId: '11', flowCode: 'sample-flow', version: 2, authoringDigest: 'draft-digest', revisionDigest: 'revision',
    nativeConditionAvailable: false, nodes: ['tool', 'other'].map(nodeKey => ({
      nodeKey, inputFields: [], outputPorts: [], argumentsSchema: {}, argumentFields: [], availableInputs: [], inputAvailable: true,
      testModes: ['ARGUMENTS', 'TOOL']
    })), edges: [{
      edgeKey: 'route', sourceNodeKey: 'tool', sourcePort: 'success', targetNodeKey: 'other', sourceFields: [], targetFields: [],
      available: true, runtimeAvailable: true, testModes: ['MAPPING']
    }], diagnostics: []
  };
}

function result(output = 'sample-result'): WorkflowDesignerNodeTestResult {
  return { mode: 'ARGUMENTS', status: 'SUCCEEDED', templateId: '11', authoringDigest: 'draft-digest', nodeKey: 'tool', output: { value: output }, selectedPorts: [], diagnostics: [] };
}

function auth(): PlatformConsoleAuthState {
  return {
    me: null, sessionVersion: 'session-1', availableTenants: [], permissionsSet: new Set(['workflow:template:edit']), rolesSet: new Set(),
    logout: vi.fn(), isInitializing: false, isSwitchingTenant: false, isAuthenticated: true,
    loadAvailableTenants: async () => [], switchTenant: async () => undefined, refreshMe: async () => null
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(done => { resolve = done; });
  return { promise, resolve };
}

describe('WorkflowDesignerNodeTestPanel', () => {
  beforeEach(() => {
    api.testWorkflowDesignerNode.mockResolvedValue(result());
    api.getWorkflowDesignerNodeTest.mockResolvedValue({ ...result(), jobId: 'job-17' });
  });
  afterEach(() => { cleanup(); vi.resetAllMocks(); vi.useRealTimers(); });

  function mount(options: { document?: WorkflowDesignerDocument; analysis?: WorkflowDesignerAnalysis; auth?: PlatformConsoleAuthState; selection?: WorkflowDesignerSelection } = {}) {
    const props = { document: options.document ?? document(), analysis: options.analysis ?? analysis(), selection: options.selection ?? { type: 'node', nodeKey: 'tool' } as WorkflowDesignerSelection };
    const session = options.auth ?? auth();
    const view = render(<PlatformConsoleAuthProvider auth={session}><WorkflowDesignerNodeTestPanel {...props} /></PlatformConsoleAuthProvider>);
    return {
      ...view, document: props.document,
      update: (next: Partial<typeof props> & { auth?: PlatformConsoleAuthState }) => view.rerender(
        <PlatformConsoleAuthProvider auth={next.auth ?? session}><WorkflowDesignerNodeTestPanel {...props} {...next} /></PlatformConsoleAuthProvider>
      )
    };
  }

  it('shows the server reason and never submits unsupported or unselected checks', async () => {
    const unavailable = analysis(); unavailable.nodes[0].testModes = []; unavailable.nodes[0].unavailableReason = '工具尚未注册样例检查能力';
    mount({ analysis: unavailable });
    expect(screen.getByText('工具尚未注册样例检查能力')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '检查样例' })).not.toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).not.toHaveBeenCalled();
  });

  it('requires edit permission before offering or making test requests', async () => {
    const session = auth(); session.permissionsSet.clear();
    mount({ auth: session });
    expect(screen.getByText(/无样例检查权限/)).toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).not.toHaveBeenCalled();
    expect(api.getWorkflowDesignerNodeTest).not.toHaveBeenCalled();
  });

  it.each(['{bad json', '[]', 'null'])('blocks malformed or non-object sample input: %s', async input => {
    mount();
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: input } });
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText(/样例输入必须是有效的 JSON 对象/)).toBeInTheDocument();
    expect(screen.getByLabelText('样例输入 JSON')).toHaveValue(input);
    expect(api.testWorkflowDesignerNode).not.toHaveBeenCalled();
  });

  it.each([
    ['{"amount":50.000000000000001}', '超出可保证的数值精度'],
    ['{"rows":[{"id":9007199254740993}]}', '超出可保证的数值精度'],
    ['{"value":1,"\\u0076alue":2}', 'JSON 字段名不能重复']
  ])('blocks lossy sample text and keeps it editable: %s', (input, message) => {
    mount();
    const raw = screen.getByLabelText('样例输入 JSON');
    fireEvent.change(raw, { target: { value: input } });
    expect(screen.getByText(message, { exact: false })).toBeInTheDocument();
    expect(raw).toHaveValue(input);
    expect(screen.getByRole('button', { name: '检查样例' })).toBeDisabled();
    expect(api.testWorkflowDesignerNode).not.toHaveBeenCalled();
    fireEvent.change(raw, { target: { value: '{"id":"9007199254740993"}' } });
    expect(screen.getByRole('button', { name: '检查样例' })).toBeEnabled();
  });

  it('freezes the submitted draft and input and labels its later result as an older sample', async () => {
    const pending = deferred<WorkflowDesignerNodeTestResult>();
    api.testWorkflowDesignerNode.mockReturnValue(pending.promise);
    const view = mount();
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: '{"limit":1}' } });
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    const submitted = api.testWorkflowDesignerNode.mock.calls[0][0];
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: '{"limit":2}' } });
    const changed = structuredClone(view.document); changed.nodes[0].config.toolCode = 'new-tool';
    view.update({ document: changed });
    await act(async () => { pending.resolve(result('first-sample')); });
    expect(await screen.findByText(/first-sample/)).toBeInTheDocument();
    expect(screen.getByText(/旧样例结果.*当前草稿、选择或输入已变化/)).toBeInTheDocument();
    expect(submitted.sampleInput).toEqual({ limit: 1 });
    expect(submitted.draft.nodes[0].config.toolCode).toBe('tool');
    expect(screen.getByLabelText('样例输入 JSON')).toHaveValue('{"limit":2}');
    expect(changed.nodes[0].config.toolCode).toBe('new-tool');
  });

  it('ignores an older request after a new input has been tested', async () => {
    const old = deferred<WorkflowDesignerNodeTestResult>();
    api.testWorkflowDesignerNode.mockReturnValueOnce(old.promise).mockResolvedValueOnce(result('new-sample'));
    mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: '{"limit":2}' } });
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText(/new-sample/)).toBeInTheDocument();
    await act(async () => { old.resolve(result('stale-response')); });
    expect(screen.queryByText(/stale-response/)).not.toBeInTheDocument();
    expect(screen.getByText(/当前样例检查通过/)).toBeInTheDocument();
  });

  it('reuses the frozen idempotency key after an uncertain readonly tool request and blocks double clicks', async () => {
    const pending = deferred<WorkflowDesignerNodeTestResult>();
    api.testWorkflowDesignerNode.mockRejectedValueOnce(new Error('network')).mockReturnValueOnce(pending.promise);
    mount();
    await selectWorkflowOption(screen.getByRole('combobox', { name: '样例检查方式' }), /工具/);
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText(/请求结果暂时未知/)).toBeInTheDocument();
    const first = api.testWorkflowDesignerNode.mock.calls[0][0];
    expect(first.idempotencyKey).toEqual(expect.any(String));
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(2);
    expect(api.testWorkflowDesignerNode.mock.calls[1][0]).toEqual(first);
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: '{"limit":2}' } });
    api.testWorkflowDesignerNode.mockResolvedValueOnce({ ...result('new-input'), mode: 'TOOL' });
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(api.testWorkflowDesignerNode.mock.calls[2][0].idempotencyKey).not.toBe(first.idempotencyKey);
    await act(async () => { pending.resolve({ ...result(), mode: 'TOOL' }); });
  });

  it('uses returned queued jobs for polling and never resubmits the execution', async () => {
    vi.useFakeTimers();
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result(), status: 'QUEUED', jobId: 'job-17' });
    mount();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    expect(screen.getByText(/样例任务等待完成/)).toBeInTheDocument();
    expect(api.getWorkflowDesignerNodeTest).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(api.getWorkflowDesignerNodeTest).toHaveBeenCalledWith('job-17');
    expect(screen.getByText(/当前样例检查通过/)).toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(1);
  });

  it('stops queued polling and clears private results when the session changes', async () => {
    vi.useFakeTimers();
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result('private'), status: 'QUEUED', jobId: 'job-17' });
    const view = mount();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    view.update({ auth: { ...auth(), sessionVersion: 'session-2' } });
    await act(async () => { await vi.advanceTimersByTimeAsync(6000); });
    expect(api.getWorkflowDesignerNodeTest).not.toHaveBeenCalled();
    expect(screen.queryByText(/private/)).not.toBeInTheDocument();
    expect(screen.queryByText(/样例任务等待完成/)).not.toBeInTheDocument();
  });

  it('shows only edge-supported modes and sends the selected edge with its sample input', async () => {
    const user = userEvent.setup();
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result(), mode: 'MAPPING', nodeKey: undefined, edgeKey: 'route' });
    mount({ selection: { type: 'edge', edgeKey: 'route' } });
    await selectWorkflowOption(screen.getByRole('combobox', { name: '样例检查方式' }), '映射样例检查');
    expect(screen.getByText('映射样例检查', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
    expect(screen.getByText(/不执行节点能力.*不运行上游/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '检查样例' }));
    await waitFor(() => expect(api.testWorkflowDesignerNode).toHaveBeenCalledWith(expect.objectContaining({ edgeKey: 'route', mode: 'MAPPING', sampleInput: {} })));
    expect(api.testWorkflowDesignerNode.mock.calls[0][0].nodeKey).toBeUndefined();
  });

  it('preserves unsupported server results without labelling them successful', async () => {
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result(), status: 'UNSUPPORTED', unavailableReason: '此工具不是只读工具' });
    mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText('此工具不是只读工具')).toBeInTheDocument();
    expect(screen.queryByText(/当前样例检查通过/)).not.toBeInTheDocument();
  });

  it('presents echoed sample output as a preview without claiming the output contract passed', async () => {
    const preview = analysis(); preview.nodes[0].testModes = ['SAMPLE_OUTPUT'];
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result('provided-output'), mode: 'SAMPLE_OUTPUT' });
    mount({ analysis: preview });
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText(/当前输出样例已预览/)).toBeInTheDocument();
    expect(screen.queryByText(/当前样例检查通过/)).not.toBeInTheDocument();
    expect(screen.getByText(/provided-output/)).toBeInTheDocument();
  });

  it('describes END preview as computed output rather than echoed user input', async () => {
    const doc = document(); doc.nodes[0].nodeType = 'END';
    const preview = analysis(); preview.nodes[0].testModes = ['SAMPLE_OUTPUT'];
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result('computed-end'), mode: 'SAMPLE_OUTPUT' });
    mount({ document: doc, analysis: preview });
    expect(screen.getByText(/按结束字段配置计算样例输入/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText('结束输出计算完成')).toBeInTheDocument();
  });

  it('retries a failed queued result query against the same job without another execution', async () => {
    vi.useFakeTimers();
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result(), status: 'QUEUED', jobId: 'job-17' });
    api.getWorkflowDesignerNodeTest.mockRejectedValueOnce(new Error('network')).mockResolvedValueOnce({ ...result('polled-output'), jobId: 'job-17' });
    mount();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(screen.getByText(/job-17 查询失败/)).toBeInTheDocument();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '重试查询' })); });
    expect(screen.getByText(/polled-output/)).toBeInTheDocument();
    expect(api.getWorkflowDesignerNodeTest.mock.calls).toEqual([['job-17'], ['job-17']]);
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(1);
  });

  it('does not accept a different job with the same draft and node and retries the original job', async () => {
    vi.useFakeTimers();
    api.testWorkflowDesignerNode.mockResolvedValueOnce({ ...result(), status: 'QUEUED', jobId: 'job-17' });
    api.getWorkflowDesignerNodeTest.mockResolvedValueOnce({ ...result('unrelated-result'), jobId: 'job-18' })
      .mockResolvedValueOnce({ ...result('recovered-result'), jobId: 'job-17' });
    mount();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(screen.queryByText(/unrelated-result/)).not.toBeInTheDocument();
    expect(screen.getByText(/样例任务 job-17 查询失败/)).toBeInTheDocument();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '重试查询' })); });
    expect(screen.getByText(/recovered-result/)).toBeInTheDocument();
    expect(api.getWorkflowDesignerNodeTest.mock.calls).toEqual([['job-17'], ['job-17']]);
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(1);
  });

  it('ignores an old polling response once the user checks a new sample', async () => {
    vi.useFakeTimers();
    const oldPoll = deferred<WorkflowDesignerNodeTestResult>();
    api.testWorkflowDesignerNode.mockResolvedValueOnce({ ...result(), status: 'QUEUED', jobId: 'job-17' }).mockResolvedValueOnce(result('second-sample'));
    api.getWorkflowDesignerNodeTest.mockReturnValueOnce(oldPoll.promise);
    mount();
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    fireEvent.change(screen.getByLabelText('样例输入 JSON'), { target: { value: '{"changed":true}' } });
    await act(async () => { fireEvent.click(screen.getByRole('button', { name: '检查样例' })); });
    await act(async () => { oldPoll.resolve(result('old-polled-output')); });
    expect(screen.getByText(/second-sample/)).toBeInTheDocument();
    expect(screen.queryByText(/old-polled-output/)).not.toBeInTheDocument();
  });

  it('keeps the old sample labelled after a node switch and does not submit automatically', async () => {
    const view = mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    await screen.findByText(/当前样例检查通过/);
    view.update({ selection: { type: 'node', nodeKey: 'other' } });
    expect(screen.getByText(/旧样例结果/)).toBeInTheDocument();
    expect(screen.getByText(/样例快照：sample-flow · v2 · tool/)).toBeInTheDocument();
    expect(screen.queryByText(/当前样例检查通过/)).not.toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(1);
  });

  it('does not use an old analysis contract after the same-version draft changes', async () => {
    const view = mount();
    const changed = structuredClone(view.document); changed.nodes[0].config.toolCode = 'different-tool';
    view.update({ document: changed });
    expect(screen.getByText(/等待当前草稿的服务端分析/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '检查样例' })).not.toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).not.toHaveBeenCalled();
  });

  it('keeps an execution sample current after layout-only changes without requiring another analysis', async () => {
    const view = mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    await screen.findByText(/当前样例检查通过/);
    const moved = structuredClone(view.document); moved.nodes[0].position.x += 300;
    moved.designerPayload = { groups: [{ title: '视觉分组' }] };
    view.update({ document: moved });
    expect(screen.getByRole('button', { name: '检查样例' })).toBeEnabled();
    expect(screen.getByText(/当前样例检查通过/)).toBeInTheDocument();
    expect(screen.queryByText(/旧样例结果/)).not.toBeInTheDocument();
    expect(api.testWorkflowDesignerNode).toHaveBeenCalledTimes(1);
  });

  it('rejects a success result belonging to a different authoring digest', async () => {
    api.testWorkflowDesignerNode.mockResolvedValue({ ...result('wrong-draft-output'), authoringDigest: 'another-draft' });
    mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    expect(await screen.findByText(/请求结果暂时未知/)).toBeInTheDocument();
    expect(screen.queryByText(/wrong-draft-output/)).not.toBeInTheDocument();
    expect(screen.queryByText(/当前样例检查通过/)).not.toBeInTheDocument();
  });

  it('discards an in-flight result and removes test controls after edit permission is revoked', async () => {
    const pending = deferred<WorkflowDesignerNodeTestResult>();
    api.testWorkflowDesignerNode.mockReturnValue(pending.promise);
    const view = mount();
    fireEvent.click(screen.getByRole('button', { name: '检查样例' }));
    const session = auth(); session.permissionsSet.clear();
    view.update({ auth: session });
    await act(async () => { pending.resolve(result('private-output')); });
    expect(screen.getByText(/无样例检查权限/)).toBeInTheDocument();
    expect(screen.queryByText(/private-output/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '检查样例' })).not.toBeInTheDocument();
  });
});
