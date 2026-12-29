import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { MessageTemplate } from '../../shared/api/notificationApi';
import { MessageTemplateTestModal } from './MessageTemplateTestModal';

const template: MessageTemplate = {
  id: '9007199254740993', appId: '2', tenantId: null, templateCode: 'notice', templateName: '通知', channels: ['EMAIL'],
  contentFormat: 'PLAIN_TEXT', messageType: 'TRANSACTIONAL', languageTag: 'zh-CN', version: 1, status: 'DRAFT',
  bodyTemplate: '通知', variablesSchema: '{}', configPayload: '{}', createdBy: '1', updatedBy: '1', createdAt: '', updatedAt: '', versionNo: '1'
};
it('keeps the real-send confirmation and parent pending through rejection, then releases on cancel', async () => {
  let reject!: (error: Error) => void;
  const submit = vi.fn(() => new Promise<void>((_, fail) => { reject = fail; }));
  const cancel = vi.fn();
  renderWithDesign(<MessageTemplateTestModal open saving={false} template={template} result={null} onClearResult={vi.fn()} onSubmit={submit} onCancel={cancel} />);
  await userEvent.click(screen.getByRole('checkbox', { name: '真实发送到测试通道' }));
  await userEvent.click(screen.getByRole('combobox', { name: '测试通道' }));
  await userEvent.click(screen.getByText('邮件', { selector: '.ant-select-item-option-content' }));
  fireEvent.change(screen.getByLabelText('测试邮箱'), { target: { value: 'qa@example.com' } });
  await userEvent.click(screen.getByRole('button', { name: '真实发送' }));
  const confirmation = (await screen.findByText('确认模板真实试发？', { selector: '.ant-modal-confirm-title' })).closest('[role=dialog]') as HTMLElement;
  expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!).toBeDisabled();
  await userEvent.click(within(confirmation).getByRole('button', { name: '确认发送' }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  await act(async () => reject(new Error('发送服务暂不可用')));
  expect(await within(confirmation).findByRole('alert')).toHaveTextContent('操作失败，请重试');
  expect(confirmation).toBeInTheDocument();
  expect(screen.getByLabelText('测试邮箱')).toHaveValue('qa@example.com');
  await userEvent.click(within(confirmation).getByRole('button', { name: /取\s*消/ }));
  await waitFor(() => expect(screen.getAllByRole('button', { name: /关\s*闭/ }).at(-1)!).toBeEnabled());
  expect(cancel).not.toHaveBeenCalled();
});

it('keeps invalid template schemas readable without offering a preview or live-send action', async () => {
  const submit = vi.fn();
  const cancel = vi.fn();
  renderWithDesign(
    <MessageTemplateTestModal open saving={false} template={{ ...template, variablesSchema: '{"remark":"unfinished"}' }}
      result={null} onClearResult={vi.fn()} onSubmit={submit} onCancel={cancel} />
  );
  await waitFor(() => expect(screen.getByText('变量 remark 定义无效')).toBeVisible());
  expect(screen.getByRole('button', { name: '服务端预览' })).toBeDisabled();
  expect(screen.getByRole('checkbox', { name: '真实发送到测试通道' })).toBeDisabled();
  await userEvent.click(screen.getByText('关闭'));
  expect(cancel).toHaveBeenCalledTimes(1);
  expect(submit).not.toHaveBeenCalled();
});
