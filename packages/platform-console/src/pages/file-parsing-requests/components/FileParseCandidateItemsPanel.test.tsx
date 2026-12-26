import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const apiMocks = vi.hoisted(() => ({
  acceptFileParseCandidateItem: vi.fn(),
  bulkDeleteFileParseCandidateItems: vi.fn(),
  deleteFileParseCandidateItem: vi.fn(),
  getFileParseCandidateItem: vi.fn(),
  listFileParseCandidateItems: vi.fn(),
  rejectFileParseCandidateItem: vi.fn()
}));

vi.mock('../../../shared/api/fileParsingApi', () => apiMocks);
vi.mock('../../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));

import { FileParseCandidateItemsPanel } from './FileParseCandidateItemsPanel';

describe('FileParseCandidateItemsPanel', () => {
  beforeEach(() => {
    apiMocks.listFileParseCandidateItems.mockResolvedValue([candidateItem()]);
    apiMocks.getFileParseCandidateItem.mockResolvedValue(candidateItemDetail());
    apiMocks.acceptFileParseCandidateItem.mockResolvedValue(reviewDecision());
    apiMocks.deleteFileParseCandidateItem.mockResolvedValue(deleteResult(['1000']));
    apiMocks.bulkDeleteFileParseCandidateItems.mockResolvedValue(deleteResult(['1000']));
  });

  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('shows the candidate summary on demand without loading sensitive detail', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: false, canReview: false });
    const disclosure = await screen.findByRole('button', { name: '查看摘要' });
    expect(disclosure).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByText(/"documentType": "generic"/)).not.toBeInTheDocument();

    disclosure.focus();
    await user.keyboard('{Enter}');

    expect(disclosure).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText(/"documentType": "generic"/)).toBeVisible();
    expect(apiMocks.getFileParseCandidateItem).not.toHaveBeenCalled();
  });

  it('keeps a failed candidate read distinct from an empty list and offers retry', async () => {
    apiMocks.listFileParseCandidateItems.mockRejectedValueOnce(new Error('候选项离线')).mockResolvedValueOnce([candidateItem()]);
    renderPanel({ canReadSensitive: true, canReview: false });
    expect(await screen.findByRole('button', { name: '重试加载候选项' })).toBeInTheDocument();
    expect(screen.queryByText('暂无数据')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试加载候选项' }));
    expect(await screen.findByText('item-1')).toBeInTheDocument();
  });

  it('loads candidates when the open request reaches review without reopening the drawer', async () => {
    apiMocks.listFileParseCandidateItems.mockResolvedValueOnce([]).mockResolvedValueOnce([candidateItem()]);
    const view = render(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="PROCESSING" canReadSensitive canReview /></AntdApp>);
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(1));
    view.rerender(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" canReadSensitive canReview /></AntdApp>);
    expect(await screen.findByText('item-1')).toBeInTheDocument();
  });

  it('refreshes rows on a newer request version while preserving edited candidate content', async () => {
    const user = userEvent.setup();
    const view = render(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo="1" canReadSensitive canReview /></AntdApp>);
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    const editor = await screen.findByDisplayValue(/generic/);
    fireEvent.change(editor, { target: { value: '{"documentType":"user-edited"}' } });
    view.rerender(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo="2" canReadSensitive canReview /></AntdApp>);
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(2));
    expect(screen.getByDisplayValue('{"documentType":"user-edited"}')).toBeInTheDocument();
    expect(apiMocks.getFileParseCandidateItem).toHaveBeenCalledOnce();
  });

  it('loads sensitive candidate item details only after explicit click', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true });

    expect(await screen.findByText('item-1')).toBeInTheDocument();
    expect(apiMocks.getFileParseCandidateItem).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));

    expect(await screen.findByText('候选项敏感详情：item-1')).toBeInTheDocument();
    expect(apiMocks.getFileParseCandidateItem).toHaveBeenCalledWith('10', '1000');
    expect(screen.getByRole('button', { name: /保存解析数据/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /拒绝候选项/ })).toBeInTheDocument();
  });

  it.each(['accept', 'reject', 'single-delete', 'bulk-delete'] as const)('reads rows once after %s updates the parent request version and status', async action => {
    const user = userEvent.setup();
    apiMocks.rejectFileParseCandidateItem.mockResolvedValue(reviewDecision());
    const onChanged = vi.fn();
    function Parent() {
      const [version, setVersion] = useState('1');
      return <AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus={version === '1' ? 'CANDIDATE_READY' : 'ACCEPTED'} requestVersionNo={version} canReadSensitive canReview canDelete
        onChanged={async () => { onChanged(); setVersion('2'); }} /></AntdApp>;
    }
    render(<Parent />);
    await screen.findByText('item-1');
    if (action === 'accept' || action === 'reject') {
      await user.click(screen.getByRole('button', { name: '加载敏感详情' }));
      await user.click(await screen.findByRole('button', { name: action === 'accept' ? '保存解析数据' : '拒绝候选项' }));
    } else if (action === 'bulk-delete') {
      await user.click(screen.getAllByRole('checkbox')[1]);
      await user.click(screen.getByRole('button', { name: '批量删除' }));
    } else await user.click(screen.getByRole('button', { name: '删除候选项' }));
    await waitFor(() => expect(onChanged).toHaveBeenCalledOnce());
    await waitFor(() => expect(screen.queryByRole('button', { name: '批量删除' })).not.toBeInTheDocument());
    expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(2);
    expect(apiMocks.getFileParseCandidateItem).toHaveBeenCalledTimes(action === 'accept' || action === 'reject' ? 2 : 0);
  });

  it.each(['unchanged', 'failed'] as const)('refreshes rows when the parent request refresh is %s and still observes a later version', async mode => {
    const user = userEvent.setup();
    const onChanged = vi.fn(async () => { if (mode === 'failed') throw new Error('parent refresh failed'); });
    const panel = (version: string) => <AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo={version} canDelete onChanged={onChanged} /></AntdApp>;
    const view = render(panel('1'));
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: '删除候选项' }));
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(2));
    view.rerender(panel('3'));
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(3));
  });

  it('awaits an in-progress parent refresh without rereading rows when it settles and observes later manual refreshes', async () => {
    const user = userEvent.setup();
    let finish!: () => void;
    const pending = vi.fn();
    function Parent() {
      const [version, setVersion] = useState('1');
      return <AntdApp><button type="button" onClick={() => setVersion('3')}>刷新请求</button><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo={version} canDelete onPendingChange={pending}
        onChanged={async () => { setVersion('2'); await new Promise<void>(resolve => { finish = resolve; }); }} /></AntdApp>;
    }
    render(<Parent />);
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: '删除候选项' }));
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(2));
    expect(pending).toHaveBeenLastCalledWith(true);
    await act(async () => finish());
    await waitFor(() => expect(pending).toHaveBeenLastCalledWith(false));
    expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(2);
    await user.click(screen.getByRole('button', { name: '刷新请求' }));
    await waitFor(() => expect(apiMocks.listFileParseCandidateItems).toHaveBeenCalledTimes(3));
  });

  it('drops a previous request sensitive detail after switching request owner', async () => {
    let finish!: (detail: unknown) => void;
    apiMocks.getFileParseCandidateItem.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const user = userEvent.setup();
    const view = render(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" canReadSensitive canReview /></AntdApp>);
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    view.rerender(<AntdApp><FileParseCandidateItemsPanel requestId="20" requestStatus="CANDIDATE_READY" canReadSensitive canReview /></AntdApp>);
    await act(async () => finish(candidateItemDetail()));
    expect(screen.queryByText('候选项敏感详情：item-1')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /保存解析数据/ })).not.toBeInTheDocument();
  });

  it('hides candidate item accept and reject actions without review permission', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: false });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));

    expect(await screen.findByText('候选项敏感详情：item-1')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /保存解析数据/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /拒绝候选项/ })).not.toBeInTheDocument();
  });

  it('uses item version and digest from sensitive detail when accepting', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    await user.click(await screen.findByRole('button', { name: /保存解析数据/ }));

    await waitFor(() => expect(apiMocks.acceptFileParseCandidateItem).toHaveBeenCalledWith('10', '1000', {
      candidateItemVersionNo: '5',
      candidateDigest: 'digest-item-1',
      reviewedCandidate: { documentType: 'generic' }
    }));
  });

  it('saves edited parsed data directly without confirmation and refreshes on success', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true, onChanged });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    const editor = await screen.findByDisplayValue(/generic/);
    fireEvent.change(editor, { target: { value: '{"documentType":"edited"}' } });
    await user.click(screen.getByRole('button', { name: /保存解析数据/ }));

    await waitFor(() => expect(apiMocks.acceptFileParseCandidateItem).toHaveBeenCalledWith('10', '1000', {
      candidateItemVersionNo: '5',
      candidateDigest: 'digest-item-1',
      reviewedCandidate: { documentType: 'edited' }
    }));
    expect(screen.queryByText(/确认/)).not.toBeInTheDocument();
    expect(onChanged).toHaveBeenCalled();
  });

  it.each([
    ['ACCEPTED', '已接受'],
    ['REJECTED', '已拒绝']
  ] as const)('refreshes rows and ends review actions after %s while other candidates remain ready', async (state, label) => {
    const user = userEvent.setup();
    apiMocks.listFileParseCandidateItems.mockResolvedValueOnce([candidateItem()]).mockResolvedValue([{ ...candidateItem(), state }]);
    apiMocks.getFileParseCandidateItem.mockResolvedValueOnce(candidateItemDetail()).mockResolvedValue({ ...candidateItemDetail(), state });
    apiMocks.rejectFileParseCandidateItem.mockResolvedValue(reviewDecision());
    renderPanel({ canReadSensitive: true, canReview: true });
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    await user.click(await screen.findByRole('button', { name: state === 'ACCEPTED' ? '保存解析数据' : '拒绝候选项' }));
    expect(await screen.findByText(label)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '保存解析数据' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '拒绝候选项' })).not.toBeInTheDocument();
  });

  it('allows reviewing a ready candidate when the request has partially ready results', async () => {
    const user = userEvent.setup();
    render(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="PARTIALLY_READY" canReadSensitive canReview /></AntdApp>);
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    expect(await screen.findByRole('button', { name: '保存解析数据' })).toBeInTheDocument();
  });

  it('retains edited content but removes review actions when refreshed rows show an external decision', async () => {
    const user = userEvent.setup();
    apiMocks.listFileParseCandidateItems.mockResolvedValueOnce([candidateItem()]).mockResolvedValue([{ ...candidateItem(), state: 'ACCEPTED' }]);
    const view = render(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo="1" canReadSensitive canReview /></AntdApp>);
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    fireEvent.change(await screen.findByDisplayValue(/generic/), { target: { value: '{"documentType":"preserved-edit"}' } });
    view.rerender(<AntdApp><FileParseCandidateItemsPanel requestId="10" requestStatus="CANDIDATE_READY" requestVersionNo="2" canReadSensitive canReview /></AntdApp>);
    await screen.findByText('已接受');
    expect(screen.getByDisplayValue('{"documentType":"preserved-edit"}')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '保存解析数据' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '拒绝候选项' })).not.toBeInTheDocument();
  });

  it.each(['accept', 'reject'] as const)('does not replace a newly selected candidate when %s finishes late', async action => {
    const user = userEvent.setup();
    let finish!: () => void;
    apiMocks[action === 'accept' ? 'acceptFileParseCandidateItem' : 'rejectFileParseCandidateItem'].mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve; }));
    apiMocks.listFileParseCandidateItems.mockResolvedValue([candidateItem(), { ...candidateItem(), candidateItemId: '1001', itemCode: 'item-2' }]);
    apiMocks.getFileParseCandidateItem.mockImplementation((_requestId: string, id: string) => Promise.resolve(id === '1001' ? { ...candidateItemDetail(), candidateItemId: '1001', itemCode: 'item-2', candidate: { documentType: 'second' } } : candidateItemDetail()));
    renderPanel({ canReadSensitive: true, canReview: true });
    await screen.findByText('item-1');
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[0]);
    await user.click(await screen.findByRole('button', { name: action === 'accept' ? '保存解析数据' : '拒绝候选项' }));
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[1]);
    fireEvent.change(await screen.findByDisplayValue(/second/), { target: { value: '{"documentType":"second-edited"}' } });
    await act(async () => finish());
    expect(screen.getByText('候选项敏感详情：item-2')).toBeInTheDocument();
    expect(screen.getByDisplayValue('{"documentType":"second-edited"}')).toBeInTheDocument();
    expect(apiMocks.getFileParseCandidateItem).toHaveBeenCalledTimes(2);
  });

  it.each(['accept', 'reject'] as const)('preserves newly edited A after selecting A to B to A while %s is pending', async action => {
    const user = userEvent.setup();
    let finish!: () => void;
    apiMocks[action === 'accept' ? 'acceptFileParseCandidateItem' : 'rejectFileParseCandidateItem'].mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve; }));
    apiMocks.listFileParseCandidateItems.mockResolvedValue([candidateItem(), { ...candidateItem(), candidateItemId: '1001', itemCode: 'item-2' }]);
    apiMocks.getFileParseCandidateItem.mockImplementation((_requestId: string, id: string) => Promise.resolve(id === '1001' ? { ...candidateItemDetail(), candidateItemId: '1001', itemCode: 'item-2', candidate: { documentType: 'second' } } : candidateItemDetail()));
    renderPanel({ canReadSensitive: true, canReview: true });
    await screen.findByText('item-1');
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[0]);
    await user.click(await screen.findByRole('button', { name: action === 'accept' ? '保存解析数据' : '拒绝候选项' }));
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[1]);
    await screen.findByDisplayValue(/second/);
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[0]);
    fireEvent.change(await screen.findByDisplayValue(/generic/), { target: { value: '{"documentType":"new-selection-edit"}' } });
    await act(async () => finish());
    expect(screen.getByDisplayValue('{"documentType":"new-selection-edit"}')).toBeInTheDocument();
    expect(apiMocks.getFileParseCandidateItem).toHaveBeenCalledTimes(3);
  });

  it.each(['single', 'bulk'] as const)('preserves a newer candidate selection after %s deletion completes', async mode => {
    const user = userEvent.setup();
    let finish!: (value: ReturnType<typeof deleteResult>) => void;
    apiMocks[mode === 'single' ? 'deleteFileParseCandidateItem' : 'bulkDeleteFileParseCandidateItems'].mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const second = { ...candidateItem(), candidateItemId: '1001', itemCode: 'item-2' };
    apiMocks.listFileParseCandidateItems.mockResolvedValueOnce([candidateItem(), second]).mockResolvedValue([second]);
    apiMocks.getFileParseCandidateItem.mockImplementation((_requestId: string, id: string) => Promise.resolve(id === '1001' ? { ...candidateItemDetail(), candidateItemId: '1001', itemCode: 'item-2', candidate: { documentType: 'second' } } : candidateItemDetail()));
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true });
    await screen.findByText('item-1');
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[0]);
    if (mode === 'bulk') {
      await user.click(screen.getAllByRole('checkbox')[1]);
      await user.click(screen.getByRole('button', { name: '批量删除' }));
    } else await user.click(screen.getAllByRole('button', { name: '删除候选项' })[0]);
    await user.click(screen.getAllByRole('button', { name: /加载敏感详情/ })[1]);
    fireEvent.change(await screen.findByDisplayValue(/second/), { target: { value: '{"documentType":"second-edited"}' } });
    await act(async () => finish(deleteResult(['1000'])));
    expect(screen.getByText('候选项敏感详情：item-2')).toBeInTheDocument();
    expect(screen.getByDisplayValue('{"documentType":"second-edited"}')).toBeInTheDocument();
  });

  it.each(['single', 'bulk'] as const)('retains the editor and reports a blocked %s deletion truthfully', async mode => {
    const user = userEvent.setup();
    apiMocks[mode === 'single' ? 'deleteFileParseCandidateItem' : 'bulkDeleteFileParseCandidateItems'].mockResolvedValue({ deletedIds: [], skippedIds: [], blockedItems: [{ candidateItemId: '1000', reason: 'ALREADY_REVIEWED' }] });
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true });
    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    fireEvent.change(await screen.findByDisplayValue(/generic/), { target: { value: '{"documentType":"preserved-blocked"}' } });
    if (mode === 'bulk') {
      await user.click(screen.getAllByRole('checkbox')[1]);
      await user.click(screen.getByRole('button', { name: '批量删除' }));
    } else await user.click(screen.getByRole('button', { name: '删除候选项' }));
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    expect(await screen.findByText(/成功 0，跳过 0，阻止 1.*ALREADY_REVIEWED/)).toBeInTheDocument();
    expect(screen.getByDisplayValue('{"documentType":"preserved-blocked"}')).toBeInTheDocument();
  });

  it('deletes one candidate item through the delete endpoint', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true, onChanged });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /删除候选项/ }));

    await waitFor(() => expect(apiMocks.deleteFileParseCandidateItem).toHaveBeenCalledWith('10', '1000', {
      candidateItemVersionNo: '4',
      candidateDigest: 'digest-item-1'
    }));
    expect(apiMocks.rejectFileParseCandidateItem).not.toHaveBeenCalled();
    expect(onChanged).toHaveBeenCalled();
  });

  it('warns instead of bulk deleting when no candidate item is selected', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /批量删除/ }));

    expect(apiMocks.bulkDeleteFileParseCandidateItems).not.toHaveBeenCalled();
    expect(await screen.findByText('请先选择候选项')).toBeInTheDocument();
  });

  it('bulk deletes selected candidate items through the bulk delete endpoint', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: true, onChanged });

    await screen.findByText('item-1');
    await user.click(screen.getAllByRole('checkbox')[1]);
    await user.click(screen.getByRole('button', { name: /批量删除/ }));

    await waitFor(() => expect(apiMocks.bulkDeleteFileParseCandidateItems).toHaveBeenCalledWith('10', {
      items: [{
        candidateItemId: '1000',
        candidateItemVersionNo: '4',
        candidateDigest: 'digest-item-1'
      }]
    }));
    expect(apiMocks.rejectFileParseCandidateItem).not.toHaveBeenCalled();
    expect(onChanged).toHaveBeenCalled();
  });

  it('allows candidate item deletion without review permission when delete permission is granted', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    renderPanel({ canReadSensitive: true, canReview: false, canDelete: true, onChanged });

    await screen.findByText('item-1');

    expect(screen.queryByRole('button', { name: /保存解析数据/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /拒绝候选项/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /删除候选项/ }));

    await waitFor(() => expect(apiMocks.deleteFileParseCandidateItem).toHaveBeenCalledWith('10', '1000', {
      candidateItemVersionNo: '4',
      candidateDigest: 'digest-item-1'
    }));
    expect(onChanged).toHaveBeenCalled();
  });

  it('hides candidate item deletion without delete permission even when review is granted', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true, canDelete: false });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));

    expect(await screen.findByRole('button', { name: /保存解析数据/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /删除候选项/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /批量删除/ })).not.toBeInTheDocument();
    expect(screen.queryAllByRole('checkbox')).toHaveLength(0);
  });

  it('shows mixed bulk delete result summary from backend result', async () => {
    const user = userEvent.setup();
    apiMocks.listFileParseCandidateItems.mockResolvedValue([
      candidateItem(),
      { ...candidateItem(), candidateItemId: '1001', itemCode: 'item-2', versionNo: '6', candidateDigest: 'digest-item-2' },
      { ...candidateItem(), candidateItemId: '1002', itemCode: 'item-3', versionNo: '7', candidateDigest: 'digest-item-3' }
    ]);
    apiMocks.bulkDeleteFileParseCandidateItems.mockResolvedValue(mixedDeleteResult());
    renderPanel({ canReadSensitive: true, canReview: false, canDelete: true });

    await screen.findByText('item-1');
    expect(screen.getByRole('checkbox', { name: '选择候选项 item-2' })).toBeEnabled();
    await user.click(screen.getByRole('checkbox', { name: '全选本页记录' }));
    await user.click(screen.getByRole('button', { name: /批量删除/ }));

    await waitFor(() => expect(apiMocks.bulkDeleteFileParseCandidateItems).toHaveBeenCalledWith('10', {
      items: [
        { candidateItemId: '1000', candidateItemVersionNo: '4', candidateDigest: 'digest-item-1' },
        { candidateItemId: '1001', candidateItemVersionNo: '6', candidateDigest: 'digest-item-2' },
        { candidateItemId: '1002', candidateItemVersionNo: '7', candidateDigest: 'digest-item-3' }
      ]
    }));
    expect(await screen.findByText(/成功 1，跳过 1，阻止 1/)).toBeInTheDocument();
    expect(screen.getByText(/1002: ALREADY_REVIEWED/)).toBeInTheDocument();
  });

  it('scopes manual reasons and validation feedback to the selected candidate', async () => {
    const user = userEvent.setup();
    const second = { ...candidateItem(), candidateItemId: '1001', itemCode: 'item-2' };
    apiMocks.listFileParseCandidateItems.mockResolvedValue([candidateItem(), second]);
    apiMocks.getFileParseCandidateItem.mockResolvedValueOnce(candidateItemDetail())
      .mockResolvedValueOnce({ ...candidateItemDetail(), ...second });
    renderPanel({ canReadSensitive: true, canReview: true });
    const buttons = await screen.findAllByRole('button', { name: /加载敏感详情/ });
    await user.click(buttons[0]);
    const code = await screen.findByLabelText('拒绝原因编码');
    const reason = screen.getByLabelText('拒绝原因');
    fireEvent.change(code, { target: { value: 'MISSING' } });
    await user.clear(reason);
    await user.click(screen.getByRole('button', { name: '拒绝候选项' }));
    expect(reason).toHaveFocus();
    expect(reason).toHaveAccessibleDescription('请输入拒绝原因');
    await user.click(buttons[1]);
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(code).toHaveValue('MISSING');
    expect(reason).toHaveValue('');
    await user.click(buttons[1]);
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await screen.findByText('候选项敏感详情：item-2');
    expect(screen.getByLabelText('拒绝原因编码')).toHaveValue('MANUAL_REJECT');
    expect(screen.getByLabelText('拒绝原因')).toHaveValue('人工拒绝候选项');
    expect(screen.queryByText('请输入拒绝原因')).not.toBeInTheDocument();
  });

  it('focuses the invalid candidate instead of accepting malformed or non-object JSON', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true });
    await user.click(await screen.findByRole('button', { name: /加载敏感详情/ }));
    const editor = await screen.findByLabelText('候选内容 JSON');
    for (const value of ['{', 'null', '[]', 'true']) {
      fireEvent.change(editor, { target: { value } });
      await user.click(screen.getByRole('button', { name: '保存解析数据' }));
      expect(editor).toHaveFocus();
      expect(editor).toHaveAttribute('aria-invalid', 'true');
      expect(editor).toHaveValue(value);
      expect(apiMocks.acceptFileParseCandidateItem).not.toHaveBeenCalled();
    }
    fireEvent.change(editor, { target: { value: '{}' } });
    expect(editor).not.toHaveAttribute('aria-invalid', 'true');
    expect(screen.queryByText('候选内容必须是 JSON 对象')).not.toBeInTheDocument();
  });

  it('does not submit a reject review when the reason is blank', async () => {
    const user = userEvent.setup();
    renderPanel({ canReadSensitive: true, canReview: true });

    await screen.findByText('item-1');
    await user.click(screen.getByRole('button', { name: /加载敏感详情/ }));
    await screen.findByText('候选项敏感详情：item-1');
    await user.clear(screen.getByPlaceholderText('拒绝原因'));
    await user.click(screen.getByRole('button', { name: /拒绝候选项/ }));

    expect(apiMocks.rejectFileParseCandidateItem).not.toHaveBeenCalled();
    expect(await screen.findByText('请输入拒绝原因')).toBeInTheDocument();
  });
});

function renderPanel(
  props: { canReadSensitive: boolean; canReview: boolean; canDelete?: boolean; onChanged?: () => void }
) {
  render(
    <AntdApp>
      <FileParseCandidateItemsPanel
        requestId="10"
        requestStatus="CANDIDATE_READY"
        canReadSensitive={props.canReadSensitive}
        canReview={props.canReview}
        canDelete={props.canDelete}
        onChanged={props.onChanged}
      />
    </AntdApp>
  );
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
    versionNo: '4',
    createdAt: '2026-09-01T10:00:00Z',
    updatedAt: '2026-09-01T10:00:00Z'
  };
}

function candidateItemDetail() {
  return {
    ...candidateItem(),
    versionNo: '5',
    candidate: { documentType: 'generic' }
  };
}

function reviewDecision() {
  return {
    reviewId: '9101',
    requestId: '10',
    candidateItemId: '1000',
    decision: 'ACCEPTED',
    reviewerId: '1001',
    reviewedAt: '2026-09-01T10:05:00Z'
  };
}

function deleteResult(deletedItemIds: string[]) {
  return {
    deletedIds: deletedItemIds,
    skippedIds: [],
    blockedItems: []
  };
}

function mixedDeleteResult() {
  return {
    deletedIds: ['1000'],
    skippedIds: ['1001'],
    blockedItems: [{ candidateItemId: '1002', reason: 'ALREADY_REVIEWED' }]
  };
}
