vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'request-fixture', me: { app: { appId: '2' }, tenant: { tenantId: '9' }, principal: { principalId: '1' } }, permissionsSet: new Set<string>(), rolesSet: new Set(['SUPER_ADMIN']), isAuthenticated: true, isInitializing: false, isSwitchingTenant: false }) }));
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const apiMocks = vi.hoisted(() => ({
  acceptFileParseCandidate: vi.fn(),
  acceptFileParseCandidateItem: vi.fn(),
  cancelFileParseRequest: vi.fn(),
  confirmFileParseCheckpoint: vi.fn(),
  createFileParseArtifactPreviewUrl: vi.fn(),
  getFileParseCandidate: vi.fn(),
  getFileParseCandidateItem: vi.fn(),
  getFileParseCheckpoint: vi.fn(),
  getFileParseRequest: vi.fn(),
  listFileParseCandidateItems: vi.fn(),
  listFileParseProfiles: vi.fn(),
  listFileParseRequests: vi.fn(),
  rejectFileParseCandidate: vi.fn(),
  rejectFileParseCandidateItem: vi.fn(),
  rejectFileParseCheckpoint: vi.fn(),
  retryFileParseRequest: vi.fn(),
  retryFileParseStage: vi.fn()
}));

vi.mock('../../shared/api/fileParsingApi', () => apiMocks);
vi.mock('../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));
vi.mock('../../features/permissions/usePermission', () => ({
  usePermissionRequirement: () => true
}));

import { FileParsingRequestsPage } from './FileParsingRequestsPage';

describe('FileParsingRequestsPage', () => {
  beforeEach(() => {
    Object.values(apiMocks).forEach(mock => mock.mockReset());
    apiMocks.listFileParseProfiles.mockResolvedValue([profile()]);
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([requestRecord()]));
    apiMocks.getFileParseRequest.mockResolvedValue(requestRecord());
    apiMocks.getFileParseCheckpoint.mockResolvedValue(checkpoint());
    apiMocks.createFileParseArtifactPreviewUrl.mockResolvedValue({ requestId: '10', artifactId: '601', fileCode: 'page-1',
      url: 'https://files.example.test/page-1.png', filename: 'page-1.png', contentType: 'image/png', expiresAt: new Date(Date.now() + 3_600_000).toISOString() });
    apiMocks.listFileParseCandidateItems.mockResolvedValue([candidateItem()]);
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('retries profile loading before requesting rows when the initial catalog failed', async () => {
    apiMocks.listFileParseProfiles.mockRejectedValueOnce(new Error('配置暂时不可用'));
    renderPage();
    await screen.findByText('配置暂时不可用');
    expect(apiMocks.listFileParseRequests).not.toHaveBeenCalled();
    await userEvent.click(requestList().getByRole('button', { name: /重\s*试/ }));
    expect(apiMocks.listFileParseProfiles).toHaveBeenCalledTimes(2);
    await findRequestRow(/GENERIC_DOC.*doc-100/);
    expect(apiMocks.listFileParseRequests).toHaveBeenCalledOnce();
  });

  it('confirms cancellation and reconciles the list and open detail together', async () => {
    const running = { ...requestRecord(), status: 'PROCESSING', cancelEligible: true, retryEligible: false, versionNo: '8' };
    const cancelled = { ...running, status: 'CANCELLED', cancelEligible: false, versionNo: '9' };
    apiMocks.listFileParseRequests.mockResolvedValueOnce(pageResponse([running])).mockResolvedValue(pageResponse([cancelled]));
    apiMocks.getFileParseRequest.mockResolvedValueOnce(running).mockResolvedValue(cancelled);
    apiMocks.cancelFileParseRequest.mockResolvedValue(cancelled);
    renderPage();
    await userEvent.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await userEvent.click(detail.getByRole('button', { name: /取\s*消/ }));
    expect(apiMocks.cancelFileParseRequest).not.toHaveBeenCalled();
    await userEvent.click(await screen.findByRole('button', { name: '确认取消' }));
    await waitFor(() => expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(2));
    expect(detail.getByText('已取消')).toBeVisible();
    expect(detail.queryByRole('button', { name: /取\s*消/ })).not.toBeInTheDocument();
    expect(requestList().getByText('已取消')).toBeVisible();
  });

  it('retains a retry receipt when its detail refresh fails and blocks stale actions until refreshed', async () => {
    const failed = { ...requestRecord(), status: 'FAILED', retryEligible: true, versionNo: '8' };
    const created = { ...failed, status: 'CREATED', retryEligible: false, cancelEligible: true, versionNo: '9' };
    apiMocks.listFileParseRequests.mockResolvedValueOnce(pageResponse([failed])).mockResolvedValue(pageResponse([created]));
    apiMocks.getFileParseRequest.mockResolvedValueOnce(failed).mockRejectedValueOnce(new Error('network')).mockResolvedValue(created);
    apiMocks.retryFileParseRequest.mockResolvedValue(created);
    renderPage();
    await userEvent.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await userEvent.click(detail.getByRole('button', { name: /重\s*试$/ }));
    expect(await detail.findByText(/详情刷新失败/)).toBeVisible();
    expect(detail.getByText('已创建')).toBeVisible();
    expect(detail.queryByRole('button', { name: /重\s*试$/ })).not.toBeInTheDocument();
    expect(detail.getByRole('button', { name: /取\s*消/ })).toBeDisabled();
    await userEvent.click(detail.getByRole('button', { name: /刷新/ }));
    await waitFor(() => expect(detail.getByRole('button', { name: /取\s*消/ })).toBeEnabled());
    expect(apiMocks.retryFileParseRequest).toHaveBeenCalledOnce();
  });

  it('refuses a retry receipt for another asynchronous job even when the task id matches', async () => {
    const user = userEvent.setup();
    apiMocks.retryFileParseRequest.mockResolvedValueOnce({
      ...requestRecord(), status: 'CREATED', asyncJobId: '9002', retryEligible: false
    });
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await user.click(detail.getByRole('button', { name: /重\s*试$/ }));
    expect(await detail.findByText(/任务响应不一致/)).toBeVisible();
    expect(detail.getByRole('button', { name: /重\s*试$/ })).toBeDisabled();
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('已提交重试')).not.toBeInTheDocument();
  });

  it('does not close the cancellation confirmation on a receipt for another job', async () => {
    const user = userEvent.setup();
    const current = { ...requestRecord(), status: 'PROCESSING', cancelEligible: true, retryEligible: false };
    apiMocks.getFileParseRequest.mockResolvedValue(current);
    apiMocks.cancelFileParseRequest.mockResolvedValueOnce({
      ...current, asyncJobId: '9002', status: 'CANCELLED', cancelEligible: false
    });
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await user.click(detail.getByRole('button', { name: /取\s*消/ }));
    const confirm = await screen.findByRole('dialog', { name: /确认取消解析任务/ });
    await user.click(within(confirm).getByRole('button', { name: '确认取消' }));
    expect(await within(confirm).findByText(/取消结果未确认/)).toBeVisible();
    expect(within(confirm).getByRole('button', { name: '确认取消' })).toBeDisabled();
    await user.click(within(confirm).getByRole('button', { name: '保留任务' }));
    expect(detail.getByRole('button', { name: /取\s*消/ })).toBeDisabled();
    expect(detail.queryByText('已取消')).not.toBeInTheDocument();
    expect(apiMocks.cancelFileParseRequest).toHaveBeenCalledTimes(1);
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(1);
  });

  it('reports an unsuccessful retry in the open task and clears it only on a fresh detail', async () => {
    const user = userEvent.setup();
    apiMocks.retryFileParseRequest.mockRejectedValueOnce(new Error('重试请求中断'));
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await user.click(detail.getByRole('button', { name: /重\s*试$/ }));
    expect(await detail.findByText(/重试请求中断/)).toBeVisible();
    expect(screen.queryByText('已提交重试')).not.toBeInTheDocument();
    expect(apiMocks.retryFileParseRequest).toHaveBeenCalledTimes(1);
    await user.click(detail.getByRole('button', { name: /刷新/ }));
    await waitFor(() => expect(detail.queryByText(/重试请求中断/)).not.toBeInTheDocument());
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(2);
    expect(apiMocks.retryFileParseRequest).toHaveBeenCalledTimes(1);
  });

  it.each([
    { requestId: '11' }, { stageCode: 'CLEAN' }, { asyncJobId: '9002' }, { accepted: false }
  ])('does not announce success for an unrelated or rejected stage receipt (%j)', async different => {
    apiMocks.retryFileParseStage.mockResolvedValueOnce({
      requestId: '10', stageCode: 'EXTRACT', asyncJobId: '9001', accepted: true, ...different
    });
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await user.click(detail.getByRole('tab', { name: '执行与恢复' }));
    await user.click(detail.getByRole('button', { name: '重试阶段' }));
    expect(await detail.findByText(/阶段重试未获确认/)).toBeVisible();
    expect(screen.queryByText('已提交阶段重试')).not.toBeInTheDocument();
    expect(apiMocks.retryFileParseStage).toHaveBeenCalledTimes(1);
    expect(apiMocks.retryFileParseStage).toHaveBeenCalledWith('10', 'EXTRACT');
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(1);
    await user.click(detail.getByRole('button', { name: /刷新/ }));
    await waitFor(() => expect(detail.queryByText(/阶段重试未获确认/)).not.toBeInTheDocument());
    expect(apiMocks.retryFileParseStage).toHaveBeenCalledTimes(1);
  });

  it('only accepts the matching stage receipt and refreshes without repeating the write', async () => {
    const user = userEvent.setup();
    apiMocks.retryFileParseStage.mockResolvedValueOnce({
      requestId: '10', stageCode: 'EXTRACT', asyncJobId: '9001', accepted: true
    });
    apiMocks.getFileParseRequest.mockResolvedValueOnce(requestRecord()).mockResolvedValue({
      ...requestRecord(), status: 'PROCESSING', versionNo: '4', retryEligible: false
    });
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    await user.click(detail.getByRole('tab', { name: '执行与恢复' }));
    await user.click(detail.getByRole('button', { name: '重试阶段' }));
    expect(await screen.findByText('已提交阶段重试')).toBeVisible();
    await waitFor(() => expect(detail.queryByRole('button', { name: '重试阶段' })).not.toBeInTheDocument());
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledTimes(2);
    expect(apiMocks.retryFileParseStage).toHaveBeenCalledTimes(1);
  });

  it('retains the newest known detail while an older refresh cannot authorize another retry', async () => {
    const current = { ...requestRecord(), status: 'FAILED', versionNo: '9007199254740993' };
    const older = { ...requestRecord(), status: 'CREATED', versionNo: '9007199254740992' };
    let resolve!: (value: typeof older) => void;
    apiMocks.getFileParseRequest.mockResolvedValueOnce(current)
      .mockImplementationOnce(() => new Promise(done => { resolve = done; }))
      .mockResolvedValue(current);
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    const refresh = detail.getByRole('button', { name: /刷新/ });
    await user.click(refresh);
    expect(detail.getByRole('button', { name: /重\s*试$/ })).toBeDisabled();
    await act(async () => resolve(older));
    expect(detail.queryByText('已创建')).not.toBeInTheDocument();
    expect(await detail.findByText(/状态待核实/)).toBeVisible();
    expect(detail.getByRole('button', { name: /重\s*试$/ })).toBeDisabled();
    await user.click(refresh);
    await waitFor(() => expect(detail.getByRole('button', { name: /重\s*试$/ })).toBeEnabled());
    expect(detail.queryByText(/状态待核实/)).not.toBeInTheDocument();
    expect(apiMocks.retryFileParseRequest).not.toHaveBeenCalled();
  });

  it('renders request detail with a visible return action and profile dropdown filter', async () => {
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByRole('combobox', { name: /Profile/i })).toBeInTheDocument();
    const row = await findRequestRow(/GENERIC_DOC.*doc-100/);
    await user.click(within(row).getByRole('button', { name: /详情/ }));

    expect(await screen.findByRole('button', { name: /返回列表/ })).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '执行与恢复' }));
    expect(screen.getByText('阶段时间线')).toBeInTheDocument();
    expect(screen.getByText('耗时分析')).toBeInTheDocument();
    expect(screen.getByText('解析链路耗时')).toBeInTheDocument();
    expect(screen.getByText('阶段累计耗时')).toBeInTheDocument();
    expect(screen.getAllByText('50 秒').length).toBeGreaterThan(0);
    await user.click(screen.getByRole('tab', { name: '技术证据' }));
    expect(screen.getByText('工件与文件')).toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: '结果与审核' }));
    expect(screen.getAllByText('候选项').length).toBeGreaterThan(0);
    expect(screen.getByRole('columnheader', { name: '问题编码' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: '问题说明' })).toBeInTheDocument();
    expect(screen.getAllByText('LOW_CONFIDENCE').length).toBeGreaterThan(0);
    expect(screen.getByText('置信度低')).toBeInTheDocument();
    expect(apiMocks.getFileParseRequest).toHaveBeenCalledWith('10');
  });

  it('counts persisted input issues before a failed request has an aggregate result', async () => {
    apiMocks.getFileParseRequest.mockResolvedValue({ ...requestRecord(), status: 'FAILED', qualityScore: undefined, issueCount: undefined, blockingIssueCount: 0, warningIssueCount: 0 });
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const dialog = await screen.findByRole('dialog', { name: '文件解析任务：10' });
    expect(within(dialog).getByText('— / 1 个问题')).toBeInTheDocument();
    expect(within(dialog).queryByText('— / 0 个问题')).not.toBeInTheDocument();
  });

  it('passes the actual request identity from detail to its derived artifact preview', async () => {
    const detail = requestRecord();
    detail.artifacts = [{ ...detail.artifacts[0]!, artifactRole: 'PREPROCESS_PAGE', fileCode: 'page-1', contentType: 'image/png', pageLabel: '预处理页' }];
    apiMocks.getFileParseRequest.mockResolvedValue(detail);
    const user = userEvent.setup(); renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    await user.click(await screen.findByRole('tab', { name: '技术证据' }));
    expect(apiMocks.createFileParseArtifactPreviewUrl).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '打开 预处理页 预览' }));
    expect(await screen.findByRole('img', { name: /^预处理页$/ })).toHaveAttribute('src', 'https://files.example.test/page-1.png');
    expect(apiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledWith('10', '601', expect.any(AbortSignal));
  });

  it('synchronizes an existing list row from newer opened and refreshed details without another list request', async () => {
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([{ ...requestRecord(), status: 'CREATED', versionNo: '9' }]));
    apiMocks.getFileParseRequest.mockResolvedValueOnce({ ...requestRecord(), status: 'FAILED', versionNo: '10' })
      .mockResolvedValueOnce({ ...requestRecord(), status: 'ACCEPTED', versionNo: '11' });
    const user = userEvent.setup(); renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const dialog = await screen.findByRole('dialog', { name: '文件解析任务：10' });
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByText('失败')).toBeVisible();
    await user.click(within(dialog).getByRole('button', { name: /刷新/ }));
    await waitFor(() => expect(within(dialog).getByText('已接受')).toBeVisible());
    await user.click(within(dialog).getByRole('button', { name: '返回列表' }));
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByText('已接受')).toBeVisible();
    expect(apiMocks.listFileParseRequests).toHaveBeenCalledTimes(1);
  });

  it('keeps a newer list row when a current detail has an older Long version beyond JavaScript precision', async () => {
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([{ ...requestRecord(), status: 'ACCEPTED', versionNo: '9007199254740993' }]));
    apiMocks.getFileParseRequest.mockResolvedValue({ ...requestRecord(), status: 'FAILED', versionNo: '9007199254740992' });
    const user = userEvent.setup(); renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const detail = within(await screen.findByRole('dialog', { name: '文件解析任务：10' }));
    expect(detail.getByRole('button', { name: /重\s*试$/ })).toBeDisabled();
    expect(detail.getByText(/状态待核实/)).toBeVisible();
    await user.click(within(await screen.findByRole('dialog', { name: '文件解析任务：10' })).getByRole('button', { name: '返回列表' }));
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByText('已接受')).toBeVisible();
  });

  it('does not let a pending older list snapshot overwrite a newer detail row', async () => {
    let finishList!: (page: unknown) => void;
    let finishDetail!: (request: unknown) => void;
    const old = { ...requestRecord(), status: 'CREATED' as const, versionNo: '9' };
    apiMocks.listFileParseRequests.mockResolvedValueOnce(pageResponse([old]))
      .mockImplementationOnce(() => new Promise(resolve => { finishList = resolve; }));
    apiMocks.getFileParseRequest.mockImplementationOnce(() => new Promise(resolve => { finishDetail = resolve; }));
    const user = userEvent.setup(); renderPage();
    await findRequestRow(/GENERIC_DOC.*doc-100/);
    await user.click(within(screen.getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByRole('button', { name: /详情/ }));
    await user.click(screen.getByRole('button', { name: /刷新/ }));
    await act(async () => finishDetail({ ...requestRecord(), status: 'FAILED', versionNo: '10' }));
    await screen.findByRole('dialog', { name: '文件解析任务：10' });
    await act(async () => finishList(pageResponse([old])));
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByText('失败')).toBeVisible();
  });

  it('does not update the previous row when a superseded detail arrives late', async () => {
    let finishOlder!: (request: unknown) => void;
    const old = { ...requestRecord(), status: 'CREATED' as const, versionNo: '9' };
    const other = { ...old, id: '20', requestId: '20', bizId: 'doc-new' };
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([old, other]));
    apiMocks.getFileParseRequest.mockImplementationOnce(() => new Promise(resolve => { finishOlder = resolve; }))
      .mockResolvedValueOnce({ ...other, status: 'ACCEPTED', versionNo: '10' });
    const user = userEvent.setup(); renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    await user.click(within(screen.getByRole('row', { name: /GENERIC_DOC.*doc-new/ })).getByRole('button', { name: /详情/ }));
    await screen.findByRole('dialog', { name: '文件解析任务：20' });
    await act(async () => finishOlder({ ...old, status: 'FAILED', versionNo: '11' }));
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-100/ })).getByText('已创建')).toBeVisible();
    expect(within(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-new/ })).getByText('已接受')).toBeVisible();
    expect(screen.queryByRole('dialog', { name: '文件解析任务：10' })).not.toBeInTheDocument();
  });

  it('does not insert an older detail into a different filtered page', async () => {
    let finishDetail!: (request: unknown) => void;
    const other = { ...requestRecord(), id: '20', requestId: '20', bizId: 'doc-new' };
    apiMocks.listFileParseRequests.mockResolvedValueOnce(pageResponse([requestRecord()])).mockResolvedValueOnce(pageResponse([other]));
    apiMocks.getFileParseRequest.mockImplementationOnce(() => new Promise(resolve => { finishDetail = resolve; }));
    const user = userEvent.setup(); renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    await user.type(screen.getByRole('textbox', { name: '关键字' }), 'doc-new');
    await user.click(screen.getByRole('button', { name: /查询/ }));
    await findRequestRow(/GENERIC_DOC.*doc-new/);
    await act(async () => finishDetail({ ...requestRecord(), status: 'FAILED', versionNo: '10' }));
    expect(requestList().queryByRole('row', { name: /GENERIC_DOC.*doc-100/ })).not.toBeInTheDocument();
    expect(requestList().getByRole('row', { name: /GENERIC_DOC.*doc-new/ })).toBeVisible();
    expect(apiMocks.listFileParseRequests).toHaveBeenCalledTimes(2);
  });

  it('separates review from execution and technical evidence while retaining checkpoint input', async () => {
    const user=userEvent.setup();renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button',{name:/详情/}));
    expect(await screen.findByRole('tab',{name:'结果与审核'})).toHaveAttribute('aria-selected','true');
    expect(screen.queryByText('阶段时间线')).not.toBeInTheDocument();
    const comment=await screen.findByPlaceholderText('确认备注');await user.type(comment,'keep review note');
    await user.click(screen.getByRole('tab',{name:'执行与恢复'}));expect(await screen.findByText('阶段时间线')).toBeVisible();
    await user.click(screen.getByRole('tab',{name:'技术证据'}));expect(await screen.findByText('工件与文件')).toBeVisible();
    await user.click(screen.getByRole('tab',{name:'结果与审核'}));expect(comment).toHaveValue('keep review note');
  });
  it('keeps edited checkpoint notes until the reviewer confirms leaving and clears the guard if restored', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    const notes = await screen.findByPlaceholderText('确认备注');
    await user.type(notes, '核对分组');
    await user.click(screen.getByRole('button', { name: '返回列表' }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(notes).toHaveValue('核对分组');
    await user.clear(notes);
    await user.click(screen.getByRole('button', { name: '返回列表' }));
    await waitFor(() => expect(notes).not.toBeInTheDocument());
    expect(screen.queryByRole('button', { name: '放弃修改' })).not.toBeInTheDocument();
  });

  it('blocks closing and conflicting navigation during a checkpoint submission and retains failed input', async () => {
    let reject!:(reason:Error)=>void;apiMocks.confirmFileParseCheckpoint.mockReturnValueOnce(new Promise((_resolve,fail)=>{reject=fail;}));
    const user=userEvent.setup();renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button',{name:/详情/}));
    const comment=await screen.findByPlaceholderText('确认备注');await user.type(comment,'retain after failure');
    await user.click(screen.getByRole('button',{name:'确认 checkpoint'}));
    expect(screen.getByRole('button',{name:'返回列表'})).toBeDisabled();expect(screen.getByRole('tab',{name:'执行与恢复'})).toHaveAttribute('aria-disabled','true');
    await act(async()=>reject(new Error('checkpoint write failed')));expect(await screen.findByText('checkpoint write failed')).toBeVisible();expect(comment).toHaveValue('retain after failure');
  });

  it('reports a failed list refresh without announcing success', async () => {
    renderPage();
    await findRequestRow(/GENERIC_DOC.*doc-100/);
    apiMocks.listFileParseRequests.mockRejectedValueOnce(new Error('任务刷新不可用'));
    await userEvent.click(screen.getByRole('button', { name: /刷新/ }));
    expect(await screen.findByText('任务刷新不可用')).toBeInTheDocument();
    expect(screen.queryByText('已刷新')).not.toBeInTheDocument();
  });

  it('keeps the latest opened request when an older detail arrives late', async () => {
    let finish!: (request: unknown) => void;
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([requestRecord(), { ...requestRecord(), id: '20', requestId: '20', bizId: 'doc-new' }]));
    apiMocks.getFileParseRequest.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; })).mockResolvedValueOnce({ ...requestRecord(), id: '20', requestId: '20', bizId: 'doc-new' });
    const user = userEvent.setup();
    renderPage();
    const first = await findRequestRow(/GENERIC_DOC.*doc-100/);
    await user.click(within(first).getByRole('button', { name: /详情/ }));
    const second = screen.getByRole('row', { name: /GENERIC_DOC.*doc-new/ });
    await user.click(within(second).getByRole('button', { name: /详情/ }));
    await screen.findByText('文件解析任务：20');
    await act(async () => finish(requestRecord()));
    expect(screen.getByText('文件解析任务：20')).toBeInTheDocument();
    expect(screen.queryByText('文件解析任务：10')).not.toBeInTheDocument();
  });

  it('clears a previous detail error only after the current detail successfully opens', async () => {
    let finish!: (request: unknown) => void;
    apiMocks.getFileParseRequest.mockRejectedValueOnce(new Error('详情暂时不可用'))
      .mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const user = userEvent.setup();
    renderPage();
    const row = await findRequestRow(/GENERIC_DOC.*doc-100/);
    await user.click(within(row).getByRole('button', { name: /详情/ }));
    expect(await screen.findByText('详情暂时不可用')).toBeVisible();
    await user.click(within(row).getByRole('button', { name: /详情/ }));
    expect(screen.getByText('详情暂时不可用')).toBeVisible();
    await act(async () => finish(requestRecord()));
    expect(await screen.findByRole('dialog', { name: '文件解析任务：10' })).toBeVisible();
    expect(screen.queryByText('详情暂时不可用')).not.toBeInTheDocument();
  });

  it('does not clear a newer detail error when an older success arrives late', async () => {
    let finish!: (request: unknown) => void;
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([requestRecord(), { ...requestRecord(), id: '20', requestId: '20', bizId: 'doc-new' }]));
    apiMocks.getFileParseRequest.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
      .mockRejectedValueOnce(new Error('较新详情加载失败'));
    const user = userEvent.setup();
    renderPage();
    await user.click(within(await findRequestRow(/GENERIC_DOC.*doc-100/)).getByRole('button', { name: /详情/ }));
    await user.click(within(screen.getByRole('row', { name: /GENERIC_DOC.*doc-new/ })).getByRole('button', { name: /详情/ }));
    expect(await screen.findByText('较新详情加载失败')).toBeVisible();
    await act(async () => finish(requestRecord()));
    expect(screen.getByText('较新详情加载失败')).toBeVisible();
    expect(screen.queryByRole('dialog', { name: '文件解析任务：10' })).not.toBeInTheDocument();
  });

  it('initializes filters from query parameters so debug submissions can open their parse flow', async () => {
    renderPage('/platform/file-parsing/requests?profileCode=generic-doc&keyword=9001');

    await screen.findByRole('combobox', { name: /Profile/i });
    expect(screen.getByDisplayValue('9001')).toBeInTheDocument();
    expect(apiMocks.listFileParseRequests).toHaveBeenCalledWith(expect.objectContaining({
      profileCode: 'generic-doc',
      keyword: '9001'
    }));
  });

  it('renders async checkpoint request statuses with explicit labels', async () => {
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([
      { ...requestRecord(), status: 'WAITING_CONFIRMATION' }
    ]));

    renderPage();

    expect(await screen.findByText('等待确认')).toBeInTheDocument();
  });

  it('does not impose banking columns on a profile without a display declaration', async () => {
    renderPage();
    await findRequestRow(/GENERIC_DOC.*doc-100/);
    expect(screen.queryByRole('columnheader', { name: '所属银行' })).not.toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: '账号' })).not.toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: '账期' })).not.toBeInTheDocument();
  });

  it('renders declared historical summary fields and switches columns with the submitted profile filter', async () => {
    const user = userEvent.setup();
    apiMocks.listFileParseProfiles.mockResolvedValue([
      { ...profile(), summaryColumns: [{ key: 'customLabel', title: 'Custom label', width: 180 }] },
      { ...profile(), id: 'p2', profileId: 'p2', profileCode: 'other-doc', displayName: 'Other document' }
    ]);
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([
      { ...requestRecord(), safeSummary: { customLabel: 'Historical value' } }
    ]));
    renderPage();
    expect(await screen.findByText('Historical value')).toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: /Profile/i }));
    await user.click(await screen.findByText('other-doc / Other document'));
    await user.click(screen.getByRole('button', { name: /查询/ }));
    expect(screen.queryByRole('columnheader', { name: 'Custom label' })).not.toBeInTheDocument();
    expect(apiMocks.listFileParseRequests).toHaveBeenLastCalledWith(expect.objectContaining({ profileCode: 'other-doc' }));
  });

  it('renders preparse summary fields in the request list while waiting for parsing confirmation', async () => {
    apiMocks.listFileParseProfiles.mockResolvedValue([{
      ...profile(),
      summaryColumns: [
        { key: 'companyName', title: '企业名称', width: 220 },
        { key: 'bankName', title: '所属银行', width: 140 },
        { key: 'periodCode', title: '账期', width: 140 },
        { key: 'preprocessedPageCount', title: '页数', width: 100 },
        { key: 'accountNo', title: '账号', width: 180 }
      ]
    }]);
    apiMocks.listFileParseRequests.mockResolvedValue(pageResponse([
      {
        ...requestRecord(),
        status: 'WAITING_CONFIRMATION',
        safeSummary: {
          preparseSummary: {
            companyName: '香港威衡电子有限公司',
            bankName: 'HSBC',
            periodCode: '2025-03',
            preprocessedPageCount: 3,
            accountNo: '454-874447-838'
          }
        }
      }
    ]));

    renderPage();

    expect(await screen.findByText('香港威衡电子有限公司')).toBeInTheDocument();
    expect(screen.getByText('HSBC')).toBeInTheDocument();
    expect(screen.getByText('2025-03')).toBeInTheDocument();
    expect(screen.getByText('3')).toBeInTheDocument();
    expect(screen.getByText('454-874447-838')).toBeInTheDocument();
  });
});

function requestList() {
  return within(screen.getByRole('region', { name: '解析任务列表' }));
}

function renderPage(route = '/platform/file-parsing/requests') {
  render(
    <MemoryRouter initialEntries={[route]}>
      <AntdApp>
        <FileParsingRequestsPage />
      </AntdApp>
    </MemoryRouter>
  );
}

function pageResponse(items: unknown[]) {
  return {
    items,
    total: items.length,
    pageNo: 1,
    pageSize: 20,
    totalPages: 1,
    hasNext: false
  };
}

function profile() {
  return {
    id: 'p1',
    profileId: 'p1',
    profileCode: 'generic-doc',
    displayName: 'Generic Document',
    businessHandlerCode: 'generic-file-parse',
    status: 'ACTIVE',
    rowVersionNo: '1'
  };
}

function requestRecord() {
  return {
    id: '10',
    requestId: '10',
    profileCode: 'generic-doc',
    bizType: 'GENERIC_DOC',
    bizId: 'doc-100',
    inputFileCode: 'file-1',
    status: 'CANDIDATE_READY',
    inputItemCount: 1,
    artifactCount: 1,
    groupCount: 1,
    candidateItemCount: 1,
    blockingIssueCount: 1,
    warningIssueCount: 0,
    qualityScore: 0.95,
    issueCount: 1,
    safeSummary: { documentType: 'generic' },
    artifacts: [{
      artifactId: '601',
      inputItemId: '401',
      stageReceiptId: '501',
      artifactRole: 'PREPROCESS_PAGE',
      fileCode: 'page-1',
      contentType: 'image/png',
      sizeBytes: 2048,
      checksumSha256: 'sha256-1',
      pageIndex: 1,
      pageLabel: 'page 1',
      width: 1200,
      height: 1600,
      groupable: true,
      restricted: false,
      safeSummary: { page: 1 },
      createdAt: '2026-09-01T10:00:00Z'
    }],
    groups: [{
      groupId: '701',
      groupCode: 'group-1',
      groupType: 'GENERIC',
      groupOrder: 1,
      state: 'CONFIRMED',
      confidence: 0.92,
      safeSummary: { pageCount: 1, artifactIds: ['601'] },
      createdAt: '2026-09-01T10:00:00Z',
      updatedAt: '2026-09-01T10:01:00Z'
    }],
    issues: [{
      issueId: '801',
      stageReceiptId: '501',
      groupId: '701',
      candidateItemId: undefined,
      artifactId: '601',
      issueCode: 'LOW_CONFIDENCE',
      severity: 'WARNING',
      blocking: true,
      retryable: true,
      safeMessage: 'quality score below threshold',
      raisedAt: '2026-09-01T10:00:00Z'
    }],
    stageTimeline: [{
      receiptId: '501',
      stageCode: 'EXTRACT',
      stageOrder: 3,
      processorCode: 'builtin.document-multimodal-ai-extract-v1',
      processorVersion: '1',
      stageAttempt: 1,
      jobAttempt: 1,
      executionTarget: 'SANDBOX',
      invocationCode: 'stage.extract',
      status: 'FAILED',
      errorCode: 'LOW_CONFIDENCE',
      retryable: true,
      callbackDeadline: undefined,
      createdAt: '2026-09-01T10:00:00Z',
      dispatchedAt: '2026-09-01T10:00:10Z',
      completedAt: '2026-09-01T10:00:50Z',
      safeMetrics: { durationMillis: 40 },
      durationMs: 50000
    }],
    timingAnalysis: {
      calculatedAt: '2026-09-01T10:02:00Z',
      parseElapsedMs: 60000,
      lifecycleElapsedMs: 120000,
      stageElapsedMs: 50000,
      interStageWaitMs: 10000,
      slowestStageCode: 'EXTRACT',
      slowestStageElapsedMs: 50000,
      stages: [{ stageCode: 'EXTRACT', attemptCount: 1, elapsedMs: 50000, latestStatus: 'FAILED' }]
    },
    activeCheckpointId: '8401',
    retryEligible: true,
    cancelEligible: false,
    asyncJobId: '9001',
    createdAt: '2026-09-01T10:00:00Z',
    candidateReadyAt: '2026-09-01T10:01:00Z',
    terminalAt: undefined,
    versionNo: '3'
  };
}

function checkpoint() {
  return {
    checkpointId: '8401',
    requestId: '10',
    asyncJobId: '9001',
    stageCode: 'PREPROCESS',
    stageOrder: 2,
    stageAttempt: 1,
    checkpointType: 'GROUP_CONFIRMATION',
    state: 'OPEN',
    safeSummary: { groupCount: 1 },
    versionNo: '3',
    deadlineAt: '2026-09-01T10:30:00Z',
    createdAt: '2026-09-01T10:00:00Z'
  };
}

function candidateItem() {
  return {
    candidateItemId: '1000',
    requestId: '10',
    groupId: '701',
    itemCode: 'item-1',
    schemaVersion: 'generic.v1',
    state: 'READY',
    candidateDigest: 'digest-item-1',
    qualityScore: 0.94,
    issueCount: 0,
    blockingIssueCount: 0,
    safeSummary: { documentType: 'generic' },
    versionNo: '5',
    createdAt: '2026-09-01T10:00:00Z',
    updatedAt: '2026-09-01T10:00:00Z'
  };
}

function findRequestRow(name: RegExp) {
  return screen.findByRole('row', { name }, { timeout: 10_000 });
}
