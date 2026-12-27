import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { PlatformConsoleAuthProvider } from '../../features/auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../types';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { ScheduledTasksPage } from './ScheduledTasksPage';

const scheduledTaskApiMock = vi.hoisted(() => ({
  activateScheduledTaskDefinition: vi.fn(),
  createScheduledTaskSchedule: vi.fn(),
  disableScheduledTaskDefinition: vi.fn(),
  disableScheduledTaskSchedule: vi.fn(),
  enableScheduledTaskSchedule: vi.fn(),
  listScheduledTaskDefinitions: vi.fn(),
  listScheduledTaskSchedules: vi.fn(),
  listScheduledTaskTriggers: vi.fn(),
  syncScheduledTaskSchedule: vi.fn(),
  triggerScheduledTaskSchedule: vi.fn(),
  updateScheduledTaskDefinitionScope: vi.fn(),
  updateScheduledTaskSchedule: vi.fn()
}));

vi.mock('../../features/http-profiles/HttpProfileSelect', () => ({ HttpProfileSelect: () => <span>HTTP 端点选择</span> }));
vi.mock('../../shared/api/scheduledTaskApi', () => scheduledTaskApiMock);


const auth: PlatformConsoleAuthState = {
  me: { app: { appId: '2', appCode: 'platform', appName: '平台', appVersion: '0' }, dataScopes: [], tenant: { tenantId: '9', tenantCode: 'admin', tenantName: '管理租户', tenantType: 'ADMIN', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: '管理员', userType: 'INTERNAL' }, roleCodes: [], permissionCodes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const },
  sessionVersion: 'session-a', permissionsSet: new Set(['scheduled-task:schedule:write', 'scheduled-task:schedule:trigger', 'scheduled-task:definition:write', 'http-client:profile:write']), rolesSet: new Set(), availableTenants: [], isAuthenticated: true, isInitializing: false, isSwitchingTenant: false,
  logout: vi.fn(), refreshMe: async () => null, loadAvailableTenants: async () => [], switchTenant: async () => undefined
};

describe('ScheduledTasksPage', () => {
  it('rejects blank fields before submission and returns focus to a conflicting code after the request', async () => {
    const user = userEvent.setup();
    const create = scheduledTaskApiMock.createScheduledTaskSchedule;
    create.mockRejectedValueOnce(new ApiError('validation', 'conflict', 409, 'SCHEDULED_TASK_SCHEDULE_CODE_EXISTS'));
    create.mockResolvedValueOnce(schedule());
    renderPage();
    const open = screen.getByRole('button', { name: '新增计划' });
    await waitFor(() => expect(open).toBeEnabled());
    await user.click(open);
    const form = within(await screen.findByRole('dialog'));
    const code = form.getByRole('textbox', { name: '计划编码' });
    const name = form.getByRole('textbox', { name: '计划名称' });
    const save = form.getByRole('button', { name: '保存计划' });
    fireEvent.change(code, { target: { value: '   ' } });
    fireEvent.change(name, { target: { value: '   ' } });
    await user.click(save);
    expect(await form.findByText('请输入计划编码')).toBeVisible();
    expect(form.getByText('请输入计划名称')).toBeVisible();
    expect(create).not.toHaveBeenCalled();
    fireEvent.change(code, { target: { value: 'first' } });
    fireEvent.change(name, { target: { value: '  月末巡检 ' } });
    await user.click(save);
    expect(await form.findByText('计划编码已存在，请更换编码')).toBeVisible();
    await waitFor(() => expect(code).toHaveFocus());
    fireEvent.change(code, { target: { value: ' second ' } });
    await user.click(save);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(create).toHaveBeenCalledTimes(2);
    expect(create).toHaveBeenLastCalledWith(expect.objectContaining({ scheduleCode: 'second', scheduleName: '月末巡检' }));
  });

  beforeEach(() => {
    scheduledTaskApiMock.listScheduledTaskDefinitions.mockResolvedValue([definition()]);
    scheduledTaskApiMock.listScheduledTaskSchedules.mockResolvedValue(page([schedule()]));
    scheduledTaskApiMock.listScheduledTaskTriggers.mockResolvedValue(page([triggerRecord()]));
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('recovers task templates independently and waits for the trigger tab before reading its list', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.listScheduledTaskDefinitions.mockRejectedValueOnce(new Error('unavailable'));
    renderPage();
    const retry = await screen.findByRole('button', { name: '重试加载任务模板' });
    expect(screen.getByRole('button', { name: '新增计划' })).toBeDisabled();
    expect(scheduledTaskApiMock.listScheduledTaskTriggers).not.toHaveBeenCalled();
    expect(await screen.findByText('平台执行')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: '计划编码 / 名称' }), 'working');
    await user.click(retry);
    await waitFor(() => expect(screen.getByRole('button', { name: '新增计划' })).toBeEnabled());
    expect(screen.getByRole('textbox', { name: '计划编码 / 名称' })).toHaveValue('working');
    expect(scheduledTaskApiMock.listScheduledTaskDefinitions).toHaveBeenCalledTimes(2);
    expect(scheduledTaskApiMock.listScheduledTaskSchedules).toHaveBeenCalledTimes(1);
    expect(scheduledTaskApiMock.createScheduledTaskSchedule).not.toHaveBeenCalled();
    await user.click(screen.getByRole('tab', { name: '触发记录' }));
    await waitFor(() => expect(scheduledTaskApiMock.listScheduledTaskTriggers).toHaveBeenCalledOnce());
  });

  it('distinguishes failed template reads from a real empty template catalog', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.listScheduledTaskDefinitions.mockRejectedValueOnce(new Error('unavailable')).mockResolvedValue([]);
    renderPage();
    await user.click(await screen.findByRole('tab', { name: '任务模板' }));
    const region = await screen.findByRole('region', { name: '任务模板' });
    const failed = await within(region).findByRole('alert');
    expect(failed).toHaveTextContent('任务模板加载失败');
    expect(within(region).queryByText('暂无任务模板')).not.toBeInTheDocument();
    await user.click(within(failed).getByRole('button', { name: /重\s*试/ }));
    expect(await within(region).findByText('暂无任务模板')).toBeInTheDocument();
    expect(within(region).queryByRole('alert')).not.toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '运行计划' }));
    expect(await screen.findByText('暂无任务模板，暂时无法新增计划。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增计划' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '刷新任务模板' }));
    expect(scheduledTaskApiMock.listScheduledTaskDefinitions).toHaveBeenCalledTimes(3);
  });

  it('skips inactive templates when adding a plan and asks for the HTTP profile before submission', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.listScheduledTaskDefinitions.mockResolvedValue([
      { ...definition(), enabled: false },
      { ...definition(), id: '202', definitionCode: 'billing', definitionName: '调用回调', taskKind: 'HTTP_CALLBACK' }
    ]);
    renderPage();
    const create = screen.getByRole('button', { name: '新增计划' });
    await waitFor(() => expect(create).toBeEnabled());
    await user.click(create);
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('调用回调')).toBeInTheDocument();
    await user.type(within(dialog).getByRole('textbox', { name: '计划编码' }), 'billing');
    await user.type(within(dialog).getByRole('textbox', { name: '计划名称' }), '通知');
    await user.click(within(dialog).getByRole('button', { name: '保存计划' }));
    expect(await within(dialog).findByText('请选择 HTTP 端点')).toBeInTheDocument();
    expect(scheduledTaskApiMock.createScheduledTaskSchedule).not.toHaveBeenCalled();
  });

  it('keeps an existing plan editable when all task definitions are disabled', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.listScheduledTaskDefinitions.mockResolvedValue([{ ...definition(), enabled: false }]);
    renderPage();
    expect(await screen.findByText('暂无启用的任务模板，暂时无法新增计划。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增计划' })).toBeDisabled();
    await user.click(await screen.findByRole('button', { name: /编辑/ }));
    const dialog = await screen.findByRole('dialog', { name: '编辑运行计划' });
    expect(within(dialog).getByRole('combobox', { name: '任务模板' })).toBeDisabled();
    expect(within(dialog).getByRole('textbox', { name: '计划名称' })).toBeEnabled();
  });

  it('retries a failed schedule search and clears its no-match result', async () => {
    const user = userEvent.setup();
    renderPage();
    const list = screen.getByRole('region', { name: '运行计划' });
    await waitFor(() => expect(list).toHaveAttribute('aria-busy', 'false'));
    scheduledTaskApiMock.listScheduledTaskSchedules
      .mockRejectedValueOnce(new Error('unavailable'))
      .mockResolvedValueOnce(page([]));
    expect(screen.getByRole('tablist')).not.toContainElement(screen.getByRole('button', { name: '新增计划' }));
    await user.type(screen.getByRole('textbox', { name: '计划编码 / 名称' }), 'unknown-plan');
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    const error = await within(list).findByRole('alert');
    expect(error).toHaveTextContent('运行计划加载失败');
    await user.click(within(error).getByRole('button', { name: /重\s*试/ }));
    expect(await within(list).findByText('没有符合筛选条件的记录')).toBeInTheDocument();
    expect(scheduledTaskApiMock.listScheduledTaskSchedules).toHaveBeenLastCalledWith({
      pageNo: 1, pageSize: 20, keyword: 'unknown-plan'
    });

    await user.click(within(list).getByRole('button', { name: '清除筛选' }));
    await waitFor(() => expect(scheduledTaskApiMock.listScheduledTaskSchedules).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
    expect(screen.getByRole('textbox', { name: '计划编码 / 名称' })).toHaveValue('');
  });

  it('locks definition scope controls and close paths until save completes', async () => {
    const user = userEvent.setup();
    let finish!: (value: ReturnType<typeof definition>) => void;
    scheduledTaskApiMock.updateScheduledTaskDefinitionScope.mockImplementation(() => new Promise(resolve => { finish = resolve; }));
    renderPage();
    await user.click(await screen.findByRole('tab', { name: '任务模板' }));
    await user.click(await screen.findByRole('button', { name: '修改作用域' }));
    const dialog = await screen.findByRole('dialog', { name: '修改任务定义作用域' });
    const submit = within(dialog).getByRole('button', { name: '保 存' });
    fireEvent.click(submit);
    fireEvent.click(submit);
    await waitFor(() => expect(scheduledTaskApiMock.updateScheduledTaskDefinitionScope).toHaveBeenCalledOnce());
    expect(within(dialog).getByRole('combobox', { name: '定义作用域' })).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: /取.*消/ })).toBeDisabled();
    fireEvent.keyDown(dialog, { key: 'Escape', keyCode: 27 });
    fireEvent.click(dialog.parentElement!);
    expect(screen.getByRole('dialog', { name: '修改任务定义作用域' })).toBeInTheDocument();
    await act(async () => finish(definition()));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '修改任务定义作用域' })).not.toBeInTheDocument());
  });

  it('keeps failed definition scope edits visible and protects dirty cancellation', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.updateScheduledTaskDefinitionScope.mockRejectedValue(new Error('unavailable'));
    renderPage();
    await user.click(await screen.findByRole('tab', { name: '任务模板' }));
    await user.click(await screen.findByRole('button', { name: '修改作用域' }));
    const dialog = await screen.findByRole('dialog', { name: '修改任务定义作用域' });
    await user.click(within(dialog).getByRole('combobox', { name: '定义作用域' }));
    await user.click(await screen.findByText('当前 App（仅当前 App 可用）'));
    await user.click(within(dialog).getByRole('button', { name: '保 存' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('任务定义作用域更新失败');
    expect(within(dialog).getByText('当前 App（仅当前 App 可用）')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: /取.*消/ }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByRole('dialog', { name: '修改任务定义作用域' })).toBeInTheDocument();
  });

  it('disables JSON input, add and remove until the actual save settles', async () => {
    const user = userEvent.setup();
    let finish!: (value: ReturnType<typeof schedule>) => void;
    scheduledTaskApiMock.updateScheduledTaskSchedule.mockImplementation(() => new Promise(resolve => { finish = resolve; }));
    renderPage();
    await user.click(await screen.findByRole('button', { name: /编辑/ }));
    const dialog = await screen.findByRole('dialog', { name: '编辑运行计划' });
    await user.click(within(dialog).getByRole('button', { name: '保存计划' }));
    await waitFor(() => expect(scheduledTaskApiMock.updateScheduledTaskSchedule).toHaveBeenCalledOnce());
    expect(within(dialog).getByLabelText('执行参数值 1')).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: '新增执行参数' })).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: '删除执行参数 1' })).toBeDisabled();
    await act(async () => finish(schedule()));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '编辑运行计划' })).not.toBeInTheDocument());
  });

  it('protects JSON-only unfinished execution parameters on cancel', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: /编辑/ }));
    const dialog = await screen.findByRole('dialog', { name: '编辑运行计划' });
    await user.click(within(dialog).getByRole('button', { name: /新增执行参数/ }));
    await user.click(within(dialog).getByRole('button', { name: /取.*消/ }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByRole('dialog', { name: '编辑运行计划' })).toBeInTheDocument();
    expect(scheduledTaskApiMock.updateScheduledTaskSchedule).not.toHaveBeenCalled();
  });
  it('looks up trigger plans independently of schedule table filters and handles ID-only records', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.listScheduledTaskSchedules.mockResolvedValueOnce(page([]));
    scheduledTaskApiMock.listScheduledTaskTriggers.mockResolvedValue(page([{
      ...triggerRecord(), scheduleName: undefined, scheduleCode: undefined
    }]));
    renderPage();
    await user.click(await screen.getByRole('tab', { name: '触发记录' }));
    await user.click(await screen.findByRole('button', { name: '异步任务到期扫描' }));
    const detail = await screen.findByRole('dialog', { name: '运行计划详情' });
    expect(within(detail).getByText('async-job-due-job-scanner')).toBeInTheDocument();
    expect(within(detail).getAllByText('异步任务到期扫描')).toHaveLength(2);
    expect(scheduledTaskApiMock.listScheduledTaskSchedules).toHaveBeenCalledTimes(2);
  });

  it('shows execution result summary in trigger records', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('tab', { name: '触发记录' }));

    const row = await screen.findByRole('row', { name: /异步任务到期扫描/ });
    expect(within(row).getByText('平台执行')).toBeInTheDocument();
    expect(within(row).getByText('处理 3（执行 2 / 超时 1）')).toBeInTheDocument();
  });

  it('shows deletion-only retention results without a redaction metric', async () => {
    scheduledTaskApiMock.listScheduledTaskTriggers.mockResolvedValue(page([{
      ...triggerRecord(),
      resultSummary: { candidateCount: '12', deletedCount: '9', heldCount: '3' }
    }]));
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('tab', { name: '触发记录' }));

    const row = await screen.findByRole('row', { name: /异步任务到期扫描/ });
    expect(within(row).getByText('候选 12 / 删除 9 / 保留 3')).toBeInTheDocument();
    expect(within(row).queryByText(/脱敏|擦除/)).not.toBeInTheDocument();
  });

  it('shows platform schedule details when no source App exists', async () => {
    const user = userEvent.setup();
    renderPage();
    expect(await screen.findByText('平台执行')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '触发记录' }));
    await user.click(await screen.findByRole('button', { name: '异步任务到期扫描' }));

    const dialog = await screen.findByRole('dialog', { name: '运行计划详情' });
    expect(within(dialog).getByText('平台执行')).toBeInTheDocument();
  });

  it.each([
    ['FAILED', '手动触发失败', '回调响应超时'],
    ['SKIPPED', '已跳过本次触发', '已有运行中的任务'],
    ['RUNNING', '手动触发已提交', '']
  ])('shows the actual %s result before navigating to the matching trigger list', async (status, title, message) => {
    const user = userEvent.setup();
    scheduledTaskApiMock.triggerScheduledTaskSchedule.mockResolvedValueOnce({ ...triggerRecord(), status, message });
    renderPage();
    const row = await screen.findByRole('row', { name: /异步任务到期扫描/ });
    await user.click(within(row).getByRole('button', { name: /触发/ }));
    await user.click(await screen.findByRole('button', { name: '确认触发' }));
    const result = await screen.findByRole('region', { name: '手动触发结果' });
    expect(result).toHaveTextContent(title);
    expect(result).toHaveTextContent('触发记录 501');
    if (message) {
      expect(result).toHaveTextContent(message);
      expect(result).not.toHaveTextContent('手动触发已提交');
    }
    await user.click(within(result).getByRole('button', { name: '查看触发记录' }));
    await waitFor(() => expect(screen.getByRole('tab', { name: /触发记录$/ })).toHaveFocus());
    expect(scheduledTaskApiMock.listScheduledTaskTriggers).toHaveBeenLastCalledWith(expect.objectContaining({
      scheduleId: '101', pageNo: 1, status: undefined
    }));
  });

  it('edits and triggers a platform schedule without source App or execution scope inputs', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.updateScheduledTaskSchedule.mockImplementation(async (_id, payload) => {
      const updated = { ...schedule(), ...payload };
      scheduledTaskApiMock.listScheduledTaskSchedules.mockResolvedValue(page([updated]));
      return updated;
    });
    scheduledTaskApiMock.triggerScheduledTaskSchedule.mockResolvedValue(triggerRecord());
    renderPage();
    await user.click(await screen.findByRole('button', { name: /编辑/ }));
    const dialog = await screen.findByRole('dialog', { name: '编辑运行计划' });
    expect(within(dialog).getByText('平台执行')).toBeInTheDocument();
    await user.clear(within(dialog).getByRole('textbox', { name: '计划名称' }));
    await user.type(within(dialog).getByRole('textbox', { name: '计划名称' }), '更新后的扫描计划');
    await user.click(within(dialog).getByRole('button', { name: '保存计划' }));

    const row = await screen.findByRole('row', { name: /更新后的扫描计划/ });
    expect(within(row).getByText('平台执行')).toBeInTheDocument();
    const [, payload] = scheduledTaskApiMock.updateScheduledTaskSchedule.mock.calls[0];
    expect(payload).not.toHaveProperty('executionScope');
    expect(payload).not.toHaveProperty('sourceAppId');
    await user.click(within(row).getByRole('button', { name: /触发/ }));
    await user.click(await screen.findByRole('button', { name: '确认触发' }));
    expect(await screen.findByText('手动触发已提交')).toBeInTheDocument();
    expect(scheduledTaskApiMock.triggerScheduledTaskSchedule).toHaveBeenCalledWith('101');
  });

  it('renders an App execution plan independently of the global definition scope', async () => {
    scheduledTaskApiMock.listScheduledTaskSchedules.mockResolvedValue(page([{
      ...schedule(), executionScope: 'APP', sourceAppId: '2'
    }]));
    renderPage();
    expect(await screen.findByText('应用执行')).toBeInTheDocument();
  });

  it('switches a global definition to the current App and renders the saved scope', async () => {
    const user = userEvent.setup();
    scheduledTaskApiMock.updateScheduledTaskDefinitionScope.mockImplementation(async () => {
      const changed = { ...definition(), metadataScope: 'APP', appId: '2', versionNo: '1' };
      scheduledTaskApiMock.listScheduledTaskDefinitions.mockResolvedValue([changed]);
      return changed;
    });
    renderPage();
    await user.click(await screen.findByRole('tab', { name: '任务模板' }));
    await user.click(await screen.findByRole('button', { name: '修改作用域' }));
    const dialog = await screen.findByRole('dialog', { name: '修改任务定义作用域' });
    await user.click(within(dialog).getByRole('combobox', { name: '定义作用域' }));
    await user.click(await screen.findByText('当前 App（仅当前 App 可用）'));
    await user.click(within(dialog).getByRole('button', { name: '保 存' }));

    expect(await screen.findByText('当前 App')).toBeInTheDocument();
    expect(scheduledTaskApiMock.updateScheduledTaskDefinitionScope).toHaveBeenCalledWith('201', 'APP', '0');
  });
});

function renderPage() {
  render(
    <AntdApp>
      <PlatformConsoleAuthProvider auth={auth}><ScheduledTasksPage /></PlatformConsoleAuthProvider>
    </AntdApp>
  );
}

function page<T>(items: T[]) {
  return {
    items,
    total: items.length,
    pageNo: 1,
    pageSize: 20,
    totalPages: items.length > 0 ? 1 : 0,
    hasNext: false
  };
}

function definition() {
  return {
    id: '201',
    metadataScope: 'GLOBAL',
    appId: null,
    versionNo: '0',
    definitionCode: 'async-job-due-job-scanner',
    definitionName: '异步任务到期扫描',
    taskKind: 'CODE',
    defaultExecutionMode: 'DIRECT',
    allowTenantSchedule: false,
    description: '扫描到期异步任务',
    enabled: true,
    updatedAt: '2026-09-03T08:00:00Z'
  };
}

function schedule() {
  return {
    id: '101',
    executionScope: 'PLATFORM',
    sourceAppId: null,
    definitionId: '201',
    definitionCode: 'async-job-due-job-scanner',
    definitionName: '异步任务到期扫描',
    scheduleCode: 'async-job-due-job-scanner',
    scheduleName: '异步任务到期扫描',
    schedulerType: 'SPRING',
    clusterPolicy: 'SINGLETON',
    executionMode: 'DIRECT',
    taskKind: 'CODE',
    triggerType: 'FIXED_DELAY',
    fixedDelaySeconds: 30,
    timezone: 'Asia/Hong_Kong',
    status: 'ENABLED',
    parameters: { maxJobsPerRun: 100 },
    nextTriggerAt: '2026-09-03T08:53:00Z',
    updatedAt: '2026-09-03T08:00:00Z'
  };
}

function triggerRecord() {
  return {
    id: '501',
    executionScope: 'PLATFORM',
    sourceAppId: null,
    scheduleId: '101',
    definitionId: '201',
    scheduleCode: 'async-job-due-job-scanner',
    scheduleName: '异步任务到期扫描',
    triggerType: 'FIXED_DELAY',
    status: 'SUCCEEDED',
    executionMode: 'DIRECT',
    nodeId: 'admin-node-1',
    fireInstanceKey: 'SINGLETON',
    startedAt: '2026-09-03T08:52:12Z',
    finishedAt: '2026-09-03T08:52:12Z',
    durationMs: 15,
    resultSummary: {
      processedJobs: 3,
      executedRunnableJobs: 2,
      timedOutWaitingInputJobs: 0,
      timedOutWaitingCallbackJobs: 0,
      timedOutRunningJobs: 1
    }
  };
}
