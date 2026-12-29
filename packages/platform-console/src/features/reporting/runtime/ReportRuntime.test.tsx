import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { ReportExportView, ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import type { ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import { reportingApi } from '../../../shared/api/reportingApi';
import { ApiError } from '../../../shared/api/httpClient';
import * as fileApi from '../../../shared/api/fileApi';
import { ReportRuntime } from './ReportRuntime';
import type { ReportRuntimeGateway, ReportRuntimeSnapshot } from './ReportRuntimeGateway';

afterEach(() => { cleanup(); vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

export function runtimeSnapshot(id = '401'): ReportSnapshotView {
  return { id, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-09-05T00:00:00Z', cellValues: {}, regionResults: {}, slotResults: {},
    manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'd', compiledPlanDigest: 'p', compilerVersion: '1', executedAt: '2026-09-05T00:00:00Z', zoneId: 'UTC', locale: 'en', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '1' } };
}
function version(): ReportVersionDetail {
  return { id: '201', reportDefinitionId: '101', revisionNo: 1, status: 'PUBLISHED', definitionContentDigest: 'd', validation: null, versionNo: '1', createdAt: '', updatedAt: '',
    definition: { schemaVersion: 1, title: 'Report', parameters: [{ parameterKey: 'order', valueType: 'TEXT', required: false }], datasets: [], workbook: { sheets: [] }, resultSlots: [], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'UTC', locale: 'en' } };
}
function gateway(): ReportRuntimeGateway {
  return { getPublishedByCode: vi.fn().mockResolvedValue(version()), getVersion: vi.fn().mockResolvedValue(version()), getSnapshot: vi.fn().mockResolvedValue(runtimeSnapshot()),
    getSnapshotSlot: vi.fn(), getSnapshotRegion: vi.fn(), submitExecution: vi.fn(), getExecution: vi.fn(), cancelExecution: vi.fn(),
    createSnapshotExport: vi.fn().mockResolvedValue(exportResult()), getSnapshotExport: vi.fn(), downloadExport: vi.fn().mockResolvedValue(undefined) };
}
describe('ReportRuntime embedding', () => {
  it.each([true, false])('labels unavailable standalone results without a second embedded title (embedded=%s)', async embedded => {
    const api = gateway();
    vi.mocked(api.getSnapshot).mockRejectedValueOnce(new Error('暂不可用'));
    render(<ReportRuntime snapshotId="401" gateway={api} workbookOptions={embedded ? { mode: 'EMBEDDED' } : undefined} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('暂不可用');
    expect(screen.queryAllByRole('heading', { level: 1 })).toHaveLength(embedded ? 0 : 1);
    if (!embedded) expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('报表结果');
    fireEvent.click(screen.getByRole('button', { name: '重试加载' }));
    await waitFor(() => expect(api.getSnapshot).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.queryByText('暂不可用')).not.toBeInTheDocument());
    expect(screen.queryByRole('heading', { level: 1, name: '报表结果' })).not.toBeInTheDocument();
  });

  it('retains the report title when runtime parameters cannot be loaded', async () => {
    const api = gateway();
    vi.mocked(api.getPublishedByCode!).mockRejectedValue(new Error('暂不可用'));
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('暂不可用');
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent('报表查看');
    expect(api.submitExecution).not.toHaveBeenCalled();
  });

  it('keeps a polled execution and its result when the snapshot arrives in a later network turn', async () => {
    const api = gateway();
    const onExecutionChange = vi.fn();
    const onSnapshotAvailable = vi.fn();
    let finishSnapshot!: (value: ReportRuntimeSnapshot) => void;
    vi.mocked(api.submitExecution!).mockResolvedValue({ ...execution(), status: 'QUEUED', snapshotId: null, snapshotAvailable: false });
    vi.mocked(api.getExecution!).mockResolvedValue(execution());
    vi.mocked(api.getSnapshot).mockImplementation(() => new Promise<ReportRuntimeSnapshot>((resolve) => { finishSnapshot = resolve; }));
    render(<ReportRuntime reportCode="summary" gateway={api} onExecutionChange={onExecutionChange} onSnapshotAvailable={onSnapshotAvailable} />);
    const runButton = await screen.findByRole('button', { name: '运行报表' });
    vi.useFakeTimers();
    fireEvent.click(runButton);
    await act(async () => {});
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(api.getSnapshot).toHaveBeenCalledWith('401');
    expect(screen.getByRole('button', { name: '运行报表' })).toBe(runButton);
    expect(onExecutionChange).toHaveBeenLastCalledWith(expect.objectContaining({ id: '301', status: 'SUCCEEDED' }));

    await act(async () => { await vi.advanceTimersByTimeAsync(45); });
    await act(async () => { finishSnapshot({ ...runtimeSnapshot(), workbookProjection: version().definition }); });
    await act(async () => { await vi.advanceTimersByTimeAsync(45); });

    expect(screen.getByText('401')).toBeInTheDocument();
    expect(screen.getByText('执行成功')).toBeInTheDocument();
    expect(onSnapshotAvailable).toHaveBeenCalledOnce();
    expect(onExecutionChange).toHaveBeenLastCalledWith(expect.objectContaining({ id: '301', status: 'SUCCEEDED' }));
  });

  it('loads a tenant-selected sealed definition and submits without a client-selected version', async () => {
    const api = gateway();
    Object.assign(api, { getRuntimeDefinitionByCode: vi.fn().mockResolvedValue({ version: { ...version(), status: 'SEALED' }, managed: true }) });
    vi.mocked(api.submitExecution!).mockResolvedValue(execution());
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    fireEvent.click(await screen.findByRole('button', { name: '运行报表' }));
    await screen.findByText('401');
    expect(screen.getByText('版本 1（ID 201）')).toBeInTheDocument();
    expect(api.getPublishedByCode).not.toHaveBeenCalled();
    expect(vi.mocked(api.submitExecution!).mock.calls[0][1]).not.toHaveProperty('reportVersionId');
  });

  it.each([false, true])('runs with server version selection and opens the accepted snapshot when managed=%s', async (managed) => {
    const api = gateway();
    Object.assign(api, { getRuntimeDefinitionByCode: vi.fn().mockResolvedValue({ version: version(), managed }) });
    vi.mocked(api.submitExecution!).mockResolvedValue({ ...execution(), reportVersionId: '202' });
    vi.mocked(api.getSnapshot).mockResolvedValue({ ...runtimeSnapshot(), reportVersionId: '202', workbookProjection: version().definition });
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    fireEvent.click(await screen.findByRole('button', { name: '运行报表' }));
    await waitFor(() => expect(api.submitExecution).toHaveBeenCalledOnce());
    expect(vi.mocked(api.submitExecution!).mock.calls[0][1]).not.toHaveProperty('reportVersionId');
    expect(await screen.findByText('401')).toBeInTheDocument();
    expect(screen.getByText('版本 ID 202')).toBeInTheDocument();
    expect(screen.queryByText('版本 1（ID 202）')).not.toBeInTheDocument();
    expect(screen.queryByText('快照响应与当前报表版本不一致')).not.toBeInTheDocument();
    expect(api.getVersion).not.toHaveBeenCalled();
  });

  it('does not fall back to a locally published definition when the release is unavailable', async () => {
    const api = gateway();
    Object.assign(api, { getRuntimeDefinitionByCode: vi.fn().mockRejectedValue(new ApiError('validation', 'REPORT_RELEASE_UNAVAILABLE', 409, 'REPORT_RELEASE_UNAVAILABLE')) });
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    expect(await screen.findByRole('alert')).toHaveTextContent('此租户当前未启用该报表');
    expect(api.getPublishedByCode).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: '运行报表' })).not.toBeInTheDocument();
  });

  it('runs without a router or auth provider and forwards business parameter defaults and locks', async () => {
    const api = gateway();
    render(<ReportRuntime reportCode="summary" gateway={api} initialParameters={{ order: { type: 'TEXT', value: 'order-1' } }} lockedParameterKeys={['order']} />);
    expect(await screen.findByLabelText('order')).toHaveValue('order-1');
    expect(screen.getByLabelText('order')).toBeDisabled();
    expect(api.getPublishedByCode).toHaveBeenCalledWith('summary');
    expect(screen.queryByText('返回报表列表')).not.toBeInTheDocument();
  });
  it('ignores a late snapshot response after the business object changes', async () => {
    let finish!: (value: ReportSnapshotView) => void;
    const api = gateway();
    vi.mocked(api.getSnapshot).mockImplementationOnce(() => new Promise<ReportSnapshotView>((resolve) => { finish = resolve; })).mockResolvedValueOnce(runtimeSnapshot('402'));
    const view = render(<ReportRuntime snapshotId="401" gateway={api} />);
    view.rerender(<ReportRuntime snapshotId="402" gateway={api} />);
    expect(await screen.findByText('402')).toBeInTheDocument();
    await act(async () => { finish(runtimeSnapshot()); });
    expect(screen.queryByText('401')).not.toBeInTheDocument();
  });
  it('shares export status, downloads and preserves one idempotency key for uncertain retries', async () => {
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockRejectedValueOnce(new Error('network disconnected'));
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    expect(await screen.findByText('network disconnected')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重试导出' })).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: '重试导出' }));
    fireEvent.click(await screen.findByRole('button', { name: '下载 XLSX' }));
    await waitFor(() => expect(api.downloadExport).toHaveBeenCalled());
    const calls = vi.mocked(api.createSnapshotExport!).mock.calls;
    expect(calls[0][1].idempotencyKey).toBeTruthy();
    expect(calls[0][1].idempotencyKey).toBe(calls[1][1].idempotencyKey);
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    await waitFor(() => expect(api.createSnapshotExport).toHaveBeenCalledTimes(3));
    expect(vi.mocked(api.createSnapshotExport!).mock.calls[2][1].idempotencyKey).not.toBe(calls[0][1].idempotencyKey);
  });

  it('forwards default gateway calls to the current API implementation', async () => {
    vi.spyOn(reportingApi, 'getRuntimeDefinitionByCode').mockResolvedValue({ version: version(), managed: false });
    render(<ReportRuntime reportCode="summary" />);
    expect(await screen.findByLabelText('order')).toBeInTheDocument();
    expect(reportingApi.getRuntimeDefinitionByCode).toHaveBeenCalledWith('summary');
  });

  it('retries the failed snapshot opened by a run without losing its target', async () => {
    const api = gateway();
    vi.mocked(api.submitExecution!).mockResolvedValue(execution());
    vi.mocked(api.getSnapshot).mockRejectedValueOnce(new Error('snapshot temporarily unavailable'));
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    fireEvent.click(await screen.findByRole('button', { name: '运行报表' }));
    expect(await screen.findByText('snapshot temporarily unavailable')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试加载' }));
    expect(await screen.findByText('401')).toBeInTheDocument();
    expect(api.submitExecution).toHaveBeenCalledTimes(1);
    expect(api.getSnapshot).toHaveBeenCalledTimes(2);
  });

  it('discards a pending snapshot when a second run begins and fails', async () => {
    const api = gateway();
    let finish!: (value: ReportSnapshotView) => void;
    vi.mocked(api.submitExecution!).mockResolvedValueOnce(execution()).mockRejectedValueOnce(new ApiError('validation', 'run rejected', 400));
    vi.mocked(api.getSnapshot).mockImplementation(() => new Promise<ReportSnapshotView>((resolve) => { finish = resolve; }));
    render(<ReportRuntime reportCode="summary" gateway={api} />);
    fireEvent.click(await screen.findByRole('button', { name: '运行报表' }));
    await waitFor(() => expect(api.getSnapshot).toHaveBeenCalled());
    fireEvent.click(screen.getByRole('button', { name: '运行报表' }));
    expect(await screen.findByText('run rejected')).toBeInTheDocument();
    await act(async () => { finish(runtimeSnapshot()); });
    expect(screen.queryByText('401')).not.toBeInTheDocument();
  });

  it('loads a definition only while execution is allowed and still opens an authorized snapshot', async () => {
    const api = gateway();
    const viewer = render(<ReportRuntime reportCode="summary" gateway={api} permissions={{ run: false }} />);
    expect(api.getPublishedByCode).not.toHaveBeenCalled();
    expect(screen.getByText('当前页面仅支持查看报表结果')).toBeInTheDocument();

    viewer.rerender(<ReportRuntime reportCode="summary" gateway={api} permissions={{ run: true }} />);
    expect(await screen.findByLabelText('order')).toBeInTheDocument();
    expect(api.getPublishedByCode).toHaveBeenCalledTimes(1);
    viewer.rerender(<ReportRuntime reportCode="summary" gateway={api} permissions={{ run: false }} />);
    expect(screen.queryByLabelText('order')).not.toBeInTheDocument();
    expect(api.getPublishedByCode).toHaveBeenCalledTimes(1);

    viewer.rerender(<ReportRuntime snapshotId="401" gateway={api} permissions={{ run: false }} />);
    expect(await screen.findByText('401')).toBeInTheDocument();
    expect(api.submitExecution).not.toHaveBeenCalled();
  });

  it('supports snapshot-only gateways with no execution or export functions', async () => {
    const full = gateway();
    const readonly: ReportRuntimeGateway = { getSnapshot: full.getSnapshot, getVersion: full.getVersion, getPublishedByCode: full.getPublishedByCode, getSnapshotSlot: full.getSnapshotSlot, getSnapshotRegion: full.getSnapshotRegion };
    render(<ReportRuntime snapshotId="401" gateway={readonly} />);
    expect(await screen.findByText('401')).toBeInTheDocument();
    expect(screen.getByText('版本 1（ID 201）')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '运行报表' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '导出 Excel' })).not.toBeInTheDocument();
  });

  it('rejects a fallback revision from another report even with the requested version ID', async () => {
    const api = gateway();
    vi.mocked(api.getVersion!).mockResolvedValue({ ...version(), reportDefinitionId: '102' });
    render(<ReportRuntime snapshotId="401" gateway={api} />);
    expect(await screen.findByText('快照版本与定义不一致')).toBeInTheDocument();
    expect(screen.queryByText('版本 1（ID 201）')).not.toBeInTheDocument();
  });

  it('polls a created export immediately and retries a poll failure without recreating it', async () => {
    vi.useFakeTimers();
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockResolvedValue(exportResult({ status: 'QUEUED', fileCode: null }));
    vi.mocked(api.getSnapshotExport!).mockRejectedValueOnce(new Error('poll interrupted')).mockResolvedValueOnce(exportResult());
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    await act(async () => {});
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    await act(async () => {});
    expect(screen.getByText('导出状态暂时不可用，正在重试查询。')).toHaveFocus();
    expect(api.getSnapshotExport).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1000); });
    expect(screen.getByRole('button', { name: '下载 XLSX' })).toHaveFocus();
    expect(api.createSnapshotExport).toHaveBeenCalledTimes(1);
  });

  it('locks the active export, stops after three failed status reads and resumes the same task', async () => {
    vi.useFakeTimers();
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockResolvedValue(exportResult({ status: 'QUEUED', fileCode: null }));
    vi.mocked(api.getSnapshotExport!).mockRejectedValue(new Error('offline'));
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    await act(async () => {});
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    await act(async () => {});
    expect(screen.getByRole('button', { name: '导出 PDF' })).toBeDisabled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1000); });
    await act(async () => { await vi.advanceTimersByTimeAsync(2000); });
    await act(async () => { await vi.advanceTimersByTimeAsync(60000); });
    expect(api.getSnapshotExport).toHaveBeenCalledTimes(3);
    expect(screen.getByText(/连续三次无法获取导出状态/)).toBeVisible();
    expect(screen.getByRole('button', { name: '重试导出' })).toHaveFocus();
    let finish!: (value: ReportExportView) => void;
    vi.mocked(api.getSnapshotExport!).mockImplementationOnce(() => new Promise<ReportExportView>(resolve => { finish = resolve; }));
    fireEvent.click(screen.getByRole('button', { name: '重试导出' }));
    expect(screen.queryByRole('button', { name: '重试导出' })).not.toBeInTheDocument();
    expect(screen.getByText('正在查询导出状态…')).toHaveFocus();
    await act(async () => { finish(exportResult()); });
    expect(screen.getByRole('button', { name: '下载 XLSX' })).toHaveFocus();
    expect(api.createSnapshotExport).toHaveBeenCalledOnce();
  });

  it('opens authorized workbook sharing and only exposes requested export formats', async () => {
    const api = gateway();
    const onShare = vi.fn();
    render(<ReportRuntime snapshotId="401" gateway={api} onShare={onShare} permissions={{ export: true }} allowedExportFormats={['PDF']} />);
    fireEvent.click(await screen.findByRole('button', { name: '分享' }));
    expect(onShare).toHaveBeenCalledWith(expect.objectContaining({ id: '401' }));
    expect(screen.getByRole('button', { name: '导出 PDF' })).toBeVisible();
    expect(screen.queryByRole('button', { name: /导出 Excel|导出 PNG/ })).toBeNull();
  });

  it('shows a forbidden export creation and never offers an uncertain retry or download', async () => {
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockRejectedValue(new ApiError('permission', '没有导出权限', 403));
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    expect(await screen.findByText('没有导出权限')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重试导出' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '下载 XLSX' })).not.toBeInTheDocument();
    expect(api.getSnapshotExport).not.toHaveBeenCalled();
  });

  it('shows forbidden status access and retries the existing export only after an explicit retry', async () => {
    vi.useFakeTimers();
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockResolvedValue(exportResult({ status: 'QUEUED', fileCode: null }));
    vi.mocked(api.getSnapshotExport!).mockRejectedValueOnce(new ApiError('permission', '状态无权访问', 403)).mockResolvedValueOnce(exportResult());
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    await act(async () => {});
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    await act(async () => {});
    expect(screen.getByText('状态无权访问')).toBeInTheDocument();
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(api.getSnapshotExport).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '重试导出' }));
    await act(async () => {});
    expect(screen.getByRole('button', { name: '下载 XLSX' })).toBeInTheDocument();
    expect(api.getSnapshotExport).toHaveBeenLastCalledWith('401', '501');
    expect(api.createSnapshotExport).toHaveBeenCalledTimes(1);
  });

  it('shows a terminal export failure and allows a new intentional export', async () => {
    const api = gateway();
    vi.mocked(api.createSnapshotExport!).mockResolvedValueOnce(exportResult({ status: 'FAILED', errorMessage: '生成文件失败', fileCode: null }));
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    expect(await screen.findByText('生成文件失败')).toHaveFocus();
    expect(screen.queryByRole('button', { name: '下载 XLSX' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    expect(await screen.findByRole('button', { name: '下载 XLSX' })).toBeInTheDocument();
    const commands = vi.mocked(api.createSnapshotExport!).mock.calls;
    expect(commands[0][1].idempotencyKey).not.toBe(commands[1][1].idempotencyKey);
  });

  it('shows download authorization failure while retaining the completed export for download retry', async () => {
    const api = gateway();
    vi.mocked(api.downloadExport!).mockRejectedValueOnce(new ApiError('permission', '文件无权下载', 403));
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    fireEvent.click(await screen.findByRole('button', { name: '下载 XLSX' }));
    expect(await screen.findByText('文件无权下载')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下载 XLSX' }));
    await waitFor(() => expect(screen.queryByText('文件无权下载')).not.toBeInTheDocument());
    expect(api.downloadExport).toHaveBeenCalledTimes(2);
    expect(api.createSnapshotExport).toHaveBeenCalledTimes(1);
  });

  it('ignores an old export response after changing snapshots', async () => {
    const api = gateway();
    let finish!: (value: ReportExportView) => void;
    vi.mocked(api.getSnapshot).mockImplementation(async (id) => runtimeSnapshot(id));
    vi.mocked(api.createSnapshotExport!).mockImplementationOnce(() => new Promise<ReportExportView>((resolve) => { finish = resolve; }));
    const view = render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    view.rerender(<ReportRuntime snapshotId="402" gateway={api} permissions={{ export: true }} />);
    expect(await screen.findByText('402')).toBeInTheDocument();
    await act(async () => { finish(exportResult()); });
    expect(screen.queryByRole('button', { name: '下载 XLSX' })).not.toBeInTheDocument();
    expect(api.getSnapshotExport).not.toHaveBeenCalled();
  });

  it('does not open an authorized file URL that arrives after leaving its snapshot', async () => {
    vi.spyOn(reportingApi, 'getSnapshotForViewer').mockImplementation(async (id) => runtimeSnapshot(id));
    vi.spyOn(reportingApi, 'getVersion').mockResolvedValue(version());
    vi.spyOn(reportingApi, 'createSnapshotExport').mockResolvedValue(exportResult());
    let finish!: (value: Awaited<ReturnType<typeof fileApi.createFileAccessUrl>>) => void;
    vi.spyOn(fileApi, 'createFileAccessUrl').mockImplementation(() => new Promise<fileApi.FileAccessUrl>((resolve) => { finish = resolve; }));
    const open = vi.spyOn(window, 'open').mockReturnValue(null);
    const view = render(<ReportRuntime snapshotId="401" permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    fireEvent.click(await screen.findByRole('button', { name: '下载 XLSX' }));
    view.rerender(<ReportRuntime snapshotId="402" permissions={{ export: true }} />);
    expect(await screen.findByText('402')).toBeInTheDocument();
    await act(async () => { finish({ fileCode: 'file-1', action: 'DOWNLOAD', url: 'https://files.example.test/download', method: 'GET', headers: {}, expiresAt: '2026-09-05T01:00:00Z', contentType: 'application/octet-stream', filename: 'report.xlsx' }); });
    expect(open).not.toHaveBeenCalled();
  });

  it('creates unique export keys when randomUUID is unavailable', async () => {
    vi.stubGlobal('crypto', { getRandomValues: globalThis.crypto.getRandomValues.bind(globalThis.crypto) });
    const api = gateway();
    render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    await screen.findByRole('button', { name: '下载 XLSX' });
    fireEvent.click(screen.getByRole('button', { name: '导出 Excel' }));
    await waitFor(() => expect(api.createSnapshotExport).toHaveBeenCalledTimes(2));
    const calls = vi.mocked(api.createSnapshotExport!).mock.calls;
    expect(calls[0][1].idempotencyKey).toMatch(/^report-export-401-[a-f\d-]{36}$/);
    expect(calls[0][1].idempotencyKey).not.toBe(calls[1][1].idempotencyKey);
  });

  it('removes completed download controls when export permission is revoked', async () => {
    const api = gateway();
    const view = render(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: true }} />);
    fireEvent.click(await screen.findByRole('button', { name: '导出 Excel' }));
    await screen.findByRole('button', { name: '下载 XLSX' });
    view.rerender(<ReportRuntime snapshotId="401" gateway={api} permissions={{ export: false }} />);
    expect(screen.queryByRole('button', { name: '下载 XLSX' })).not.toBeInTheDocument();
  });

  it('renders a business workbook projection without any management definition or execution APIs', async () => {
    const safeSnapshot: ReportRuntimeSnapshot = { ...runtimeSnapshot(), workbookProjection: { title: '业务报表', workbook: { sheets: [] }, resultSlots: [] } };
    const readonly: ReportRuntimeGateway = { getSnapshot: vi.fn().mockResolvedValue(safeSnapshot), getSnapshotSlot: vi.fn(), getSnapshotRegion: vi.fn() };
    render(<ReportRuntime snapshotId="401" gateway={readonly} />);
    expect(await screen.findByText('业务报表')).toBeInTheDocument();
    expect(screen.getByText('401')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '运行报表' })).not.toBeInTheDocument();
  });

  it('renders a business custom presentation without a workbook or management definition APIs', async () => {
    const readonly: ReportRuntimeGateway = { getSnapshot: vi.fn().mockResolvedValue({ ...runtimeSnapshot(), presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: { title: '业务概览' } } }), getSnapshotSlot: vi.fn(), getSnapshotRegion: vi.fn(), getVersion: vi.fn().mockRejectedValue(new Error('REPORT_FORBIDDEN')) };
    render(<ReportRuntime snapshotId="401" gateway={readonly} />);
    expect(await screen.findByRole('heading', { name: '业务概览' })).toBeInTheDocument();
    expect(readonly.getVersion).not.toHaveBeenCalled();
  });
});

function exportResult(overrides: Partial<ReportExportView> = {}): ReportExportView {
  return { id: '501', snapshotId: '401', status: 'SUCCEEDED', format: 'XLSX', fileCode: 'file-1', asyncJobId: '601', createdAt: '2026-09-05T00:00:00Z', ...overrides };
}

function execution(): ReportExecutionView {
  return { id: '301', reportDefinitionId: '101', reportVersionId: '201', asyncJobId: '601', triggerType: 'API', status: 'SUCCEEDED', submittedAt: '2026-09-05T00:00:00Z', snapshotId: '401', snapshotAvailable: true, versionNo: '1' };
}
