import { cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from 'antd';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkflowFormWorkbench } from './WorkflowFormWorkbench';

const api = vi.hoisted(() => ({ getWorkflowRunForm: vi.fn(), saveWorkflowRunFormDraft: vi.fn(), submitWorkflowRunForm: vi.fn() }));
vi.mock('../../shared/api/workflowRunApi', () => api);
const formView = () => ({ runId: 'run-1', nodeRunId: 'node-1', nodeKey: 'collect', nodeName: '收集材料', nodeType: 'FORM', status: 'WAITING_SIGNAL', viewCode: 'collect', actionSchema: {}, inputRefs: {}, draftClientRevision: 'r1', versionNo: 1, allowedPorts: ['success'], allowedActions: ['VIEW', 'SAVE_DRAFT', 'SUBMIT'], draftPayload: { name: '旧名称' }, formConfig: { fields: [{ key: 'name', label: '公司名称', type: 'TEXT', required: true }, { key: 'confirmed', label: '已经核对', type: 'BOOLEAN', required: false }] } });

describe('WorkflowFormWorkbench', () => {
  beforeEach(() => {
    api.getWorkflowRunForm.mockResolvedValue(formView());
    api.saveWorkflowRunFormDraft.mockImplementation(async (_run, _node, input) => ({ ...formView(), draftPayload: input.data, versionNo: 2 }));
    api.submitWorkflowRunForm.mockResolvedValue({ runId: 'run-1', status: 'COMPLETED' });
  });
  afterEach(() => { cleanup(); vi.clearAllMocks(); });

  it('edits object fields through the shared editor and submits validated objects', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { details: { company: '旧名称' } }, formConfig: { fields: [{ key: 'details', label: '补充资料', type: 'JSON_OBJECT' }] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.clear(await screen.findByLabelText('补充资料值 1'));
    await user.type(screen.getByLabelText('补充资料值 1'), '新名称');
    const leaving = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leaving);
    expect(leaving.defaultPrevented).toBe(true);
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { details: { company: '新名称' } } })));
  });

  it.each([false, true])('keeps untouched absent object fields absent (required: %s)', async required => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: {}, formConfig: { fields: [{ key: 'details', label: '补充资料', type: 'JSON_OBJECT', required }] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.click(await screen.findByRole('button', { name: /提交表单/ }));
    if (required) {
      expect(await screen.findByText('请填写补充资料')).toBeInTheDocument();
      expect(api.submitWorkflowRunForm).not.toHaveBeenCalled();
    } else {
      await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: {} })));
    }
  });

  it('does not submit malformed object entries and retains them for correction', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { details: { company: '公司' } }, formConfig: { fields: [{ key: 'details', label: '补充资料', type: 'JSON_OBJECT' }] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.clear(await screen.findByLabelText('补充资料键 1'));
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    expect(api.submitWorkflowRunForm).not.toHaveBeenCalled();
    expect(screen.getByLabelText('补充资料值 1')).toHaveValue('公司');
    await user.type(screen.getByLabelText('补充资料键 1'), 'company');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { details: { company: '公司' } } })));
  });

  it('retains object edits when conditional fields are temporarily hidden', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { expanded: true, details: { company: '旧公司' } }, formConfig: { fields: [
      { key: 'expanded', label: '填写补充资料', type: 'BOOLEAN' },
      { key: 'details', label: '补充资料', type: 'JSON_OBJECT', visibleWhen: [{ field: 'expanded', operator: 'EQUALS', value: true }] }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.clear(await screen.findByLabelText('补充资料值 1'));
    await user.type(screen.getByLabelText('补充资料值 1'), '未保存公司');
    await user.click(screen.getByLabelText('填写补充资料'));
    await user.click(screen.getByLabelText('填写补充资料'));
    expect(screen.getByLabelText('补充资料值 1')).toHaveValue('未保存公司');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { expanded: true, details: { company: '未保存公司' } } })));
  });

  it('updates visible and required fields from object edits without resetting the editor', async () => {
    const user = userEvent.setup();
    const hasDetails = [{ field: 'details', operator: 'NOT_EMPTY' }];
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: {}, formConfig: { fields: [
      { key: 'details', label: '补充资料', type: 'JSON_OBJECT' },
      { key: 'reason', label: '补充原因', type: 'TEXT', visibleWhen: hasDetails, requiredWhen: hasDetails }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.click(await screen.findByRole('button', { name: '新增参数' }));
    await user.type(screen.getByLabelText('补充资料键 1'), 'company');
    await user.type(screen.getByLabelText('补充资料值 1'), '新公司');
    expect(screen.getByLabelText('补充原因')).toBeVisible();
    expect(screen.getByLabelText('补充资料键 1')).toHaveValue('company');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    expect(await screen.findByText('请填写补充原因')).toBeInTheDocument();
    expect(api.submitWorkflowRunForm).not.toHaveBeenCalled();
    await user.type(screen.getByLabelText('补充原因'), '新注册');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { details: { company: '新公司' }, reason: '新注册' } })));
  });

  it.each([true, false])('clears dependent required conditions after deleting the last object entry (conditional visibility: %s)', async conditionalVisibility => {
    const user = userEvent.setup();
    const hasDetails = [{ field: 'details', operator: 'NOT_EMPTY' }];
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { details: { company: '公司' } }, formConfig: { fields: [
      { key: 'details', label: '补充资料', type: 'JSON_OBJECT' },
      { key: 'reason', label: '补充原因', type: 'TEXT', visibleWhen: conditionalVisibility ? hasDetails : [], requiredWhen: hasDetails }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    expect(await screen.findByLabelText('补充原因')).toBeVisible();
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    expect(await screen.findByText('请填写补充原因')).toBeInTheDocument();
    expect(api.submitWorkflowRunForm).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '删除补充资料 1' }));
    if (conditionalVisibility) expect(screen.getByLabelText('补充原因')).not.toBeVisible();
    else expect(screen.getByLabelText('补充原因')).toBeVisible();
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { details: {} } })));
  });

  it.each([
    { label: 'empty object', type: 'JSON_OBJECT', value: {}, visible: false },
    { label: 'object with an empty value', type: 'JSON_OBJECT', value: { company: '' }, visible: true },
    { label: 'blank text', type: 'TEXT', value: ' \t\n', visible: false },
    { label: 'zero', type: 'INTEGER', value: 0, visible: true },
    { label: 'false', type: 'BOOLEAN', value: false, visible: true }
  ])('matches the server NOT_EMPTY semantics for $label', async ({ type, value, visible }) => {
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { source: value }, formConfig: { fields: [
      { key: 'source', label: '条件来源', type },
      { key: 'reason', label: '补充原因', type: 'TEXT', visibleWhen: [{ field: 'source', operator: 'NOT_EMPTY' }] }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    const reason = await screen.findByLabelText('补充原因');
    if (visible) expect(reason).toBeVisible();
    else expect(reason).not.toBeVisible();
  });

  it('uses typed conditions to reveal schema fields and submits numeric values', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), draftPayload: { count: 1 }, formConfig: { fields: [
      { key: 'count', label: '材料数量', type: 'INTEGER' },
      { key: 'extra', label: '补充说明', type: 'TEXT', visibleWhen: [{ field: 'count', operator: 'EQUALS', value: 2 }] }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.clear(await screen.findByLabelText('材料数量'));
    await user.type(screen.getByLabelText('材料数量'), '2');
    await user.type(await screen.findByLabelText('补充说明'), '两份材料');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ data: { count: 2, extra: '两份材料' } })));
  });

  it('keeps field errors local, preserves the other inputs and focuses the first invalid control', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), formConfig: { fields: [
      { key: 'name', label: '公司名称', type: 'TEXT', required: true },
      { key: 'choice', label: '审核方式', type: 'SELECT', required: true, options: ['线上', '线下'] },
      { key: 'checked', label: '已核对', type: 'BOOLEAN', required: true }
    ] } });
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    const name = await screen.findByLabelText('公司名称');
    const choice = screen.getByRole('combobox', { name: '审核方式' });
    const submit = screen.getByRole('button', { name: '提交表单' });
    await user.type(name, '补充');
    await user.click(submit);
    await waitFor(() => expect(choice).toHaveFocus());
    expect(choice).toHaveAccessibleDescription('请填写审核方式');
    await user.type(name, '资料');
    expect(choice).toHaveAttribute('aria-invalid', 'true');
    await user.click(choice);
    await user.click(await screen.findByTitle('线上'));
    await waitFor(() => expect(choice).not.toHaveAttribute('aria-invalid', 'true'));
    await user.click(submit);
    const checked = screen.getByRole('checkbox', { name: '已核对' });
    await waitFor(() => expect(checked).toHaveFocus());
    expect(checked).toHaveAccessibleDescription('请填写已核对');
    expect(name).toHaveValue('旧名称补充资料');
    expect(api.submitWorkflowRunForm).not.toHaveBeenCalled();
    await user.click(checked);
    expect(checked).not.toHaveAttribute('aria-invalid', 'true');
    await user.click(submit);
    expect(api.submitWorkflowRunForm).toHaveBeenCalledTimes(1);
  });

  it('renders schema fields and saves before submitting the returned revision', async () => {
    const user = userEvent.setup();
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.clear(await screen.findByLabelText('公司名称'));
    await user.type(screen.getByLabelText('公司名称'), '新公司');
    await user.click(screen.getByRole('button', { name: /保存草稿/ }));
    await screen.findByText('表单草稿已保存');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledWith('run-1', 'node-1', expect.objectContaining({ expectedVersionNo: 2, selectedPorts: ['success'], data: { name: '新公司' } })));
  });

  it('retains input after a conflict and retries uncertain submission against the same node version', async () => {
    const user = userEvent.setup();
    api.submitWorkflowRunForm.mockRejectedValueOnce(new Error('conflict'));
    render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.type(await screen.findByLabelText('公司名称'), ' 本地修改');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await screen.findByText(/输入已保留/);
    expect(screen.getByLabelText('公司名称')).toHaveValue('旧名称 本地修改');
    await user.click(screen.getByRole('button', { name: /提交表单/ }));
    await waitFor(() => expect(api.submitWorkflowRunForm).toHaveBeenCalledTimes(2));
    expect(api.submitWorkflowRunForm.mock.calls[1][2]).toEqual(api.submitWorkflowRunForm.mock.calls[0][2]);
  });

  it('keeps unsaved input across parent refreshes and does not render forbidden submit', async () => {
    const user = userEvent.setup();
    api.getWorkflowRunForm.mockResolvedValue({ ...formView(), allowedActions: ['VIEW', 'SAVE_DRAFT'] });
    const view = render(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    await user.type(await screen.findByLabelText('公司名称'), ' 待保存');
    view.rerender(<App><WorkflowFormWorkbench runId="run-1" nodeRunId="node-1" onComplete={async () => undefined} /></App>);
    expect(screen.getByLabelText('公司名称')).toHaveValue('旧名称 待保存');
    expect(screen.queryByRole('button', { name: /提交表单/ })).not.toBeInTheDocument();
  });
});
