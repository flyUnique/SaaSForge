import userEvent from '@testing-library/user-event';
import { selectWorkflowOption } from './workflowSelectTestUtils';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { WorkflowParameterEditor } from './WorkflowParameterEditor';

const fields = [{ path: 'name', label: '公司名称', type: 'STRING', required: true, nullable: false },
  { path: 'count', label: '数量', type: 'NUMBER', required: false, nullable: false }];
const inputs = [
  { path: 'company', referenceKey: 'company', sourceNodeKey: 'start', sourcePort: 'next', type: 'STRING', required: true, nullable: false, available: true, argumentReference: true },
  { path: 'count', referenceKey: 'count', sourceNodeKey: 'start', sourcePort: 'next', type: 'NUMBER', required: true, nullable: false, available: true, argumentReference: true }
];
describe('WorkflowParameterEditor', () => {
  afterEach(cleanup);
  it('restores an unfinished fixed value even when the saved parameter was unset', async () => {
    render(<WorkflowParameterEditor fields={fields} inputs={[]} config={{}} editable onChange={vi.fn()}
      drafts={{ 'arguments.count': { raw: '1x', error: '请输入有效数字', parameterMode: 'fixed' } }} />);
    expect(screen.getByText('固定值')).toBeInTheDocument();
    expect(screen.getByLabelText('数量固定值')).toHaveValue('1x');
  });
  it('discards an abandoned mode draft when returning to the configured binding', async () => {
    const onDraftChange = vi.fn();
    render(<WorkflowParameterEditor fields={fields} inputs={inputs} config={{ argumentRefs: { count: 'count' } }} editable
      onChange={vi.fn()} onDraftChange={onDraftChange} drafts={{ 'arguments.count': { raw: '-', error: '请输入有效数字', parameterMode: 'fixed' } }} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '数量取值方式' }), '上游字段');
    expect(onDraftChange).toHaveBeenLastCalledWith('arguments.count', undefined);
    expect(screen.queryByLabelText('数量固定值')).not.toBeInTheDocument();
  });
  it('binds a compatible real input and can focus the named source', async () => {
    const onChange = vi.fn(), onFocusNode = vi.fn();
    const props = { fields, inputs, config: { arguments: { name: 'old', future: 1 } }, editable: true, onChange, onFocusNode, nodeNames: { start: '收集资料' } };
    const { rerender } = render(<WorkflowParameterEditor {...props} />);
    await selectWorkflowOption(screen.getByRole('combobox', { name: '公司名称取值方式' }), '上游字段');
    const reference = screen.getByRole('combobox', { name: '公司名称来源字段' });
    await userEvent.click(reference);
    await userEvent.hover(await screen.findByText('收集资料', { selector: '.ant-cascader-menu-item-content' }));
    const incompatible = await screen.findByText(/count.*类型不匹配/, { selector: '.ant-cascader-menu-item-content' });
    expect(incompatible.closest('li')).toHaveClass('ant-cascader-menu-item-disabled');
    await userEvent.keyboard('{Escape}');
    await userEvent.click(reference);
    await userEvent.type(reference, 'company');
    await userEvent.click(await screen.findByText((_, element) =>
      Boolean(element?.classList.contains('ant-cascader-menu-item-content') && element.textContent?.includes('收集资料 / company'))
    ));
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({ arguments: { future: 1 }, argumentRefs: { name: 'company' } }));
    rerender(<WorkflowParameterEditor {...props} config={onChange.mock.calls.at(-1)?.[0]} />);
    onChange.mockClear();
    await userEvent.click(screen.getByRole('combobox', { name: '公司名称来源字段' }));
    await userEvent.keyboard('{Escape}');
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '定位来源 收集资料' }));
    expect(onFocusNode).toHaveBeenCalledWith('start');
  });
  it('reports incomplete number input without silently saving an invalid or old value', async () => {
    const onChange = vi.fn(), onDraftChange = vi.fn();
    render(<WorkflowParameterEditor fields={fields} inputs={[]} config={{ arguments: { count: 1 } }} editable onChange={onChange} onDraftChange={onDraftChange} />);
    fireEvent.change(screen.getByLabelText('数量固定值'), { target: { value: '1x' } });
    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('请输入有效数字');
    expect(screen.getByLabelText('数量固定值')).toHaveAccessibleDescription('请输入有效数字');
    fireEvent.change(screen.getByLabelText('数量固定值'), { target: { value: '12' } });
    expect(screen.getByLabelText('数量固定值')).not.toHaveAttribute('aria-describedby');
    expect(onDraftChange).toHaveBeenNthCalledWith(1, 'arguments.count', expect.objectContaining({ raw: '1x', error: '请输入有效数字' }));
  });
  it('keeps stale and unknown parameters visible after changing capability schema', async () => {
    render(<WorkflowParameterEditor fields={fields} inputs={[]} config={{ arguments: { oldField: 'keep' }, argumentRefs: { name: 'missing' } }} editable onChange={vi.fn()} />);
    expect(screen.getByText('待修复的引用：missing', { selector: 'small' })).toBeInTheDocument();
    expect(screen.getByText(/旧参数.*oldField/)).toBeInTheDocument();
  });
  it('disables all editing for a published template', async () => {
    render(<WorkflowParameterEditor fields={fields} inputs={inputs} config={{}} editable={false} onChange={vi.fn()} />);
    expect(screen.getByRole('combobox', { name: '公司名称取值方式' })).toBeDisabled();
  });
});
