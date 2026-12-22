import { selectWorkflowOption } from './workflowSelectTestUtils';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { WorkflowStartInputEditor } from './WorkflowStartInputEditor';
import { StartWorkflowNodeInspector } from './inspectors/BasicWorkflowNodeInspectors';
import { ConditionWorkflowNodeInspector } from './inspectors/ControlWorkflowNodeInspectors';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';

const declaration = { schemaVersion: 1, mode: 'DECLARED', fields: [{ path: 'customer.name', type: 'STRING', required: true, nullable: false }] };
afterEach(cleanup);

describe('WorkflowStartInputEditor', () => {
  it('declares EMPTY input explicitly without inventing field references', async () => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={undefined} editable onChange={onChange} />);
    expect(onChange).not.toHaveBeenCalled();
    await selectWorkflowOption(screen.getByRole('combobox', { name: '启动输入模式' }), '无启动输入');
    await userEvent.click(screen.getByRole('button', { name: '应用输入声明' }));
    expect(onChange).toHaveBeenCalledWith({ schemaVersion: 1, mode: 'EMPTY', fields: [] });
  });

  it('writes a typed field declaration only after the pending form is applied', async () => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={undefined} editable onChange={onChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '启动输入模式' }), '声明输入字段');
    await userEvent.click(screen.getByRole('button', { name: '添加输入字段' }));
    await userEvent.type(screen.getByLabelText('字段 1 路径'), 'customer.name');
    await userEvent.click(screen.getByLabelText('字段 1 必填'));
    expect(onChange).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: '应用输入声明' }));
    expect(onChange).toHaveBeenCalledWith(declaration);
  });

  it('emits list elementType and removes it when converting back to a scalar', async () => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={declaration} editable onChange={onChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '字段 1 类型' }), '列表');
    await selectWorkflowOption(screen.getByRole('combobox', { name: '字段 1 元素类型' }), '数字');
    await userEvent.click(screen.getByRole('button', { name: '应用输入声明' }));
    expect(onChange.mock.calls.at(-1)?.[0].fields[0]).toEqual({ path: 'customer.name', type: 'LIST', elementType: 'NUMBER', required: true, nullable: false });
    await selectWorkflowOption(screen.getByRole('combobox', { name: '字段 1 类型' }), '布尔值');
    await userEvent.click(screen.getByRole('button', { name: '应用输入声明' }));
    expect(onChange.mock.calls.at(-1)?.[0].fields[0]).toEqual({ path: 'customer.name', type: 'BOOLEAN', required: true, nullable: false });
  });

  it.each(['tenant_id', 'customer.actorId', 'workflow.name', 'customer.__proto__', '$.name', 'name[]'])('blocks reserved or invalid input path %s', async (path) => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={declaration} editable onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('字段 1 路径'), { target: { value: path } });
    expect(screen.getByRole('button', { name: '应用输入声明' })).toBeDisabled();
    expect(screen.getByRole('alert')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('rejects duplicate or overlapping declarations and keeps pending field text', async () => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={declaration} editable onChange={onChange} />);
    await userEvent.click(screen.getByRole('button', { name: '添加输入字段' }));
    await userEvent.type(screen.getByLabelText('字段 2 路径'), 'customer');
    expect(screen.getByRole('button', { name: '应用输入声明' })).toBeDisabled();
    expect(screen.getByLabelText('字段 2 路径')).toHaveValue('customer');
  });

  it('preserves unsupported existing structures instead of silently normalizing away unknown fields', async () => {
    const onChange = vi.fn();
    const value = { ...declaration, future: { preserve: true } };
    render(<WorkflowStartInputEditor value={value} editable onChange={onChange} />);
    expect(screen.getByText(/原始配置已保留/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '应用输入声明' })).not.toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('keeps fields visible and disables editing in readonly mode', async () => {
    const onChange = vi.fn();
    render(<WorkflowStartInputEditor value={declaration} editable={false} onChange={onChange} />);
    expect(screen.getByLabelText('字段 1 路径')).toHaveValue('customer.name');
    expect(screen.getByLabelText('字段 1 路径')).toBeDisabled();
    expect(screen.queryByRole('button', { name: '应用输入声明' })).not.toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('retains pending path edits and focus across unrelated parent rerenders', async () => {
    const onChange = vi.fn();
    const view = render(<WorkflowStartInputEditor value={declaration} editable onChange={onChange} />);
    const input = screen.getByLabelText('字段 1 路径');
    input.focus();
    fireEvent.change(input, { target: { value: 'customer.pending' } });
    view.rerender(<WorkflowStartInputEditor value={structuredClone(declaration)} editable onChange={onChange} />);
    expect(screen.getByLabelText('字段 1 路径')).toBe(input);
    expect(input).toHaveValue('customer.pending');
    expect(input).toHaveFocus();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('updates only the START declaration while preserving unrelated node config', async () => {
    const node = testNode('START');
    node.config = { future: { keep: true }, inputDescription: '说明' };
    const onChange = vi.fn();
    render(<StartWorkflowNodeInspector node={node} editable onChange={onChange} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '启动输入模式' }), '无启动输入');
    await userEvent.click(screen.getByRole('button', { name: '应用输入声明' }));
    expect(onChange).toHaveBeenCalledWith({ config: { future: { keep: true }, inputDescription: '说明', startInput: { schemaVersion: 1, mode: 'EMPTY', fields: [] } } });
  });
});

describe('Condition strategy compatibility', () => {
  it('edits native builder fields without authoring a separate runtime strategy', async () => {
    const node = testNode('CONDITION');
    node.config = { condition: { schemaVersion: 1, mode: 'EXCLUSIVE', defaultPort: 'false', rules: [{
      ruleKey: 'amount', portKey: 'true', priority: 10, authoringMode: 'BUILDER',
      expression: { providerCode: 'AVIATOR', providerContractVersion: '1', dialectVersion: 'SAFE_V1' },
      builderDefinition: { field: 'input.amount', operator: 'GREATER_THAN', value: 100 }
    }] } };
    const onChange = vi.fn();
    render(<ConditionWorkflowNodeInspector node={node} editable onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('规则 1 比较值'), { target: { value: '200' } });
    expect(onChange).toHaveBeenCalledWith({ config: { condition: expect.objectContaining({ rules: [expect.objectContaining({ builderDefinition: { field: 'input.amount', operator: 'GREATER_THAN', value: 200 } })] }) } });
    expect(screen.queryByText(/当前运行时尚未支持/)).not.toBeInTheDocument();
  });

});

function testNode(type: 'START' | 'CONDITION') {
  const document: WorkflowDesignerDocument = { flowCode: 'test', flowName: 'Test', metadataScope: 'APP', flowMode: 'GRAPH', version: 1, status: 'DRAFT', nodes: [], edges: [], limits: {} };
  return createWorkflowDesignerNode(document, type, { x: 0, y: 0 });
}
