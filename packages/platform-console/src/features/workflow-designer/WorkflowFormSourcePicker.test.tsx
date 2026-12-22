import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { WorkflowFormSourcePicker } from './WorkflowFormSourcePicker';

const api = vi.hoisted(() => ({ listWorkflowTemplates: vi.fn(), getWorkflowTemplate: vi.fn() }));
vi.mock('../../shared/api/workflowTemplateApi', () => api);
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => ({ sessionVersion: 'session-1' }) }));

beforeEach(() => {
  api.listWorkflowTemplates.mockResolvedValue({ items: [
    { metadataScope: 'APP', flowCode: 'source', flowName: '资料收集', latestVersion: 3, latestStatus: 'DRAFT', publishedVersion: 2 },
    { metadataScope: 'APP', flowCode: 'other', flowName: '信息确认', latestVersion: 1, latestStatus: 'PUBLISHED', publishedVersion: 1 }
  ], total: 2, pageNo: 1, pageSize: 10 });
  api.getWorkflowTemplate.mockResolvedValue(sourceTemplate());
});
afterEach(() => { cleanup(); vi.clearAllMocks(); });

it('selects an exact published version, previews its fields and only applies the selected form definition', async () => {
  const onSelect = vi.fn();
  render(<WorkflowFormSourcePicker onSelect={onSelect} onClose={vi.fn()} />);
  fireEvent.click(await screen.findByRole('button', { name: '资料收集 · v2' }));
  expect(api.getWorkflowTemplate).toHaveBeenCalledWith('source', 2, 'APP');
  fireEvent.click(await screen.findByRole('button', { name: '选择 联系资料' }));
  expect(screen.getByLabelText('联系人姓名')).toBeDisabled();
  expect(screen.getByLabelText('联系日期')).toBeDisabled();
  expect(onSelect).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '使用此表单' }));
  expect(onSelect).toHaveBeenCalledWith({ viewCode: 'contact.form', form: sourceTemplate().nodes[0].config.form });
});

it('rejects a stale template response after another source is selected', async () => {
  let resolveFirst!: (value: WorkflowTemplateDetail) => void;
  api.getWorkflowTemplate.mockImplementationOnce(() => new Promise(resolve => { resolveFirst = resolve; }));
  api.getWorkflowTemplate.mockResolvedValueOnce({ ...sourceTemplate(), flowCode: 'other', version: 1,
    nodes: [{ ...sourceTemplate().nodes[0], nodeName: '新表单' }] });
  render(<WorkflowFormSourcePicker onSelect={vi.fn()} onClose={vi.fn()} />);
  fireEvent.click(await screen.findByRole('button', { name: '资料收集 · v2' }));
  fireEvent.click(screen.getByRole('button', { name: '信息确认 · v1' }));
  expect(await screen.findByRole('button', { name: '选择 新表单' })).toBeInTheDocument();
  await act(async () => resolveFirst(sourceTemplate()));
  expect(screen.queryByRole('button', { name: '选择 联系资料' })).not.toBeInTheDocument();
});

it('keeps the picker read only on a failed read and supports retry without applying stale configuration', async () => {
  api.getWorkflowTemplate.mockRejectedValueOnce(new Error('unavailable'));
  const onSelect = vi.fn();
  render(<WorkflowFormSourcePicker onSelect={onSelect} onClose={vi.fn()} />);
  fireEvent.click(await screen.findByRole('button', { name: '资料收集 · v2' }));
  expect(await screen.findByText('表单加载失败，请重试。')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '使用此表单' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '重试表单' }));
  await waitFor(() => expect(api.getWorkflowTemplate).toHaveBeenCalledTimes(2));
  expect(await screen.findByRole('button', { name: '选择 联系资料' })).toBeInTheDocument();
  expect(onSelect).not.toHaveBeenCalled();
});

function sourceTemplate(): WorkflowTemplateDetail {
  return { flowCode: 'source', flowName: '资料收集', metadataScope: 'APP', flowMode: 'GRAPH', version: 2, status: 'PUBLISHED',
    graphDefinition: { edges: [], limits: {}, designerPayload: {} }, nodes: [{
      nodeKey: 'contact', nodeName: '联系资料', nodeType: 'FORM', ownerType: 'CUSTOMER', viewCode: 'contact.form', sortNo: 10,
      required: true, nextRules: {}, actionSchema: {}, extension: {}, config: { form: {
        formCode: 'contact', schemaVersion: 1, fields: [
          { key: 'name', type: 'STRING', storage: 'CORE', label: '联系人姓名', required: true },
          { key: 'date', type: 'DATE', storage: 'CORE', label: '联系日期', required: false }
        ]
      } }
    }] };
}
