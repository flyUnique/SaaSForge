import { selectWorkflowOption } from './workflowSelectTestUtils';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { WorkflowEdgeInspector } from './WorkflowEdgeInspector';
const edge = { edgeKey: 'e', sourceNodeKey: 'start', sourcePort: 'next', targetNodeKey: 'tool', inputMapping: {} };
const nodes = [{ nodeKey: 'start', nodeName: '收集资料', ports: [{ portKey: 'next', label: '继续' }] }, { nodeKey: 'tool', nodeName: '查询公司', ports: [] }];
const field = { path: 'name', label: '公司名称', type: 'STRING' as const, required: true, nullable: false, enumValues: [] };
const contract = { ...edge, sourceFields: [field], targetFields: [field], available: true, runtimeAvailable: true, testModes: [] };
describe('WorkflowEdgeInspector', () => {
  afterEach(cleanup);
  it('edits a mapping in backend grammar and retains unrecognized entries', async () => {
    const onChange = vi.fn();
    const { rerender } = render(<WorkflowEdgeInspector edge={{ ...edge, inputMapping: { legacy: { future: 1 } } }} nodes={nodes} contract={contract} editable onChange={onChange} />);
    expect(screen.getByText('收集资料')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '添加字段映射' }));
    await selectWorkflowOption(screen.getByRole('combobox', { name: '新映射目标字段' }), '公司名称');
    await selectWorkflowOption(screen.getByRole('combobox', { name: '新映射来源字段' }), '公司名称');
    fireEvent.click(screen.getByRole('button', { name: '确认字段映射' }));
    expect(onChange).toHaveBeenLastCalledWith({ inputMapping: { legacy: { future: 1 }, name: { source: '$.name', required: true } } });
    rerender(<WorkflowEdgeInspector edge={{ ...edge, inputMapping: onChange.mock.calls.at(-1)?.[0].inputMapping }} nodes={nodes} contract={contract} editable onChange={onChange} />);
    fireEvent.click(screen.getByRole('button', { name: '删除映射 name' }));
    expect(onChange).toHaveBeenLastCalledWith({ inputMapping: { legacy: { future: 1 } } });
  });
  it('shows unavailable execution explicitly and does not claim a sample mapping is active', async () => {
    render(<WorkflowEdgeInspector edge={edge} nodes={nodes} contract={{ ...contract, runtimeAvailable: false, unavailableReason: '运行尚未支持字段映射' }} editable onChange={vi.fn()} />);
    expect(screen.getByText('运行尚未支持字段映射')).toBeInTheDocument();
  });
});
