import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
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
