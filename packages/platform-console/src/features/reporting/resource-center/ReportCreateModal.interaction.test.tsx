import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../../shared/api/httpClient';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ReportCreateModal } from './ReportCreateModal';

describe('report creation interaction', () => {
  it('locks before validation, keeps failed input and prevents closing during creation', async () => {
    let reject!: (error: Error) => void;
    const onCreate = vi.fn(() => new Promise<void>((_, fail) => { reject = fail; }));
    const onCancel = vi.fn();
    renderWithDesign(<ReportCreateModal open onCancel={onCancel} onCreate={onCreate} />);
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'daily' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '每日统计' } });
    const create = screen.getByRole('button', { name: '创建' });
    fireEvent.click(create); fireEvent.click(create);
    await waitFor(() => expect(onCreate).toHaveBeenCalledTimes(1));
    expect(screen.getByRole('button', { name: /取.*消/ })).toBeDisabled();
    reject(new Error('database failure'));
    expect(await screen.findByRole('alert')).toHaveTextContent('保存失败');
    expect(screen.getByLabelText('名称')).toHaveValue('每日统计');
    expect(onCancel).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '重新统计' } });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
  it('identifies creation conflicts on the code field without losing the edited workbook', async () => {
    const onCreate = vi.fn().mockRejectedValueOnce(new ApiError('validation', 'REPORT_STATE_CONFLICT', 409, 'REPORT_STATE_CONFLICT'));
    renderWithDesign(<ReportCreateModal open onCancel={vi.fn()} onCreate={onCreate} />);
    const code = screen.getByLabelText('编码');
    fireEvent.change(code, { target: { value: ' ops-daily ' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: ' 每日统计 ' } });
    await userEvent.click(screen.getByRole('button', { name: '创建' }));
    expect(await screen.findByText(/编码是否已被使用/)).toBeVisible();
    await waitFor(() => expect(code).toHaveFocus());
    expect(onCreate).toHaveBeenCalledWith(expect.objectContaining({ name: '每日统计', code: 'ops-daily' }));
    fireEvent.change(code, { target: { value: 'ops-team' } });
    await waitFor(() => expect(screen.queryByText(/编码是否已被使用/)).not.toBeInTheDocument());
    await userEvent.click(screen.getByRole('button', { name: '创建' }));
    await waitFor(() => expect(onCreate).toHaveBeenLastCalledWith(expect.objectContaining({ name: '每日统计', code: 'ops-team' })));
  });
  it('asks before discarding a changed draft and cancelling confirmation retains input', async () => {
    const onCancel = vi.fn();
    renderWithDesign(<ReportCreateModal open onCancel={onCancel} onCreate={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '保留我的草稿' } });
    await userEvent.click(screen.getByRole('button', { name: /取.*消/ }));
    const confirmation = (await screen.findAllByText('放弃未保存的修改？'))[0].closest('[role=dialog]') as HTMLElement;
    await userEvent.click(within(confirmation).getByRole('button', { name: '继续编辑' }));
    expect(onCancel).not.toHaveBeenCalled();
    expect(screen.getByLabelText('名称')).toHaveValue('保留我的草稿');
  });
});
