import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { WorkflowStartButton } from './WorkflowStartButton';

const state = vi.hoisted(() => ({
  tenantId: '9', allow: true, all: true,
  previewWorkflowStart: vi.fn(), submitWorkflowStart: vi.fn(), findWorkflowStart: vi.fn()
}));
vi.mock('../../shared/api/workflowManualStartApi', () => state);
vi.mock('../permissions/usePermission', () => ({ usePermission: ([key]: string[]) => state.allow && key === 'workflow:run:start' }));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({
  me: {
    app: { appId: '2' }, tenant: { tenantId: state.tenantId },
    principal: { principalType: 'SYS_USER', principalId: '1' }, authMethod: 'BEARER',
    dataScopes: state.all ? [{ resourceCode: 'workflow:run', scopeType: 'ALL' }] : []
  }, rolesSet: new Set(), sessionVersion: 'a'
}) }));

const preview = {
  appId: '2', appName: '测试应用', tenantId: '9', tenantCode: 'demo', tenantName: '示例租户',
  flowCode: 'flow', flowName: '分配任务', metadataScope: 'TENANT', version: 3, confirmationDigest: 'sha256:' + 'a'.repeat(64),
  effects: ['HTTP'], fields: [{ path: 'note', type: 'STRING', elementType: null, required: true, nullable: false }]
};
const receipt = { runId: '99001', flowCode: 'flow', version: 3, startedAt: '2026-12-12 00:00:00' };
const view = () => <MemoryRouter><App><WorkflowStartButton /></App></MemoryRouter>;
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }));
async function open() {
  await click('启动工作流');
  fireEvent.change(screen.getByLabelText('流程编码'), { target: { value: 'flow' } });
}
async function edit() {
  await open();
  await click('检查版本');
  fireEvent.change(await screen.findByLabelText('note'), { target: { value: 'private note' } });
  await click('确认启动');
  await screen.findByRole('button', { name: '确定启动' });
}

describe('WorkflowStartButton', () => {
  beforeEach(() => {
    state.tenantId = '9';
    state.allow = state.all = true;
    state.previewWorkflowStart.mockResolvedValue(preview);
    state.submitWorkflowStart.mockResolvedValue(receipt);
    state.findWorkflowStart.mockResolvedValue(receipt);
  });
  afterEach(() => {
    cleanup();
    window.sessionStorage.clear();
    vi.resetAllMocks();
  });

  it('keeps the full code and focuses invalid start coordinates before any preview request', async () => {
    render(view());
    await click('启动工作流');
    const code = screen.getByLabelText('流程编码');
    const version = screen.getByLabelText('指定版本（可选）');
    await click('检查版本');
    await waitFor(() => expect(code).toHaveFocus());
    expect(code).toHaveAccessibleDescription(/请输入流程编码/);
    await userEvent.paste('a'.repeat(257));
    expect(code).toHaveValue('a'.repeat(257));
    await click('检查版本');
    await waitFor(() => expect(code).toHaveFocus());
    expect(code).toHaveAttribute('aria-invalid', 'true');
    expect(code).toHaveAccessibleDescription(/256/);
    fireEvent.change(code, { target: { value: 'flow' } });
    for (const value of ['0', '1e1', '2147483648']) {
      fireEvent.change(version, { target: { value } });
      await click('检查版本');
      await waitFor(() => expect(version).toHaveFocus());
      expect(version).toHaveAttribute('aria-invalid', 'true');
      expect(version).toHaveAccessibleDescription(/2147483647/);
    }
    expect(state.previewWorkflowStart).not.toHaveBeenCalled();
    fireEvent.change(version, { target: { value: '2147483647' } });
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, version: 2147483647 });
    await click('检查版本');
    expect(await screen.findByLabelText('note')).toBeEnabled();
    expect(state.previewWorkflowStart).toHaveBeenCalledTimes(1);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });

  it('checks the version and required fields before confirming real tenant side effects once', async () => {
    render(view());
    await open();
    fireEvent.change(screen.getByLabelText('指定版本（可选）'), { target: { value: '2' } });
    await click('检查版本');
    await waitFor(() => expect(screen.getByText(/当前有效版本为 v3/)).toBeVisible());
    await waitFor(() => expect(screen.getByLabelText('指定版本（可选）')).toHaveFocus());
    fireEvent.change(screen.getByLabelText('指定版本（可选）'), { target: { value: '3' } });
    await click('检查版本');
    await click('确认启动');
    await waitFor(() => expect(screen.getByText('请填写 note')).toBeVisible());
    expect(screen.getByLabelText('note')).toHaveFocus();
    expect(screen.getByLabelText('note')).toHaveAccessibleDescription(/请填写 note/);
    fireEvent.change(screen.getByLabelText('note'), { target: { value: 'private note' } });
    await click('确认启动');
    const confirm = await screen.findByRole('button', { name: '确定启动' });
    expect(screen.getAllByText(/示例租户/).length).toBeGreaterThan(1);
    expect(screen.getAllByText(/HTTP/).length).toBeGreaterThan(1);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    await waitFor(() => expect(screen.getByText(/99001/)).toBeVisible());
    expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1);
    expect(state.submitWorkflowStart).toHaveBeenCalledWith({ requestId: expect.any(String),
      flowCode: 'flow', version: 3, confirmationDigest: preview.confirmationDigest, input: { note: 'private note' } });
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it('focuses the first invalid control, including lists and selects, and keeps the error on unrelated edits', async () => {
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, fields: [
      { path: 'line.amounts', type: 'LIST', elementType: 'NUMBER', required: true, nullable: false },
      { path: 'enabled', type: 'BOOLEAN', elementType: null, required: true, nullable: true },
      ...preview.fields
    ] });
    render(view());
    await open();
    await click('检查版本');
    const amounts = await screen.findByLabelText('line.amounts');
    fireEvent.change(amounts, { target: { value: '[1,\n  1e-400, 1e-400]' } });
    await click('确认启动');
    await waitFor(() => expect(amounts).toHaveFocus());
    expect(amounts).toHaveAttribute('aria-invalid', 'true');
    expect(amounts).toHaveAccessibleDescription(/line.amounts 第 2 项.*精度/);
    expect(amounts).toMatchObject({ selectionStart: 6, selectionEnd: 12 });
    fireEvent.change(amounts, { target: { value: '[1,\n  "1,2", 3]' } });
    await click('确认启动');
    await waitFor(() => expect(amounts).toHaveFocus());
    expect(amounts).toHaveAccessibleDescription(/line.amounts 第 2 项.*数字/);
    expect(amounts).toMatchObject({ selectionStart: 6, selectionEnd: 11 });
    const note = screen.getByLabelText('note');
    await userEvent.type(note, '保留输入');
    expect(note).toHaveFocus();
    expect(note).toHaveValue('保留输入');
    expect(amounts).toHaveAttribute('aria-invalid', 'true');
    fireEvent.change(amounts, { target: { value: '[1, 2]' } });
    expect(amounts).not.toHaveAttribute('aria-invalid', 'true');
    await click('确认启动');
    const enabled = screen.getByRole('combobox', { name: 'enabled' });
    await waitFor(() => expect(enabled).toHaveFocus());
    expect(enabled).toHaveAccessibleDescription(/请填写 enabled/);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
    expect(sessionStorage.length).toBe(0);
  });

  it('undoes explicit null independently for each field and submits only the visible choices', async () => {
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, fields: [
      { ...preview.fields[0], nullable: true },
      { path: 'tags', type: 'LIST', elementType: 'STRING', required: false, nullable: true }
    ] });
    render(view());
    await open();
    await click('检查版本');
    const note = await screen.findByLabelText('note');
    const tags = screen.getByLabelText('tags');
    const clearNote = screen.getByRole('checkbox', { name: /note/ });
    const clearTags = screen.getByRole('checkbox', { name: /tags/ });
    fireEvent.change(note, { target: { value: '暂时保留' } });
    fireEvent.change(tags, { target: { value: '["原标签"]' } });
    await userEvent.click(clearNote);
    await userEvent.click(clearTags);
    expect(note).toBeDisabled();
    expect(tags).toHaveValue('');
    await userEvent.click(clearTags);
    expect(tags).toHaveValue('["原标签"]');
    await userEvent.click(clearNote);
    expect(note).toHaveValue('暂时保留');
    fireEvent.change(note, { target: { value: '修改后' } });
    await userEvent.click(clearNote);
    await userEvent.click(clearNote);
    expect(note).toHaveValue('修改后');
    await userEvent.click(clearTags);
    expect(sessionStorage.length).toBe(0);
    await click('确认启动');
    await click('确定启动');
    await waitFor(() => expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1));
    expect(state.submitWorkflowStart.mock.calls[0][0].input).toEqual({ note: '修改后', tags: null });
  });

  it('drops hidden pre-null values when rechecking the declaration', async () => {
    state.previewWorkflowStart.mockResolvedValue({ ...preview, fields: [{ ...preview.fields[0], nullable: true }] });
    render(view());
    await open();
    await click('检查版本');
    fireEvent.change(await screen.findByLabelText('note'), { target: { value: '只在原表单可撤销' } });
    await userEvent.click(screen.getByRole('checkbox'));
    await click('修改流程或版本');
    await click('查看原输入');
    expect(screen.getByLabelText('原输入 note')).toHaveValue('null');
    await click('检查版本');
    expect(await screen.findByRole('checkbox')).toBeChecked();
    await userEvent.click(screen.getByRole('checkbox'));
    expect(screen.getByLabelText('note')).toHaveValue('');
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });

  it('uses only a declared field for a server validation error after unlocking the form', async () => {
    state.submitWorkflowStart.mockRejectedValueOnce(new ApiError('validation', 'invalid', 400,
      'WORKFLOW_START_INPUT_INVALID', { field: 'note', value: 'untrusted' }));
    render(view());
    await edit();
    await click('确定启动');
    const note = screen.getByLabelText('note');
    await waitFor(() => expect(note).toHaveFocus());
    expect(note).toHaveAccessibleDescription(/启动参数与发布版本不符/);
    expect(note).toHaveValue('private note');
    expect(screen.queryByText(/untrusted/)).toBeNull();
  });

  it('locks the visible values until a rejected submission permits editing again', async () => {
    let reject!: (cause: Error) => void;
    state.submitWorkflowStart.mockReturnValueOnce(new Promise((_, fail) => { reject = fail; }));
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, fields: [
      ...preview.fields,
      { path: 'enabled', type: 'BOOLEAN', elementType: null, required: false, nullable: true },
      { path: 'lines', type: 'LIST', elementType: 'NUMBER', required: false, nullable: false }
    ] });
    render(view());
    await edit();
    await click('确定启动');
    await waitFor(() => expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1));
    expect(screen.getByRole('button', { name: '确认启动' })).toHaveAttribute('aria-busy', 'true');
    expect(screen.getByLabelText('note')).toBeDisabled();
    expect(screen.getByLabelText('lines')).toBeDisabled();
    expect(screen.getByRole('region', { name: '工作流启动信息' })).toHaveAttribute('tabindex', '0');
    expect(screen.getByRole('combobox', { name: 'enabled' })).toBeDisabled();
    expect(screen.getByRole('checkbox')).toBeDisabled();
    reject(new ApiError('validation', 'invalid', 400, 'WORKFLOW_START_INPUT_INVALID'));
    await waitFor(() => expect(screen.getByLabelText('note')).toBeEnabled());
    expect(screen.getByLabelText('note')).toHaveValue('private note');
    expect(screen.getByRole('button', { name: '确认启动' })).toHaveAttribute('aria-busy', 'false');
  });

  it('refuses a shadowed app publication even when the effective tenant version has the same number', async () => {
    render(<MemoryRouter><App><WorkflowStartButton template={{
      flowCode: 'flow', flowName: '示例', metadataScope: 'APP', flowMode: 'GRAPH',
      latestVersion: 4, latestStatus: 'DRAFT', publishedVersion: 3
    }} /></App></MemoryRouter>);
    await click('启动工作流');
    expect(screen.getByLabelText('指定版本（可选）')).toHaveValue('3');
    await click('检查版本');
    await waitFor(() => expect(screen.getByText(/所选范围的版本未生效/)).toBeVisible());
    expect(screen.queryByRole('button', { name: '确认启动' })).toBeNull();
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });

  it('focuses the available action when there are no fields or runtime read permission', async () => {
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, fields: [] });
    render(view());
    await open();
    await click('检查版本');
    await waitFor(() => expect(screen.getByRole('button', { name: '确认启动' })).toHaveFocus());
    await userEvent.keyboard('{Enter}');
    await click('确定启动');
    await screen.findByText(/99001/);
    expect(screen.queryByRole('link', { name: '查看运行详情' })).toBeNull();
    await waitFor(() => expect(screen.getByRole('button', { name: /关\s*闭/ })).toHaveFocus());
  });

  it('keeps typed values when confirmation or closing is cancelled', async () => {
    render(view());
    await edit();
    await click('继续检查');
    await userEvent.click(await screen.findByRole('button', { name: /关\s*闭/ }));
    await click('继续填写');
    expect(await screen.findByLabelText('note')).toHaveValue('private note');
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
    expect(sessionStorage.length).toBe(0);
  });

  it('recovers an unknown outcome across reload without persisting inputs or resubmitting', async () => {
    state.submitWorkflowStart.mockRejectedValueOnce(new ApiError('network', 'offline'));
    const first = render(view());
    await edit();
    await click('确定启动');
    await screen.findByText(/启动结果待核对/);
    expect(JSON.stringify(sessionStorage)).not.toContain('private note');
    first.unmount();
    render(view());
    await click('启动工作流');
    await click('核对结果');
    await waitFor(() => expect(screen.getByText(/99001/)).toBeVisible());
    expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1);
    expect(state.findWorkflowStart).toHaveBeenCalledWith(expect.objectContaining({
      requestId: state.submitWorkflowStart.mock.calls[0][0].requestId
    }));
  });

  it.each(['{unfinished', JSON.stringify({ flowCode: 'private-note', requestId: '-'.repeat(36), version: 2 })])(
    'offers safe cleanup of an unusable local receipt without revealing it or starting again', async raw => {
      const key = 'workflow.start:2:9:1';
      sessionStorage.setItem(key, raw);
      sessionStorage.setItem('workflow.start:2:8:1', 'another tenant');
      render(view());
      await click('启动工作流');
      await waitFor(() => expect(screen.getByText(/启动记录无法核对/)).toBeVisible());
      expect(screen.queryByText(/private-note|unfinished/)).toBeNull();
      expect(screen.queryByLabelText('流程编码')).toBeNull();
      await click('保留并关闭');
      expect(sessionStorage.getItem(key)).toBe(raw);
      await click('启动工作流');
      await click('清除损坏记录');
      expect(sessionStorage.getItem(key)).toBeNull();
      expect(sessionStorage.getItem('workflow.start:2:8:1')).toBe('another tenant');
      expect(state.findWorkflowStart).not.toHaveBeenCalled();
      expect(state.submitWorkflowStart).not.toHaveBeenCalled();
      await open();
    }
  );

  it('keeps a valid request that replaces the malformed record while the warning is open', async () => {
    const key = 'workflow.start:2:9:1';
    sessionStorage.setItem(key, 'bad');
    render(view());
    await click('启动工作流');
    await screen.findByText(/启动记录无法核对/);
    const updated = JSON.stringify({ flowCode: 'flow', requestId: crypto.randomUUID(), version: 3 });
    sessionStorage.setItem(key, updated);
    await click('清除损坏记录');
    await waitFor(() => expect(screen.getByText('启动结果待核对')).toBeVisible());
    expect(sessionStorage.getItem(key)).toBe(updated);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });

  it('cannot lose or overwrite a saved request when reading session storage fails', async () => {
    const key = 'workflow.start:2:9:1';
    const pending = JSON.stringify({ flowCode: 'flow', requestId: crypto.randomUUID(), version: 3 });
    sessionStorage.setItem(key, pending);
    const read = vi.spyOn(sessionStorage, 'getItem').mockImplementation(() => { throw new Error('unavailable'); });
    try {
      render(view());
      await click('启动工作流');
      await waitFor(() => expect(screen.getByText(/无法读取浏览器会话存储/)).toBeVisible());
      expect(screen.queryByRole('button', { name: '清除损坏记录' })).toBeNull();
      await click('重新读取');
      await waitFor(() => expect(screen.getByText(/仍无法读取记录/)).toBeVisible());
    } finally { read.mockRestore(); }
    await click('重新读取');
    await waitFor(() => expect(screen.getByText('启动结果待核对')).toBeVisible());
    expect(sessionStorage.getItem(key)).toBe(pending);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });

  it('keeps the exact command for confirmed retry when a receipt has not appeared', async () => {
    state.submitWorkflowStart.mockRejectedValueOnce(new ApiError('server', 'timeout', 504));
    state.findWorkflowStart.mockRejectedValueOnce(new ApiError('validation', 'missing', 404, 'WORKFLOW_START_NOT_FOUND'));
    render(view());
    await edit();
    await click('确定启动');
    await click('核对结果');
    await click('重试原请求');
    await click('确定启动');
    await waitFor(() => expect(screen.getByText(/99001/)).toBeVisible());
    expect(state.submitWorkflowStart.mock.calls[0][0]).toEqual(state.submitWorkflowStart.mock.calls[1][0]);
  });

  it('preserves the input when a stale version is rejected and requires another review', async () => {
    state.submitWorkflowStart.mockRejectedValueOnce(new ApiError('validation', 'stale', 409, 'WORKFLOW_TEMPLATE_BINDING_INVALID'));
    render(view());
    await edit();
    await click('确定启动');
    const flow = await screen.findByLabelText('流程编码');
    fireEvent.change(flow, { target: { value: 'flow-' } });
    fireEvent.change(flow, { target: { value: 'flow' } });
    await click('检查版本');
    expect(await screen.findByLabelText('note')).toHaveValue('private note');
    expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1);
  });

  it('lets a manual launch return to version selection and only reuses input for the same flow', async () => {
    state.previewWorkflowStart.mockImplementation(async (flowCode: string) => ({ ...preview, flowCode }));
    render(view());
    await open();
    const code = screen.getByLabelText('流程编码');
    fireEvent.keyDown(code, { key: 'Enter', keyCode: 13, isComposing: true });
    fireEvent.keyUp(code, { key: 'Enter', keyCode: 13 });
    expect(state.previewWorkflowStart).not.toHaveBeenCalled();
    fireEvent.keyDown(code, { key: 'Enter', keyCode: 13 });
    fireEvent.change(await screen.findByLabelText('note'), { target: { value: '原流程内容' } });
    await click('修改流程或版本');
    await waitFor(() => expect(screen.getByLabelText('流程编码')).toHaveFocus());
    expect(screen.queryByRole('button', { name: '确认启动' })).not.toBeInTheDocument();
    expect(screen.queryByDisplayValue('原流程内容')).not.toBeInTheDocument();
    await click('查看原输入');
    expect(screen.getByRole('textbox', { name: '原输入 note' })).toHaveAttribute('readonly');
    expect(screen.getByDisplayValue('原流程内容')).toBeVisible();
    await click('收起原输入');
    expect(screen.queryByDisplayValue('原流程内容')).not.toBeInTheDocument();
    fireEvent.keyDown(screen.getByLabelText('指定版本（可选）'), { key: 'Enter', keyCode: 13 });
    expect(await screen.findByLabelText('note')).toHaveValue('原流程内容');
    await click('修改流程或版本');
    fireEvent.change(screen.getByLabelText('流程编码'), { target: { value: 'other' } });
    await click('检查版本');
    await click('按新版本填写');
    expect(await screen.findByLabelText('note')).toHaveValue('');
    expect(state.previewWorkflowStart).toHaveBeenCalledTimes(3);
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
    expect(sessionStorage.length).toBe(0);
  });

  it('never reinterprets a stale value as another type and asks before removing incompatible inputs', async () => {
    const amount = { path: 'amount', type: 'STRING', elementType: null, required: true, nullable: false };
    state.previewWorkflowStart.mockResolvedValueOnce({ ...preview, fields: [...preview.fields, amount] })
      .mockResolvedValue({ ...preview, version: 4, fields: [...preview.fields, { ...amount, type: 'NUMBER' }] });
    state.submitWorkflowStart.mockRejectedValueOnce(new ApiError('validation', 'stale', 409, 'WORKFLOW_TEMPLATE_BINDING_INVALID'));
    render(view());
    await open();
    await click('检查版本');
    fireEvent.change(await screen.findByLabelText('note'), { target: { value: '保留输入' } });
    fireEvent.change(screen.getByLabelText('amount'), { target: { value: '123' } });
    await click('确认启动');
    await click('确定启动');
    await click('检查版本');
    await waitFor(() => expect(screen.getByText(/按新声明重新填写/)).toBeVisible());
    expect(screen.getByRole('listitem')).toHaveTextContent('amount');
    await click('保留原输入');
    await click('查看原输入');
    expect(screen.getByRole('textbox', { name: '原输入 amount' })).toHaveValue('123');
    expect(screen.queryByRole('button', { name: '确认启动' })).not.toBeInTheDocument();
    await click('检查版本');
    await click('按新版本填写');
    expect(await screen.findByLabelText('amount')).toHaveValue('');
    expect(screen.getByLabelText('note')).toHaveValue('保留输入');
    await click('确认启动');
    await waitFor(() => expect(screen.getByText('请填写 amount')).toBeVisible());
    expect(state.submitWorkflowStart).toHaveBeenCalledTimes(1);
  });

  it('withdraws a pending confirmation on revocation and ignores a late preview from the previous tenant', async () => {
    const page = render(view());
    await edit();
    state.allow = false;
    page.rerender(view());
    await waitFor(() => expect(screen.queryByText('确认启动工作流？')).not.toBeInTheDocument());
    expect(screen.queryByText('启动工作流')).not.toBeInTheDocument();
    state.allow = true;
    state.all = false;
    page.rerender(view());
    expect(screen.queryByText('启动工作流')).not.toBeInTheDocument();
    state.all = true;
    page.rerender(view());
    let resolve!: (result: typeof preview) => void;
    state.previewWorkflowStart.mockReturnValueOnce(new Promise<typeof preview>(r => { resolve = r; }));
    await open();
    await click('检查版本');
    state.tenantId = '8';
    page.rerender(view());
    resolve(preview);
    await click('启动工作流');
    expect(screen.queryByLabelText('note')).not.toBeInTheDocument();
    expect(state.submitWorkflowStart).not.toHaveBeenCalled();
  });
});
