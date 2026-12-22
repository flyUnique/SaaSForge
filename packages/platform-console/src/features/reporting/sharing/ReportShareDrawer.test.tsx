import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { reportingApi } from '../../../shared/api/reportingApi';
import { ReportShareDrawer } from './ReportShareDrawer';

describe('ReportShareDrawer', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('does not claim an empty share collection while loading or after a failed read', async () => {
    let reject!: (reason: Error) => void;
    vi.spyOn(reportingApi, 'listSnapshotShares').mockImplementation(() => new Promise<Awaited<ReturnType<typeof reportingApi.listSnapshotShares>>>((_, fail) => { reject = fail; }));
    render(<ReportShareDrawer snapshotId="9007199254740993" viewType="CUSTOM" onClose={vi.fn()} />);
    expect(screen.queryByText('暂无分享记录')).not.toBeInTheDocument();
    await act(async () => reject(new Error('network')));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.queryByText('暂无分享记录')).not.toBeInTheDocument();
  });

  it('locks duplicate share creation and retains a failure for retry', async () => {
    vi.spyOn(reportingApi, 'listSnapshotShares').mockResolvedValue(page([]));
    let reject!: (error: Error) => void;
    const create = vi.spyOn(reportingApi, 'createSnapshotShare').mockImplementation(() => new Promise<Awaited<ReturnType<typeof reportingApi.createSnapshotShare>>>((_, rejectPromise) => { reject = rejectPromise; }));
    render(<ReportShareDrawer snapshotId="9007199254740993" viewType="CUSTOM" onClose={vi.fn()} />);
    const button = screen.getByRole('button', { name: '创建分享链接' });
    act(() => { fireEvent.click(button); fireEvent.click(button); });
    await waitFor(() => expect(create).toHaveBeenCalledOnce());
    expect(screen.getByRole('button', { name: '关闭' })).toBeDisabled();
    await act(async () => reject(new Error('分享创建失败')));
    expect(await screen.findByRole('alert')).toHaveTextContent('分享创建失败');
    expect(button).toBeEnabled();
  });

  it('copies a short-lived workbook link then removes it only after a confirmed revocation', async () => {
    const user = userEvent.setup();
    const active = { id: '701', snapshotId: '401', shareCode: 'RS-401', status: 'ACTIVE' as const,
      expiresAt: '2099-09-08T00:00:00Z', allowedViewType: 'WORKBOOK' as const, allowExport: false, versionNo: '7' };
    vi.spyOn(reportingApi, 'listSnapshotShares').mockResolvedValue(page([]));
    const create = vi.spyOn(reportingApi, 'createSnapshotShare').mockResolvedValue({ ...active, token: 'test-link' });
    const revoke = vi.spyOn(reportingApi, 'revokeSnapshotShare').mockResolvedValue({ ...active, status: 'REVOKED' });
    render(<ReportShareDrawer snapshotId="401" viewType="WORKBOOK" onClose={vi.fn()} />);
    await user.click(screen.getByRole('radio', { name: '1 小时' }));
    const start = Date.now();
    await user.click(screen.getByRole('button', { name: '创建分享链接' }));
    expect(create).toHaveBeenCalledWith('401', { allowedViewType: 'WORKBOOK', expiresAt: expect.any(String) });
    const expiry = Date.parse(create.mock.calls[0][1].expiresAt!);
    expect(expiry).toBeGreaterThanOrEqual(start + 3_600_000);
    expect(expiry).toBeLessThanOrEqual(Date.now() + 3_600_000);
    await user.click(await screen.findByRole('button', { name: '复制分享链接' }));
    expect(await navigator.clipboard.readText()).toBe(`${window.location.origin}/share/reports/test-link`);
    await user.click(screen.getByRole('button', { name: '撤销分享' }));
    expect(revoke).not.toHaveBeenCalled();
    await user.click(await screen.findByRole('button', { name: '确认撤销' }));
    await waitFor(() => expect(revoke).toHaveBeenCalledWith('401', '701', '7'));
    expect(screen.queryByLabelText('分享链接')).toBeNull();
    expect(screen.getByText('已撤销')).toBeVisible();
  });

  it('keeps prior history and the new link when the initial list comes back after creation', async () => {
    const active = { id: '701', snapshotId: '401', shareCode: 'RS-401', status: 'ACTIVE' as const,
      expiresAt: '2099-09-08T00:00:00Z', allowedViewType: 'WORKBOOK' as const, allowExport: false, versionNo: '7' };
    let finish!: (value: Awaited<ReturnType<typeof reportingApi.listSnapshotShares>>) => void;
    vi.spyOn(reportingApi, 'listSnapshotShares').mockImplementation(() =>
      new Promise<Awaited<ReturnType<typeof reportingApi.listSnapshotShares>>>(resolve => { finish = resolve; }));
    vi.spyOn(reportingApi, 'createSnapshotShare').mockResolvedValueOnce({ ...active, token: 'new-link' })
      .mockRejectedValueOnce(new Error('创建失败'));
    render(<ReportShareDrawer snapshotId="401" viewType="WORKBOOK" onClose={vi.fn()} />);
    const create = screen.getByRole('button', { name: '创建分享链接' });
    await userEvent.click(create);
    await screen.findByLabelText('分享链接');
    await act(async () => finish(page([{ ...active, id: '700', shareCode: 'RS-400' }])));
    expect(screen.getByText(/RS-400/)).toBeVisible();
    expect(screen.getByText(/RS-401/)).toBeVisible();
    expect(screen.getByLabelText('分享链接')).toHaveValue(`${window.location.origin}/share/reports/new-link`);
    await userEvent.click(create);
    expect(await screen.findByText('创建失败')).toBeVisible();
    expect(screen.queryByLabelText('分享链接')).toBeNull();
  });

  it('creates a CUSTOM share with the snapshot presentation view type', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'listSnapshotShares').mockResolvedValue(page([]));
    vi.spyOn(reportingApi, 'createSnapshotShare').mockResolvedValue({
      id: '701', snapshotId: '401', shareCode: 'RS-401', status: 'ACTIVE',
      expiresAt: '2099-09-08T00:00:00Z', allowedViewType: 'CUSTOM', allowExport: false,
      versionNo: '0', token: 'custom-token'
    });

    render(<ReportShareDrawer snapshotId="401" viewType="CUSTOM" onClose={vi.fn()} />);
    await user.click(screen.getByRole('button', { name: '创建分享链接' }));

    await waitFor(() => expect(reportingApi.createSnapshotShare).toHaveBeenCalledWith('401', {
      allowedViewType: 'CUSTOM'
    }));
    expect(screen.getByRole('textbox', { name: '分享链接' })).toHaveValue(
      `${window.location.origin}/share/reports/custom-token`
    );
  });
});

function page<T>(items: T[]) {
  return { items, total: items.length, pageNo: 1, pageSize: 100, totalPages: items.length === 0 ? 0 : 1, hasNext: false };
}
