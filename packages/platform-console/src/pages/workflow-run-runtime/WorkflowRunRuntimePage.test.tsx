import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { createMemoryRouter, MemoryRouter, Route, RouterProvider, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkflowRunRuntimePage } from './WorkflowRunRuntimePage';
import type { WorkflowRuntimeOverlayModel } from '../../features/workflow-designer/workflowRuntimeOverlay';

const workflowRunApiMock = vi.hoisted(() => ({
  getWorkflowRunRuntime: vi.fn(),
  getWorkflowRunSummary: vi.fn(),
  getWorkflowRunTemplate: vi.fn(),
  getWorkflowRunNodeDetail: vi.fn(),
  getWorkflowRunEvents: vi.fn(),
  getWorkflowRunForm: vi.fn(),
  submitWorkflowRunForm: vi.fn(),
  saveWorkflowRunFormDraft: vi.fn(),
  decideWorkflowApproval: vi.fn()
}));

const workflowTemplateApiMock = vi.hoisted(() => ({
  getWorkflowTemplate: vi.fn()
}));

vi.mock('../../shared/api/workflowRunApi', () => workflowRunApiMock);
vi.mock('../../shared/api/workflowTemplateApi', () => workflowTemplateApiMock);
vi.mock('../../features/workflow-designer/CozeWorkflowDesigner', () => ({
  CozeWorkflowDesigner: ({
    editable,
    runtimeOverlay,
    onSelectionChange
  }: {
    editable: boolean;
    runtimeOverlay?: WorkflowRuntimeOverlayModel;
    onSelectionChange?: (selection: { type: 'node'; nodeKey: string }) => void;
  }) => (
    <div
      data-testid="runtime-coze-designer"
      data-editable={String(editable)}
      data-waiting={runtimeOverlay?.waitingNodeKeys.join(',')}
      data-failed={runtimeOverlay?.failedNodeKeys.join(',')}
    >
      <button type="button" onClick={() => onSelectionChange?.({ type: 'node', nodeKey: 'approval' })}>
        选择审批节点
      </button>
      <button type="button" onClick={() => onSelectionChange?.({ type: 'node', nodeKey: 'join' })}>
        选择JOIN节点
      </button>
      <button type="button" onClick={() => onSelectionChange?.({ type: 'node', nodeKey: 'route' })}>
        选择分支节点
      </button>
    </div>
  )
}));

describe('WorkflowRunRuntimePage', () => {
  beforeEach(() => {
    workflowRunApiMock.getWorkflowRunRuntime.mockResolvedValue(runtimeResponse());
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(runtimeResponse());
    workflowRunApiMock.getWorkflowRunTemplate.mockResolvedValue(templateDetail());
    workflowRunApiMock.getWorkflowRunNodeDetail.mockImplementation(async (_runId, id) => ({ nodeRun: runtimeResponse().nodeRuns.find(n => n.nodeRunId === id), attempts: runtimeResponse().attempts, tokens: [], approvalTasks: runtimeResponse().approvalTasks, approvalDecisions: runtimeResponse().approvalDecisions }));
    workflowRunApiMock.getWorkflowRunEvents.mockResolvedValue({ events: runtimeResponse().events, nextSequence: 1, hasMore: false });
    workflowRunApiMock.decideWorkflowApproval.mockResolvedValue(runtimeResponse().run);
    workflowTemplateApiMock.getWorkflowTemplate.mockResolvedValue(templateDetail());
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
    vi.unstubAllGlobals();
  });

  it('separates system work from human handling and opens execution facts on demand', async () => {
    const user = userEvent.setup();
    const data = runtimeResponse();
    data.nodeRuns = [{ ...data.nodeRuns[0], nodeKey: 'verify', nodeType: 'TOOL', status: 'RUNNING' }];
    data.approvalTasks = [];
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    workflowRunApiMock.getWorkflowRunTemplate.mockResolvedValue({ ...templateDetail(), flowName: '材料核验流程', nodes: [{ ...templateDetail().nodes[0], nodeKey: 'verify', nodeName: '自动核验材料', ownerType: 'EXTERNAL' }] });
    renderRuntimePage();
    expect(await screen.findByRole('heading', { name: '材料核验流程' })).toBeInTheDocument();
    expect(screen.getByRole('region', { name: '系统处理' })).toHaveTextContent('自动核验材料');
    expect(screen.getByRole('region', { name: '系统处理' })).toHaveTextContent('责任方：外部责任方');
    expect(screen.queryByRole('region', { name: '人工待处理' })).not.toBeInTheDocument();
    expect(screen.queryByText('当前待办')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('审批意见')).not.toBeInTheDocument();
    expect(screen.queryByText('运行事件')).not.toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    expect(await screen.findByText(/#1 NODE_WAITING_APPROVAL/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: '检查新事件' }));
    await waitFor(() => expect(workflowRunApiMock.getWorkflowRunEvents).toHaveBeenLastCalledWith('9201', 1, 50));
  });

  it('loads execution events on demand, retries the same cursor and keeps earlier records visible', async () => {
    const user = userEvent.setup();
    const data = runtimeResponse();
    const page = { events: data.events, nextSequence: 1, hasMore: true };
    let finish!: (result: typeof page) => void;
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue({ ...data, events: [] });
    workflowRunApiMock.getWorkflowRunEvents
      .mockRejectedValueOnce(new Error('temporary failure'))
      .mockReturnValueOnce(new Promise<typeof page>(resolve => { finish = resolve; }))
      .mockRejectedValueOnce(new Error('interrupted'));
    renderRuntimePage();
    await screen.findByRole('tab', { name: '执行记录' });
    expect(workflowRunApiMock.getWorkflowRunEvents).not.toHaveBeenCalled();

    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    expect(await screen.findByText('事件加载失败，请重试。')).toBeInTheDocument();
    expect(screen.queryByText('暂无事件')).not.toBeInTheDocument();
    const retry = screen.getByRole('button', { name: '重试加载事件' });
    retry.focus();
    await user.keyboard('{Enter}');
    expect(await screen.findByText('正在加载运行事件…')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '正在加载事件', busy: true })).toHaveFocus();
    await act(async () => { finish(page); });
    expect(await screen.findByText('#1 NODE_WAITING_APPROVAL')).toHaveFocus();
    expect(screen.getByRole('button', { name: '加载更多事件' })).toBeEnabled();
    await user.click(screen.getByRole('tab', { name: '办理内容' }));
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    await user.click(screen.getByRole('button', { name: '加载更多事件' }));
    expect(await screen.findByText('事件加载失败，已有记录已保留。')).toBeInTheDocument();
    expect(screen.getByText('#1 NODE_WAITING_APPROVAL')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重试加载事件' })).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(await screen.findByRole('button', { name: '检查新事件' })).toHaveFocus();
    expect(screen.getAllByText('#1 NODE_WAITING_APPROVAL')).toHaveLength(1);
    expect(workflowRunApiMock.getWorkflowRunEvents.mock.calls).toEqual([
      ['9201', 0, 50], ['9201', 0, 50], ['9201', 1, 50], ['9201', 1, 50]
    ]);
  });

  it('retains unsaved graph form input and dirty guard across tabs', async () => {
    const flowMode = 'GRAPH';
    const user = userEvent.setup();
    const fixture = runtimeResponse();
    const data = {
      ...fixture,
      run: { ...fixture.run, flowMode },
      nodeRuns: [{ ...fixture.nodeRuns[0], nodeKey: 'collect', nodeType: 'FORM', status: 'READY' }],
      summary: {
        ...fixture.summary, nodeRunStatusCounts: { READY: 1 }, attemptStatusCounts: {},
        hasReadyNode: true, hasWaitingNode: false, waitReason: 'WAITING_FORM'
      },
      approvalTasks: []
    };
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    workflowRunApiMock.getWorkflowRunTemplate.mockResolvedValue({ ...templateDetail(), flowMode, nodes: [{ ...templateDetail().nodes[0], nodeKey: 'collect', nodeName: '填写材料' }] });
    workflowRunApiMock.getWorkflowRunForm.mockResolvedValue({ runId: '9201', nodeRunId: '9304', nodeKey: 'collect', nodeName: '填写材料', nodeType: 'FORM', status: 'READY', viewCode: 'collect', actionSchema: {}, inputRefs: {}, versionNo: 1, allowedPorts: ['success'], allowedActions: ['VIEW', 'SUBMIT'], draftPayload: { name: '' }, formConfig: { fields: [{ key: 'name', label: '公司名称', type: 'TEXT', required: true }] } });
    renderRuntimePage();
    expect(await screen.findByText('等待填写表单')).toBeVisible();
    await user.type(await screen.findByLabelText('公司名称'), '未提交的公司');
    await user.click(screen.getByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    const leaving = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leaving);
    expect(leaving.defaultPrevented).toBe(true);
    await user.click(screen.getByRole('tab', { name: '办理内容' }));
    expect(screen.getByLabelText('公司名称')).toHaveValue('未提交的公司');
    expect(workflowRunApiMock.getWorkflowRunForm).toHaveBeenCalledTimes(1);
  });

  it('keeps navigation blocked while any runtime form is pending and confirms other unsaved forms afterward', async () => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
    const user = userEvent.setup();
    const data = runtimeResponse();
    data.nodeRuns = [
      { ...data.nodeRuns[0], nodeKey: 'first-form', nodeType: 'FORM', status: 'WAITING_SIGNAL' },
      { ...data.nodeRuns[0], nodeRunId: '9305', nodeKey: 'second-form', nodeType: 'FORM', status: 'WAITING_SIGNAL' }
    ];
    data.approvalTasks = [];
    const template = templateDetail();
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    workflowRunApiMock.getWorkflowRunTemplate.mockResolvedValue({
      ...template, nodes: data.nodeRuns.map(node => ({ ...template.nodes[0], nodeKey: node.nodeKey, nodeName: node.nodeKey }))
    });
    workflowRunApiMock.getWorkflowRunForm.mockImplementation(async (runId, nodeRunId) => ({
      runId, nodeRunId, allowedPorts: ['success'], allowedActions: ['VIEW', 'SAVE_DRAFT'], versionNo: 1,
      draftPayload: { name: '' }, formConfig: { fields: [{ key: 'name', label: `公司名称 ${nodeRunId}`, type: 'TEXT' }] }
    }));
    let finishSaving!: () => void;
    workflowRunApiMock.saveWorkflowRunFormDraft.mockImplementationOnce((runId, nodeRunId, input) => new Promise(resolve => {
      finishSaving = () => resolve({ runId, nodeRunId, allowedPorts: ['success'], allowedActions: ['VIEW', 'SAVE_DRAFT'], versionNo: 2, draftPayload: input.data, formConfig: { fields: [{ key: 'name', label: `公司名称 ${nodeRunId}`, type: 'TEXT' }] } });
    }));
    const router = createMemoryRouter([
      { path: '/platform/workflow-runs/:runId/runtime', element: <WorkflowRunRuntimePage /> },
      { path: '/platform/workflow-runs', element: <div>运行查询列表</div> }
    ], { initialEntries: ['/platform/workflow-runs', '/platform/workflow-runs/9201/runtime'], future: { v7_relativeSplatPath: true } });
    render(<AntdApp><RouterProvider router={router} future={{ v7_startTransition: true }} /></AntdApp>);

    await user.type(await screen.findByLabelText('公司名称 9304'), '待保存公司');
    await user.type(screen.getByLabelText('公司名称 9305'), '其他未保存公司');
    await user.click(screen.getAllByRole('button', { name: '保存草稿' })[0]);
    await waitFor(() => expect(workflowRunApiMock.saveWorkflowRunFormDraft).toHaveBeenCalledTimes(1));
    await user.click(screen.getByRole('link', { name: '返回运行查询' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByLabelText('公司名称 9305')).toHaveValue('其他未保存公司');
    await act(async () => finishSaving());

    await act(async () => router.navigate(-1));
    const confirmation = await screen.findByRole('dialog', { name: '离开当前页面？' });
    await user.click(within(confirmation).getByRole('button', { name: '继续编辑' }));
    expect(screen.getByLabelText('公司名称 9305')).toHaveValue('其他未保存公司');
    await user.click(screen.getByRole('link', { name: '返回运行查询' }));
    await user.click(within(await screen.findByRole('dialog', { name: '离开当前页面？' })).getByRole('button', { name: /离\s*开/ }));
    expect(await screen.findByText('运行查询列表')).toBeInTheDocument();
    router.dispose();
  });

  it('retains an approval opinion across progress and execution records', async () => {
    const user = userEvent.setup();
    renderRuntimePage();
    await user.type(await screen.findByLabelText('审批意见'), '已核实材料');
    await user.click(screen.getByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    await user.click(screen.getByRole('tab', { name: '办理内容' }));
    expect(screen.getByLabelText('审批意见')).toHaveValue('已核实材料');
  });

  it.each([
    ['/platform/workflow-runs?status=ACTIVE&page=2', '/platform/workflow-runs?status=ACTIVE&page=2'],
    ['https://example.com', '/platform/workflow-runs'],
    ['/platform/workflow-runs/other', '/platform/workflow-runs']
  ])('returns to the originating query only for a workflow list URL: %s', async (returnTo, expected) => {
    renderRuntimePage(returnTo);
    expect(await screen.findByRole('link', { name: '返回运行查询' })).toHaveAttribute('href', expected);
  });

  it('distinguishes human handling, dependency waiting and failed work', async () => {
    renderRuntimePage();
    expect(await screen.findByRole('region', { name: '人工待处理' })).toHaveTextContent('Approval');
    expect(screen.getByRole('region', { name: '等待' })).toHaveTextContent('Join');
    expect(screen.getByRole('region', { name: '异常' })).toHaveTextContent('处理失败');
    expect(screen.getByRole('region', { name: '人工待处理' })).toHaveTextContent('责任方：平台人员');
  });



  it('renders readonly template graph with runtime overlay', async () => {
    renderRuntimePage();

    const user = userEvent.setup();
    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    expect(await screen.findByText('运行态图')).toBeInTheDocument();
    const designer = await screen.findByTestId('runtime-coze-designer');
    expect(designer).toHaveAttribute('data-editable', 'false');
    expect(screen.getByTestId('runtime-coze-designer')).toHaveAttribute('data-waiting', 'approval');
    expect(screen.getByTestId('runtime-coze-designer')).toHaveAttribute('data-failed', 'archive');
    await user.click(screen.getByRole('tab', { name: '执行记录' }));
    expect(screen.getByText('agent-onboarding')).toBeInTheDocument();
    expect(screen.getByText('运行事件')).toBeInTheDocument();
    expect(screen.getByText(/#1 NODE_WAITING_APPROVAL/)).toBeInTheDocument();
    expect(workflowRunApiMock.getWorkflowRunSummary).toHaveBeenCalledWith('9201');
    expect(workflowRunApiMock.getWorkflowRunTemplate).toHaveBeenCalledWith('9201');
  });

  it('shows runtime facts for the selected graph node', async () => {
    const user = userEvent.setup();
    renderRuntimePage();

    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('button', { name: '选择审批节点' }));

    await waitFor(() => expect(screen.getByText('approval')).toBeInTheDocument());
    expect(screen.getByText('WAITING_APPROVAL')).toBeInTheDocument();
    expect(screen.getByText('路径 approval_loop/1')).toBeInTheDocument();
    expect(screen.getByText('第 2 次')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('combobox', { name: '选择节点' })).toHaveFocus());
    expect(screen.getByText('9404')).toBeInTheDocument();
    expect(screen.getByText('Attempt #1')).toBeInTheDocument();
    expect(screen.getByText('input-digest-approval')).toBeInTheDocument();
    expect(screen.getByText(/"mode": "FIRST_DECISION"/)).toBeInTheDocument();
    expect(screen.getByText('审批任务')).toBeInTheDocument();
    expect(screen.getByText('9504')).toBeInTheDocument();
    expect(screen.getByText('SYS_USER:1001 同意')).toBeInTheDocument();
  });

  it('loads frozen join facts from node details and marks bounded histories as partial', async () => {
    const user = userEvent.setup();
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue({ ...runtimeResponse(), joinSnapshots: [], branchSnapshots: [] });
    workflowRunApiMock.getWorkflowRunNodeDetail.mockResolvedValue({
      nodeRun: runtimeResponse().nodeRuns.find(node => node.nodeKey === 'join'),
      attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [],
      joinSnapshots: runtimeResponse().joinSnapshots, branchSnapshots: [], approvalDecisionsTruncated: true
    });
    renderRuntimePage();
    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('button', { name: '选择JOIN节点' }));
    expect(await screen.findByText('冻结 JOIN 分支')).toBeInTheDocument();
    expect(screen.getByText('节点历史已截断，当前展示最近的部分记录。')).toBeInTheDocument();
  });

  it('shows frozen join branch snapshot for the selected join node', async () => {
    const user = userEvent.setup();
    renderRuntimePage();

    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('button', { name: '选择JOIN节点' }));

    await waitFor(() => expect(screen.getByText('join')).toBeInTheDocument());
    expect(screen.getByText('冻结 JOIN 分支')).toBeInTheDocument();
    expect(screen.getByText('join:0')).toBeInTheDocument();
    expect(screen.getByText('left->join')).toBeInTheDocument();
    expect(screen.getByText('right->join')).toBeInTheDocument();
  });

  it('shows frozen branch snapshot for the selected branch node', async () => {
    const user = userEvent.setup();
    renderRuntimePage();

    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('button', { name: '选择分支节点' }));

    await waitFor(() => expect(screen.getByText('route')).toBeInTheDocument());
    expect(screen.getByText('冻结动态分支')).toBeInTheDocument();
    expect(screen.getByText('route:0')).toBeInTheDocument();
    expect(screen.getByText('route->left')).toBeInTheDocument();
    expect(screen.getByText('left')).toBeInTheDocument();
  });

  it('selects the active iteration instead of an older completed run in a bounded summary', async () => {
    const user = userEvent.setup();
    const data = runtimeResponse();
    data.nodeRuns = [{ ...data.nodeRuns[0], nodeRunId: 'new-iteration', status: 'READY', iterationNo: 2 }, { ...data.nodeRuns[0], nodeRunId: 'old-iteration', status: 'SUCCEEDED', iterationNo: 1 }];
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    workflowRunApiMock.getWorkflowRunNodeDetail.mockImplementation(async (_run, id) => ({ nodeRun: data.nodeRuns.find(node => node.nodeRunId === id), attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [] }));
    renderRuntimePage();
    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(await screen.findByRole('button', { name: '选择审批节点' }));
    await waitFor(() => expect(workflowRunApiMock.getWorkflowRunNodeDetail).toHaveBeenCalledWith('9201', 'new-iteration'));
    expect(screen.queryByText('old-iteration')).not.toBeInTheDocument();
  });

  it('opens the exact clicked active node run and resets that choice for graph selection', async () => {
    const user = userEvent.setup();
    const data = runtimeResponse();
    data.nodeRuns = [{ ...data.nodeRuns[0], nodeRunId: 'new-iteration', status: 'READY', iterationNo: 2 }, { ...data.nodeRuns[0], nodeRunId: 'old-iteration', status: 'READY', iterationNo: 1 }];
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    workflowRunApiMock.getWorkflowRunNodeDetail.mockImplementation(async (_run, id) => ({ nodeRun: data.nodeRuns.find(node => node.nodeRunId === id), attempts: [], tokens: [], approvalTasks: [], approvalDecisions: [] }));
    renderRuntimePage();
    const actions = await screen.findAllByRole('button', { name: '查看节点详情' });
    await user.click(actions[0]);
    await waitFor(() => expect(workflowRunApiMock.getWorkflowRunNodeDetail).toHaveBeenLastCalledWith('9201', 'new-iteration'));
    await user.click(screen.getByRole('tab', { name: '办理内容' }));
    await user.click(screen.getAllByRole('button', { name: '查看节点详情' })[1]);
    await waitFor(() => expect(workflowRunApiMock.getWorkflowRunNodeDetail).toHaveBeenLastCalledWith('9201', 'old-iteration'));
  });

  it('keeps the last good runtime and opinion when a refresh fails', async () => {
    const user = userEvent.setup();
    renderRuntimePage();
    const opinion = await screen.findByLabelText('审批意见');
    await user.type(opinion, '资料已核对');
    workflowRunApiMock.getWorkflowRunSummary.mockRejectedValueOnce(new Error('offline'));
    await user.click(screen.getByRole('button', { name: /刷\s*新/ }));
    await screen.findByText(/已保留上次/);
    expect(opinion).toHaveValue('资料已核对');
    expect(screen.getByRole('heading', { name: 'Agent onboarding' })).toBeInTheDocument();
  });

  it('does not offer approval to a user with no allowed actions', async () => {
    const data = runtimeResponse();
    data.approvalTasks[0].allowedActions = [];
    workflowRunApiMock.getWorkflowRunSummary.mockResolvedValue(data);
    renderRuntimePage();
    await screen.findByRole('heading', { name: 'Agent onboarding' });
    expect(screen.queryByRole('button', { name: /^同\s*意$/ })).not.toBeInTheDocument();
    expect(await screen.findByText(/当前账号无可执行审批动作/)).toBeInTheDocument();
  });

  it('reuses the approval request key and opinion after an uncertain failure', async () => {
    const user = userEvent.setup();
    workflowRunApiMock.decideWorkflowApproval.mockRejectedValueOnce(new Error('timeout'));
    renderRuntimePage();
    await user.type(await screen.findByLabelText('审批意见'), '资料已核对');
    await user.click(screen.getByRole('button', { name: /^同\s*意$/ }));
    await screen.findByText('审批决策提交失败');
    await user.click(screen.getByRole('button', { name: /^同\s*意$/ }));
    await waitFor(() => expect(workflowRunApiMock.decideWorkflowApproval).toHaveBeenCalledTimes(2));
    const first = workflowRunApiMock.decideWorkflowApproval.mock.calls[0][2];
    const second = workflowRunApiMock.decideWorkflowApproval.mock.calls[1][2];
    expect(first.outputRefs.opinion).toBe('资料已核对');
    expect(second).toEqual(first);
  });

  it('immediately loads the accepted decision even with a slow earlier refresh and ignores its late result', async () => {
    const user = userEvent.setup();
    renderRuntimePage();
    const decision = await screen.findByRole('button', { name: /^同\s*意$/ });
    const older = runtimeResponse();
    let finishEarlier!: () => void;
    workflowRunApiMock.getWorkflowRunSummary
      .mockImplementationOnce(() => new Promise(resolve => { finishEarlier = () => resolve(older); }))
      .mockResolvedValueOnce({ ...older, run: { ...older.run, status: 'COMPLETED' } });
    await user.click(screen.getByRole('button', { name: /刷\s*新/ }));
    expect(workflowRunApiMock.getWorkflowRunSummary).toHaveBeenCalledTimes(2);
    await user.click(decision);
    await waitFor(() => expect(workflowRunApiMock.getWorkflowRunSummary).toHaveBeenCalledTimes(3));
    expect(await screen.findByText(/流程已完成/)).toBeVisible();
    expect(screen.getByRole('tab', { name: /办理内容$/ })).toHaveFocus();
    await act(async () => finishEarlier());
    expect(screen.getByText(/流程已完成/)).toBeVisible();
    expect(screen.queryByLabelText('审批意见')).toBeNull();
  });

  it('does not take focus back from an open history when approval completes', async () => {
    const user = userEvent.setup();
    renderRuntimePage();
    let finish!: () => void;
    workflowRunApiMock.decideWorkflowApproval.mockImplementationOnce(() => new Promise(resolve => {
      finish = () => resolve({});
    }));
    await user.click(await screen.findByRole('button', { name: /^同\s*意$/ }));
    const progress = screen.getByRole('tab', { name: '流程进度' });
    await user.click(progress);
    expect(progress).toHaveFocus();
    await act(async () => finish());
    expect(progress).toHaveFocus();
    expect(progress).toHaveAttribute('aria-selected', 'true');
  });

  it('submits approval decision for waiting approval node', async () => {
    const user = userEvent.setup();
    renderRuntimePage();

    await user.click(await screen.findByRole('tab', { name: '流程进度' }));
    await user.click(screen.getByRole('button', { name: '选择审批节点' }));
    await user.click(screen.getByRole('tab', { name: '办理内容' }));
    await user.click(await screen.findByRole('button', { name: /^同\s*意$/ }));

    await waitFor(() => expect(workflowRunApiMock.decideWorkflowApproval).toHaveBeenCalledWith(
      '9201',
      '9304',
      {
        selectedPorts: ['approved'],
        outputRefs: { decision: 'approved' },
        idempotencyKey: expect.stringMatching(/^approval-9304-approved-/)
      }
    ));
    expect(workflowRunApiMock.getWorkflowRunSummary).toHaveBeenCalledTimes(2);
  });
});

function renderRuntimePage(returnTo?: string) {
  render(
    <AntdApp>
      <MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }} initialEntries={[{ pathname: '/platform/workflow-runs/9201/runtime', state: { returnTo } }]}>
        <Routes>
          <Route path="/platform/workflow-runs/:runId/runtime" element={<WorkflowRunRuntimePage />} />
        </Routes>
      </MemoryRouter>
    </AntdApp>
  );
}

function runtimeResponse() {
  return {
    run: {
      runId: '9201',
      tenantId: '1001',
      sourceAppId: '1',
      flowCode: 'agent-onboarding',
      flowMode: 'GRAPH',
      flowVersion: 2,
      status: 'ACTIVE',
      startedAt: '2026-08-26T08:00:00Z',
      createdAt: '2026-08-26T08:00:00Z',
      updatedAt: '2026-08-26T08:05:00Z',
      versionNo: 3
    },
    summary: {
      nodeRunStatusCounts: { WAITING_APPROVAL: 1, FAILED: 1 },
      attemptStatusCounts: { WAITING_APPROVAL: 1 },
      tokenStatusCounts: {},
      signalSubscriptionStatusCounts: {},
      hasReadyNode: false,
      hasRunningNode: false,
      hasWaitingNode: true,
      hasRetryScheduledNode: false
    },
    nodeRuns: [
      {
        nodeRunId: '9304',
        runId: '9201',
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        status: 'WAITING_APPROVAL',
        iterationNo: 1,
        iterationPath: 'approval_loop/1',
        inputRefs: {},
        outputRefs: {},
        selectedPorts: [],
        error: {},
        readyAt: '2026-08-26T08:04:00Z',
        createdAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:04:00Z',
        versionNo: 1
      },
      {
        nodeRunId: '9305',
        runId: '9201',
        nodeKey: 'archive',
        nodeType: 'TOOL',
        status: 'FAILED',
        iterationNo: 0,
        iterationPath: 'root',
        inputRefs: {},
        outputRefs: {},
        selectedPorts: [],
        error: { errorCode: 'ARCHIVE_FAILED' },
        createdAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:04:00Z',
        versionNo: 1
      },
      {
        nodeRunId: '9306',
        runId: '9201',
        nodeKey: 'join',
        nodeType: 'JOIN',
        status: 'READY',
        iterationNo: 0,
        iterationPath: 'root',
        inputRefs: {},
        outputRefs: {},
        selectedPorts: [],
        error: {},
        readyAt: '2026-08-26T08:04:30Z',
        createdAt: '2026-08-26T08:00:00Z',
        updatedAt: '2026-08-26T08:04:30Z',
        versionNo: 1
      }
    ],
    attempts: [
      {
        attemptId: '9404',
        runId: '9201',
        nodeRunId: '9304',
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        attemptNo: 1,
        status: 'WAITING_APPROVAL',
        executorType: 'APPROVAL',
        inputDigest: 'input-digest-approval',
        idempotencyKey: 'approval-1',
        deliveryKey: 'approval-1',
        receipt: {},
        result: { policy: { mode: 'FIRST_DECISION' } },
        usage: {},
        error: {},
        createdAt: '2026-08-26T08:04:00Z',
        updatedAt: '2026-08-26T08:04:00Z',
        versionNo: 1
      }
    ],
    tokens: [],
    signalSubscriptions: [],
    approvalTasks: [
      {
        taskId: '9504',
        runId: '9201',
        nodeRunId: '9304',
        attemptId: '9404',
        status: 'ACTIVE',
        policyMode: 'ALL_APPROVE',
        requiredApprovals: 2,
        allowedActions: ['approved', 'rejected'],
        candidateKeys: ['SYS_USER:1001', 'SYS_USER:1002'],
        policy: { mode: 'ALL' },
        assigneePolicy: { userIds: ['1001', '1002'] },
        decisionSchema: { actions: ['approved', 'rejected'] },
        deadlineAt: '2026-08-26T09:04:00Z',
        createdAt: '2026-08-26T08:04:00Z',
        completedAt: null,
        updatedAt: '2026-08-26T08:04:00Z',
        versionNo: 0
      }
    ],
    approvalDecisions: [
      {
        decisionId: '9604',
        runId: '9201',
        approvalTaskId: '9504',
        nodeRunId: '9304',
        attemptId: '9404',
        deciderType: 'SYS_USER',
        deciderId: '1001',
        decision: 'approved',
        outputRefs: { decision: 'approved' },
        selectedPorts: ['approved'],
        decidedAt: '2026-08-26T08:04:30Z',
        createdAt: '2026-08-26T08:04:30Z'
      }
    ],
    joinSnapshots: [
      {
        snapshotId: '9704',
        runId: '9201',
        joinNodeKey: 'join',
        joinActivationKey: 'join:0',
        joinMode: 'ALL',
        requiredArrivals: 2,
        expectedEdgeKeys: ['left->join', 'right->join'],
        frozenAt: '2026-08-26T08:04:20Z'
      }
    ],
    branchSnapshots: [
      {
        snapshotId: '9804',
        runId: '9201',
        branchActivationKey: 'route:0',
        sourceNodeRunId: '9303',
        sourceNodeKey: 'route',
        selectedEdgeKeys: ['route->left'],
        selectedTargetNodeKeys: ['left'],
        createdAt: '2026-08-26T08:03:30Z'
      }
    ],
    events: [
      {
        sequence: 1,
        eventType: 'NODE_WAITING_APPROVAL',
        payload: { nodeKey: 'approval' },
        occurredAt: '2026-08-26T08:04:00Z'
      }
    ]
  };
}

function templateDetail() {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    flowMode: 'GRAPH',
    version: 2,
    status: 'PUBLISHED',
    nodes: [
      {
        nodeKey: 'route',
        nodeType: 'CONDITION',
        nodeName: 'Route',
        ownerType: 'PLATFORM',
        viewCode: 'route',
        sortNo: 10,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'left', label: 'left', direction: 'output' },
            { portKey: 'right', label: 'right', direction: 'output' }
          ]
        }
      },
      {
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        nodeName: 'Approval',
        ownerType: 'PLATFORM',
        viewCode: 'approval',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'approved', label: 'approved', direction: 'output' },
            { portKey: 'rejected', label: 'rejected', direction: 'output' }
          ]
        }
      },
      {
        nodeKey: 'join',
        nodeType: 'JOIN',
        nodeName: 'Join',
        ownerType: 'PLATFORM',
        viewCode: 'join',
        sortNo: 30,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'left', label: 'left', direction: 'input' },
            { portKey: 'right', label: 'right', direction: 'input' },
            { portKey: 'done', label: 'done', direction: 'output' }
          ]
        }
      }
    ],
    graphDefinition: {
      edges: [],
      limits: {},
      designerPayload: {
        nodes: {
          approval: { x: 80, y: 120, width: 180, height: 72 }
        }
      }
    }
  };
}
