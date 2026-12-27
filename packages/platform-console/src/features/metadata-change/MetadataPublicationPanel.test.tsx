import { App, ConfigProvider } from 'antd';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { MetadataPublicationPanel } from './MetadataPublicationPanel';
import { getMetadataPublication, publishMetadata } from '../../shared/api/metadataPublicationApi';

vi.mock('../../shared/api/metadataPublicationApi', () => ({ getMetadataPublication: vi.fn(), publishMetadata: vi.fn() }));
const identity = { scope: 'APP' as const, appId: '12', resourceType: 'WORKFLOW_TEMPLATE', resourceKey: 'review' };
const state = { revisionId: '2102946655291572226', contentRevision: 'content:1', actions: [
  { action: 'PUBLISH' as const, label: '发布', available: true }
] };
function view(onPublished = vi.fn(), revisionId = state.revisionId) {
  return { onPublished, ...render(<ConfigProvider><App><MetadataPublicationPanel identity={identity} targetLabel="应用范围 · 工作流模板 · review · 版本 2"
    revisionId={revisionId} onPublished={onPublished} /></App></ConfigProvider>) };
}
describe('metadata publication interactions', () => {
  beforeEach(() => { vi.resetAllMocks(); vi.mocked(getMetadataPublication).mockResolvedValue(state); });
  it('requires a reason and executes only the confirmed exact revision, preventing double submission', async () => {
    let finish!: (value: typeof state) => void;
    vi.mocked(publishMetadata).mockImplementation(() => new Promise<typeof state>(resolve => { finish = resolve; }));
    const { onPublished } = view();
    fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
    expect(screen.getByRole('button', { name: '确认发布' })).toBeDisabled();
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '审核完成' } });
    const button = screen.getByRole('button', { name: '确认发布' });
    fireEvent.click(button); fireEvent.click(button);
    await waitFor(() => expect(publishMetadata).toHaveBeenCalledTimes(1));
    expect(publishMetadata).toHaveBeenCalledWith(identity, state.revisionId, {
      action: 'PUBLISH', expectedContentRevision: 'content:1', reason: '审核完成'
    });
    await act(async () => { finish({ ...state, actions: [] }); });
    expect(onPublished).toHaveBeenCalledWith(state.revisionId);
  });
  it('keeps the selected revision read-only while the editor has changes to reconcile', async () => {
    const onPublished = vi.fn();
    const panel = (disabledReason?: string) => <App><MetadataPublicationPanel identity={identity} targetLabel="应用范围 · 工作流模板 · review · 版本 2"
      revisionId={state.revisionId} onPublished={onPublished} disabledReason={disabledReason} /></App>;
    const { rerender } = render(panel('请先保存草稿'));
    const publish = await screen.findByRole('button', { name: /^发\s*布$/ });
    expect(publish).toBeDisabled();
    expect(screen.getByText('请先保存草稿')).toBeVisible();
    rerender(panel());
    fireEvent.click(publish);
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '复核' } });
    const confirm = screen.getByRole('button', { name: '确认发布' });
    expect(confirm).toBeEnabled();
    rerender(panel('请先核对保存结果'));
    expect(confirm).toBeDisabled();
    fireEvent.click(confirm);
    expect(publishMetadata).not.toHaveBeenCalled();
    expect(onPublished).not.toHaveBeenCalled();
  });
  it('shows unavailable native prerequisites without allowing the action', async () => {
    vi.mocked(getMetadataPublication).mockResolvedValue({ ...state, actions: [
      { action: 'PUBLISH', label: '发布', available: false, reason: '请先完成预览验证' }
    ] });
    view();
    expect(await screen.findByText('请先完成预览验证')).toBeVisible();
    expect(screen.getByRole('button', { name: /^发\s*布$/ })).toBeDisabled();
  });
  it('keeps reason and selection on publish failure and permits retry', async () => {
    vi.mocked(publishMetadata).mockRejectedValueOnce(new ApiError('server', '请修改操作原因', 400, 'METADATA_PUBLICATION_REQUEST_INVALID'));
    view();
    fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '批准上线' } });
    fireEvent.click(screen.getByRole('button', { name: '确认发布' }));
    await waitFor(() => expect(screen.getByText('请修改操作原因')).toBeVisible());
    expect(screen.getByRole('textbox', { name: '操作原因' })).toHaveValue('批准上线');
    expect(screen.getByRole('textbox', { name: '操作原因' })).toHaveFocus();
    expect(screen.getByRole('button', { name: '确认发布' })).toBeEnabled();
  });
  it('checks the committed result revision without resubmitting after a failed refresh', async () => {
    const resultRevisionId = '9007199254740999';
    vi.mocked(publishMetadata).mockRejectedValueOnce(new ApiError('server', '状态读取失败', 500,
      'METADATA_PUBLICATION_RESULT_STATE_UNAVAILABLE', { nativeCallSucceeded: true, resultRevisionId }));
    vi.mocked(getMetadataPublication).mockResolvedValueOnce(state).mockRejectedValueOnce(new Error('读取中断'))
      .mockResolvedValueOnce({ ...state, revisionId: resultRevisionId, actions: [] });
    const { onPublished } = view();
    fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '批准上线' } });
    fireEvent.click(screen.getByRole('button', { name: '确认发布' }));
    fireEvent.click(await screen.findByRole('button', { name: '核对版本状态' }));
    expect(await screen.findByText('读取中断')).toBeVisible();
    expect(screen.queryByRole('button', { name: '确认发布' })).toBeNull();
    expect(onPublished).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '核对版本状态' }));
    await waitFor(() => expect(onPublished).toHaveBeenCalledWith(resultRevisionId));
    expect(getMetadataPublication).toHaveBeenLastCalledWith(identity, resultRevisionId);
    expect(publishMetadata).toHaveBeenCalledTimes(1);
  });

  it('identifies the exact target and preserves the action label for cancellation and uncertain results', async () => {
    vi.mocked(getMetadataPublication).mockResolvedValue({ ...state,
      actions: [{ action: 'RETIRE', label: '归档', available: true }] });
    vi.mocked(publishMetadata).mockRejectedValueOnce(new ApiError('network', '网络异常'));
    view();
    fireEvent.click(await screen.findByRole('button', { name: /^归\s*档$/ }));
    await waitFor(() => expect(screen.getByText('应用范围 · 工作流模板 · review · 版本 2')).toBeVisible());
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '旧版下线' } });
    fireEvent.click(screen.getByRole('button', { name: /^取\s*消$/ }));
    await waitFor(() => expect(screen.getByText('尚未执行“归档”。')).toBeVisible());
    fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByText('放弃未提交的操作原因？')).toBeNull());
    fireEvent.click(screen.getByRole('button', { name: '确认归档' }));
    expect(await screen.findByText('归档结果尚未确认')).toBeInTheDocument();
    expect(screen.queryByText('发布结果尚未确认')).toBeNull();
  });

  it('does not treat a lost response as a rejected or successful action', async () => {
    vi.mocked(publishMetadata).mockRejectedValueOnce(new ApiError('network', '网络异常'));
    const { onPublished } = view();
    fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
    fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '批准上线' } });
    fireEvent.click(screen.getByRole('button', { name: '确认发布' }));
    fireEvent.click(await screen.findByRole('button', { name: '核对版本状态' }));
    await waitFor(() => expect(getMetadataPublication).toHaveBeenCalledTimes(2));
    expect(getMetadataPublication).toHaveBeenLastCalledWith(identity, state.revisionId);
    expect(onPublished).not.toHaveBeenCalled();
    expect(screen.queryByText('放弃未提交的操作原因？')).toBeNull();
    expect(screen.queryByRole('button', { name: '确认发布' })).toBeNull();
    expect(publishMetadata).toHaveBeenCalledTimes(1);
  });
  it('isolates late reads when selected revision changes', async () => {
    let resolveOld!: (value: typeof state) => void;
    vi.mocked(getMetadataPublication).mockImplementationOnce(() => new Promise<typeof state>(resolve => { resolveOld = resolve; }))
      .mockResolvedValueOnce({ ...state, revisionId: '82', actions: [{ action: 'APPROVE', label: '审批发布', available: true }] });
    const result = view();
    result.rerender(<ConfigProvider><App><MetadataPublicationPanel identity={identity} targetLabel="应用范围 · 工作流模板 · review · 版本 2" revisionId="82" onPublished={result.onPublished} /></App></ConfigProvider>);
    expect(await screen.findByRole('button', { name: '审批发布' })).toBeVisible();
    await act(async () => { resolveOld(state); });
    expect(screen.queryByRole('button', { name: /^发\s*布$/ })).not.toBeInTheDocument();
  });
});
