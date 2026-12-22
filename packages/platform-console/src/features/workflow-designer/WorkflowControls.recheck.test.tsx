import { WorkflowFieldDraftContext } from './WorkflowFieldDraftContext';
import { InstantField } from './inspectors/InstantField';
import { WorkflowNodeInspector } from './WorkflowNodeInspector';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { SelectField } from './inspectors/WorkflowInspectorFields';
import { DurationField } from './inspectors/DurationField';
import { WorkflowStartInputEditor } from './WorkflowStartInputEditor';
afterEach(cleanup);
it('presents empty inspector references as a named full-width standard selector', async () => {
  const view = render(<SelectField label="来源引用" value="" options={[]} onChange={vi.fn()} />);
  expect(view.container.querySelector('select')).toBeNull();
  const input = screen.getByRole('combobox', { name: '来源引用' });
  expect(input.closest('.ant-select')).toHaveStyle({ width: '100%' });
  await userEvent.click(input);
  await waitFor(() => expect(screen.getByText('暂无可选项')).toBeVisible());
});
it('changes duration units by keyboard without changing persisted seconds and retains invalid text', async () => {
  const onChange = vi.fn();
  render(<DurationField label="等待时长" value={86400} onChange={onChange} />);
  const unit = screen.getByRole('combobox', { name: '等待时长单位' });
  await userEvent.click(unit);
  await waitFor(() => expect(unit).toHaveAttribute('aria-expanded', 'true'));
  unit.focus();
  fireEvent.keyDown(unit, { key: 'ArrowUp', code: 'ArrowUp', keyCode: 38, which: 38 });
  fireEvent.keyDown(unit, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13 });
  expect(screen.getByLabelText('等待时长')).toHaveValue('24');
  expect(onChange).not.toHaveBeenCalled();
  const input = screen.getByLabelText('等待时长');
  await userEvent.clear(input); onChange.mockClear();
  await userEvent.type(input, 'invalid');
  expect(input).toHaveValue('invalid');
  expect(onChange).not.toHaveBeenCalled();
  expect(screen.getByRole('alert')).toHaveTextContent('原时长配置已保留');
  expect(unit).toBeDisabled();
});
it('disables every declaration control in readonly mode including list element type', () => {
  render(<WorkflowStartInputEditor editable={false} onChange={vi.fn()} value={{ schemaVersion: 1, mode: 'DECLARED', fields: [{ path: 'items', type: 'LIST', elementType: 'STRING', required: true, nullable: false }] }} />);
  for (const control of screen.getAllByRole('combobox')) expect(control).toBeDisabled();
  expect(screen.getByRole('checkbox', { name: '字段 1 必填' })).toBeDisabled();
});

it('persists the selected local calendar time as the corresponding UTC instant', async () => {
  const onChange = vi.fn();
  const saved = '2026-10-02T12:34:56+08:00';
  render(<InstantField label="恢复时间" fieldPath="wait.until" value={saved} onChange={onChange} />);
  await userEvent.click(screen.getByLabelText('恢复时间'));
  await userEvent.click(await screen.findByTitle('2026-10-03'));
  await userEvent.click(screen.getByRole('button', { name: 'OK' }));
  const local = new Date(saved);
  local.setDate(3);
  expect(onChange).toHaveBeenLastCalledWith(local.toISOString());
});

it('retains the saved instant when a required date is cleared', async () => {
  const onChange = vi.fn();
  const view = render(<InstantField label="截止时间" fieldPath="deadline.at" value="2026-10-02T12:34:56Z" onChange={onChange} />);
  await userEvent.click(view.container.querySelector('.ant-picker-clear')!);
  expect(onChange).not.toHaveBeenCalled();
  expect(screen.getByLabelText('截止时间')).toHaveValue('');
  expect(screen.getByRole('alert')).toHaveTextContent('原时间配置已保留');
});

it.each(['CONDITION', 'END'] as const)('disables all nested standard controls in a readonly %s inspector', type => {
  const node = createWorkflowDesignerNode({ flowCode: 'readonly', flowName: 'Readonly', metadataScope: 'APP', flowMode: 'GRAPH', version: 1, status: 'PUBLISHED', nodes: [], edges: [], limits: {} }, type, { x: 0, y: 0 });
  if (type === 'END') node.config = { end: { mode: 'CUSTOM', fields: [{ name: 'output', type: 'BOOLEAN', source: 'CONSTANT', value: true }] } };
  const view = render(<WorkflowNodeInspector node={node} editable={false} onChange={vi.fn()} />);
  for (const selector of view.container.querySelectorAll('.ant-select')) expect(selector).toHaveClass('ant-select-disabled');
  for (const control of screen.getAllByRole('combobox')) expect(control).toBeDisabled();
});

it('preserves an invalid typed calendar draft after blur without replacing its saved instant', async () => {
  const onChange = vi.fn();
  const onDraftChange = vi.fn();
  render(<WorkflowFieldDraftContext.Provider value={{ onChange: onDraftChange }}><InstantField label="恢复日期" fieldPath="wait.until" value="2026-10-02T12:34:56Z" onChange={onChange} /></WorkflowFieldDraftContext.Provider>);
  const input = screen.getByLabelText('恢复日期');
  await userEvent.clear(input);
  await userEvent.type(input, 'not-a-date');
  await userEvent.tab();
  expect(onChange).not.toHaveBeenCalled();
  expect(onDraftChange).toHaveBeenLastCalledWith('wait.until', expect.objectContaining({ raw: 'not-a-date' }));
  expect(input).toHaveValue('not-a-date');
});
