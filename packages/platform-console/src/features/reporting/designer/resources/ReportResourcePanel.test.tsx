import { renderWithDesign as render } from '../../../../test-support/renderWithDesign';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import { ReportResourcePanel } from './ReportResourcePanel';

describe('ReportResourcePanel', () => {
  afterEach(cleanup);
  it.each([
    ['新增参数', '参数键'], ['新增数据集', '数据集键'], ['新增结果槽位', '槽位键']
  ])('reports unapplied %s inputs to the parent until discard', async (label, field) => {
    const user = userEvent.setup();
    const onEditingChange = vi.fn();
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition()} catalogDatasets={[catalogDataset()]} rendererCatalog={[]} disabled={false} onChange={onChange} onEditingChange={onEditingChange} />);
    await user.click(screen.getByRole('button', { name: label }));
    await user.type(await screen.findByLabelText(field), 'unapplied');
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.click(within(screen.getByRole('dialog', { name: label })).getByRole('button', { name: /取\s*消/ }));
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: label })).not.toBeInTheDocument());
    expect(onEditingChange).toHaveBeenLastCalledWith(false);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('keeps the parent guard active when a resource closes while Renderer JSON remains unapplied', async () => {
    const user = userEvent.setup();
    const onEditingChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition({ presentation: {
      viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {}
    } })} catalogDatasets={[]} rendererCatalog={[{
      rendererKey: 'operation_summary', contractVersion: 'v1', displayName: '经营日报', requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {}
    }]} disabled={false} onChange={vi.fn()} onEditingChange={onEditingChange} />);
    await user.click(screen.getByRole('button', { name: /新增 Renderer 配置/ }));
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.click(screen.getByRole('button', { name: '新增参数' }));
    await user.type(await screen.findByLabelText('参数键'), 'unapplied');
    await user.click(within(screen.getByRole('dialog', { name: '新增参数' })).getByRole('button', { name: /取\s*消/ }));
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '新增参数' })).not.toBeInTheDocument());
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.type(screen.getByLabelText('Renderer 配置键 1'), 'layout');
    await user.type(screen.getByLabelText('Renderer 配置值 1'), 'compact');
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    expect(onEditingChange).toHaveBeenLastCalledWith(false);
  });
  it('adds a DATE parameter with a typed default', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition()} catalogDatasets={[]} rendererCatalog={[]} disabled={false} onChange={onChange} />);

    await user.click(screen.getByRole('button', { name: '新增参数' }));
    await user.type(await screen.findByLabelText('参数键'), 'cutoff');
    await selectOption(user, '参数类型', '日期');
    await user.type(screen.getByLabelText('参数默认值'), '2026-09-01');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      parameters: [expect.objectContaining({
        parameterKey: 'cutoff', valueType: 'DATE', defaultValue: { type: 'DATE', value: '2026-09-01' }
      })]
    }));
  });

  it('rejects duplicate parameter keys before changing the definition', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition({ parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false }] })} catalogDatasets={[]} rendererCatalog={[]} disabled={false} onChange={onChange} />);

    await user.click(screen.getByRole('button', { name: '新增参数' }));
    await user.type(await screen.findByLabelText('参数键'), 'cutoff');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(await screen.findByText('资源键 cutoff 已存在')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('names the draft resource before removal and leaves it intact on cancel', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const definition = emptyDefinition({ parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false }] });
    render(<ReportResourcePanel definition={definition} catalogDatasets={[]} rendererCatalog={[]} disabled={false} onChange={onChange} />);
    const remove = screen.getByRole('button', { name: '删除参数 cutoff' });
    await user.click(remove);
    await waitFor(() => expect(screen.getByRole('dialog', { name: '删除参数“cutoff”？' })).toBeVisible());
    expect(onChange).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: /取\s*消/ }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '删除参数“cutoff”？' })).toBeNull());
    expect(onChange).not.toHaveBeenCalled();
    await user.click(remove);
    await user.click(await screen.findByRole('button', { name: '确认删除' }));
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange).toHaveBeenCalledWith({ ...definition, parameters: [] });
  });

  it('lists reference locations and keeps parameter data when deletion is blocked', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false }],
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: { date: { type: 'PARAM_REF', parameterKey: 'cutoff' } }, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }]
    })} catalogDatasets={[catalogDataset()]} rendererCatalog={[]} disabled={false} onChange={onChange} />);

    await user.click(screen.getByRole('button', { name: '删除参数 cutoff' }));

    expect(await screen.findByText(/引用了参数 cutoff/)).toBeInTheDocument();
    expect(screen.queryByText('确认删除')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '定位数据集 sales' }));
    expect(await screen.findByRole('dialog', { name: '编辑数据集' })).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByText('cutoff')).toBeInTheDocument();
  });

  it('renders Dataset and Slot resources as read-only lists', () => {
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      resultSlots: [{ slotKey: 'total', type: 'SCALAR', cellKey: 'total_cell' }]
    })} catalogDatasets={[]} rendererCatalog={[]} disabled={false} onChange={vi.fn()} />);

    expect(within(screen.getByLabelText('数据集')).getByText('数据集')).toBeInTheDocument();
    expect(screen.getByText('sales')).toBeInTheDocument();
    expect(screen.getByText('结果槽位')).toBeInTheDocument();
    expect(screen.getByText('total')).toBeInTheDocument();
  });

  it('opens Dataset creation and blocks deleting a referenced Dataset', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      workbook: { sheets: [{ sheetKey: 'summary', title: 'Summary', mergedRanges: [], repeatRegions: [{ regionKey: 'lines', datasetKey: 'sales', rowAlias: 'line', itemBand: { startRowIndex: 0, endRowIndex: 0 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN' }], cells: [] }] }
    })} catalogDatasets={[catalogDataset()]} rendererCatalog={[]} disabled={false} onChange={onChange} />);

    await user.click(screen.getByRole('button', { name: '新增数据集' }));
    expect(await screen.findByRole('dialog', { name: '新增数据集' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /取/ }));
    await user.click(screen.getByRole('button', { name: '删除数据集 sales' }));

    expect(await screen.findByText(/引用了数据集 sales/)).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('renders Dataset repair errors alongside unused-resource warnings', () => {
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: ['retired_amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }]
    })} catalogDatasets={[catalogDataset()]} rendererCatalog={[]} disabled={false} onChange={vi.fn()} />);

    expect(screen.getByText('数据集 sales 未被引用')).toBeInTheDocument();
    expect(screen.getByText('字段 retired_amount 不在当前 Dataset 目录中')).toBeInTheDocument();
  });

  it('blocks deletion of an unavailable pinned Dataset even when it has no graph references', () => {
    const onChange = vi.fn();
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: 'archived-101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }]
    })} catalogDatasets={[]} rendererCatalog={[]} disabled={false} onChange={onChange} />);

    expect(screen.getByRole('button', { name: '删除数据集 sales' })).toBeDisabled();
    expect(screen.getByText('数据集 sales 已固定版本 archived-101 的目录元数据不可用，无法安全编辑或删除')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('blocks stable Dataset IDs that lack a pinned version', async () => {
    const user = userEvent.setup();
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetId: '10', datasetVersionId: null, parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 } as unknown as ReportDefinitionPayload['datasets'][number]]
    })} catalogDatasets={[catalogDataset()]} rendererCatalog={[]} disabled={false} onChange={vi.fn()} />);

    expect(screen.getByRole('button', { name: '删除数据集 sales' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: '编辑数据集 sales' }));
    expect(await screen.findByRole('combobox', { name: '已发布数据集' })).toBeDisabled();
  });

  it('disables parameter actions in read-only mode', () => {
    render(<ReportResourcePanel definition={emptyDefinition({ parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false }] })} catalogDatasets={[]} rendererCatalog={[]} disabled onChange={vi.fn()} />);

    expect(screen.getByRole('button', { name: '新增参数' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '编辑参数 cutoff' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '删除参数 cutoff' })).toBeDisabled();
  });

  it('aggregates Slot graph, renderer, Dataset, unused and structured backend diagnostics, then routes a backend Slot issue', async () => {
    const user = userEvent.setup();
    render(<ReportResourcePanel definition={emptyDefinition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: ['missing'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      resultSlots: [{ slotKey: 'summary', type: 'SCALAR', cellKey: 'missing_cell' }],
      presentation: { viewType: 'CUSTOM', rendererKey: 'summary', rendererContractVersion: 'v1', rendererConfig: {} }
    })} catalogDatasets={[catalogDataset()]} rendererCatalog={[{
      rendererKey: 'summary', contractVersion: 'v1', displayName: '汇总', requiredSlots: [{ slotKey: 'table', slotType: 'TABLE' }], optionalSlots: [], capabilities: ['SCREEN'], configSchema: {}, defaultConfig: {}
    }]} disabled={false} validationIssues={[{
      code: 'REPORT_SLOT_BACKEND_INVALID', message: 'ignored text', location: 'resultSlots/summary/cellKey', logicalPath: ['resultSlots', 'summary', 'cellKey']
    }]} onChange={vi.fn()} />);

    expect(screen.getByText('单元格 missing_cell 不存在')).toBeInTheDocument();
    expect(screen.getByText('缺少 Slot table')).toBeInTheDocument();
    expect(screen.getByText('字段 missing 不在当前 Dataset 目录中')).toBeInTheDocument();
    expect(screen.getByText('REPORT_SLOT_BACKEND_INVALID · resultSlots/summary/cellKey')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '定位 REPORT_SLOT_BACKEND_INVALID resultSlots/summary/cellKey' }));
    expect(await screen.findByRole('dialog', { name: '编辑结果槽位' })).toBeInTheDocument();
  });

  it('mounts result view as the fourth resource group and de-duplicates renderer config diagnostics', () => {
    render(<ReportResourcePanel definition={emptyDefinition({
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'WIDE', showSlotTitles: true, emptyText: '无', tablePageSize: 20 }
      }
    })} catalogDatasets={[]} rendererCatalog={[rendererV2()]} disabled={false} onChange={vi.fn()} />);

    expect(screen.getByLabelText('结果视图配置')).toBeInTheDocument();
    expect(screen.getAllByText(/值不在允许范围内/)).toHaveLength(2);
  });
});

async function selectOption(user: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await user.click(screen.getByRole('combobox', { name: label }));
  await user.click(await screen.findByText(option));
}

function emptyDefinition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '测试报表',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN',
    ...overrides
  };
}

function catalogDataset() {
  return {
    datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3,
    contentDigest: 'a'.repeat(64), maximumRows: 100, inputParameters: [], outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }]
  };
}

function rendererV2(): ReportRendererCatalogItem {
  return {
    rendererKey: 'operation_summary', contractVersion: 'v2', displayName: '经营日报', requiredSlots: [], optionalSlots: [], capabilities: ['SCREEN', 'PRINT'],
    configSchema: {
      type: 'object', required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'], additionalProperties: false,
      properties: {
        density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
        showSlotTitles: { type: 'boolean' }, emptyText: { type: 'string' }, tablePageSize: { type: 'integer' }
      }
    },
    defaultConfig: { density: 'COMFORTABLE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
  };
}
