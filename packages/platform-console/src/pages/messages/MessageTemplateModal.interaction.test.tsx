import { act, fireEvent, screen, waitFor, cleanup } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, it, expect, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { MessageTemplateModal } from './MessageTemplateModal';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('protects an unfinished full template editor when browser navigation is cancelled', async () => {
  const NativeRequest = Request;
  vi.stubGlobal('Request', class extends NativeRequest {
    constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
  });
  const router = createMemoryRouter([
    { path: '/', element: <MessageTemplateModal ownerScope="TENANT" open saving={false} mode="create" template={null} onCancel={vi.fn()} onSubmit={vi.fn()} /> },
    { path: '/next', element: <p>Next route</p> }
  ]);
  renderWithDesign(<RouterProvider router={router} />);
  fireEvent.change(screen.getByLabelText('模板名称'), { target: { value: '未保存的模板' } });
  await act(async () => { await router.navigate('/next'); });
  await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  expect(screen.getByLabelText('模板名称')).toHaveValue('未保存的模板');
  expect(router.state.location.pathname).toBe('/');
  router.dispose();
});
it('merges captured-save pending with explicit editable template fields', async () => {
  let reject!: (error: Error) => void;
  const submit = vi.fn(() => new Promise<never>((_, fail) => { reject = fail; }));
  renderWithDesign(<MessageTemplateModal ownerScope="TENANT" open saving={false} mode="create" template={null} onCancel={vi.fn()} onSubmit={submit} />);
  fireEvent.change(screen.getByLabelText('模板名称'), { target: { value: 'Fixture' } });
  fireEvent.change(screen.getByLabelText('正文模板'), { target: { value: 'Body' } });
  fireEvent.change(screen.getByLabelText('模板编码'), { target: { value: 'fixture' } });
  await userEvent.click(screen.getByRole('button', { name: /确\s*定|创建|保\s*存/ }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(screen.getByLabelText('模板编码')).toBeDisabled();
  expect(screen.getByLabelText('模板名称')).toBeDisabled();
  expect(screen.getByLabelText('正文模板')).toBeDisabled();
  await userEvent.type(screen.getByLabelText('正文模板'), 'discarded');
  expect(screen.getByLabelText('正文模板')).toHaveValue('Body');
  await act(async () => reject(new Error('save unavailable')));
  expect(screen.getByLabelText('模板编码')).not.toBeDisabled();
  expect(screen.getByLabelText('正文模板')).toHaveValue('Body');
  expect(await screen.findByText('保存失败，输入已保留，请检查后重试。')).toBeInTheDocument();
});

it.each(['edit', 'view', 'revise'] as const)('only allows setting a new business version when revising (%s)', async mode => {
  renderWithDesign(<MessageTemplateModal
    ownerScope="TENANT" open saving={false} mode={mode} onCancel={vi.fn()} onSubmit={vi.fn()}
    template={{
      id: '800', appId: '10', tenantId: '102', templateCode: 'notice', templateName: '任务通知',
      channels: ['INBOX'], contentFormat: 'PLAIN_TEXT', messageType: 'TRANSACTIONAL',
      version: 7, latestVersion: 9, languageTag: 'zh-CN', status: mode === 'edit' ? 'DRAFT' : 'PUBLISHED',
      bodyTemplate: '任务已完成', variablesSchema: '{}', configPayload: '{}', versionNo: '1',
      createdAt: '2026-12-24T09:00:00Z', updatedAt: '2026-12-24T09:00:00Z', createdBy: '1', updatedBy: '1'
    }}
  />);
  const version = await screen.findByRole('spinbutton', { name: '版本号' });
  expect(screen.getByLabelText('模板编码')).toBeDisabled();
  expect(version).toHaveValue(mode === 'revise' ? '10' : '7');
  if (mode === 'revise') expect(version).toBeEnabled();
  else expect(version).toBeDisabled();
});

it.each(['APP', 'TENANT'] as const)('creates a template with explicit %s ownership', async ownerScope => {
  const submit = vi.fn();
  renderWithDesign(<MessageTemplateModal ownerScope={ownerScope} open saving={false} mode="create" template={null} onCancel={vi.fn()} onSubmit={submit} />);
  fireEvent.change(screen.getByLabelText('模板名称'), { target: { value: 'Owned template' } });
  fireEvent.change(screen.getByLabelText('正文模板'), { target: { value: 'Owned body' } });
  fireEvent.change(screen.getByLabelText('模板编码'), { target: { value: 'owned' } });
  await userEvent.click(screen.getByRole('button', { name: /确\s*定|创建|保\s*存/ }));
  await waitFor(() => expect(submit).toHaveBeenCalledOnce());
  expect(submit.mock.calls[0][0]).toMatchObject({ ownerScope, templateCode: 'owned' });
  expect(submit.mock.calls[0][0]).not.toHaveProperty('appId');
  expect(submit.mock.calls[0][0]).not.toHaveProperty('tenantId');
  expect(submit.mock.calls[0][0]).not.toHaveProperty('createdBy');
});

it('reopens mixed-case email policies without changing the signature or context attachment to a static file', async () => {
  const submit = vi.fn();
  const email = {
    signature: { mode: 'template_custom', contentTemplate: '结算中心' },
    attachments: [{ source: 'Context_File', variableName: 'monthlyPdf', displayName: '月报.pdf', required: true,
      binding: { bizTypeField: 'kind', bizIdField: 'ref', bizRole: 'report' } }]
  };
  renderWithDesign(<MessageTemplateModal
    ownerScope="TENANT" open saving={false} mode="edit" onCancel={vi.fn()} onSubmit={submit}
    template={{
      id: '805', appId: '10', tenantId: '102', templateCode: 'report', templateName: '月报',
      channels: ['EMAIL'], contentFormat: 'PLAIN_TEXT', messageType: 'TRANSACTIONAL',
      version: 1, latestVersion: 1, languageTag: 'zh-CN', status: 'DRAFT', subjectTemplate: '月报',
      bodyTemplate: '详见附件', variablesSchema: '{}', configPayload: JSON.stringify({ email }), versionNo: '1',
      createdAt: '2026-12-24T09:00:00Z', updatedAt: '2026-12-24T09:00:00Z', createdBy: '1', updatedBy: '1'
    }}
  />);
  expect(await screen.findByLabelText('自定义签名模板')).toHaveValue('结算中心');
  expect(screen.getByRole('combobox', { name: '邮件附件 1 文件变量名' })).toHaveValue('monthlyPdf');
  expect(screen.getByLabelText('邮件附件 1 显示文件名')).toHaveValue('月报.pdf');
  fireEvent.click(screen.getByRole('button', { name: '保存' }));
  await waitFor(() => expect(submit).toHaveBeenCalledTimes(1));
  expect(JSON.parse(submit.mock.calls[0][0].configPayload).email).toEqual({
    signature: { ...email.signature, mode: 'TEMPLATE_CUSTOM' },
    attachments: [{ ...email.attachments[0], source: 'CONTEXT_FILE' }]
  });
});
