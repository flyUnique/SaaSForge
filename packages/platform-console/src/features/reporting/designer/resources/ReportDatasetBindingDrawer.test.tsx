import { renderWithDesign as render } from '../../../../test-support/renderWithDesign';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import { reportingApi, type ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { ReportDatasetBindingDrawer } from './ReportDatasetBindingDrawer';

describe('ReportDatasetBindingDrawer', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('retains a selection beyond the first 100 items after clearing a remote search', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const first = catalogDataset();
    const next = catalogDataset({ datasetVersionId: '201', datasetCode: 'LATE', inputParameters: [] });
    const page = { items: [first], pageNo: 1, pageSize: 100, total: 101, totalPages: 2, hasNext: true };
    const load = vi.spyOn(reportingApi, 'listCatalogDatasets').mockResolvedValue({ ...page, items: [next], totalPages: 1, total: 1, hasNext: false });
    render(<ReportDatasetBindingDrawer definition={definition()} catalogDatasets={[first]} catalogPage={page} open disabled={false} onClose={vi.fn()} onChange={onChange} />);
    await user.type(screen.getByRole('combobox', { name: '已发布数据集' }), 'LATE ONE');
    await user.click(await screen.findByText('LATE · v3', { selector: '.ant-select-item-option-content' }));
    expect(load).toHaveBeenCalledWith({ keyword: 'LATE ONE', pageNo: 1, pageSize: 100 });
    await user.type(screen.getByLabelText('数据集键'), 'late');
    await user.click(screen.getByRole('checkbox', { name: '字段 amount' }));
    await user.click(screen.getByRole('button', { name: '保存数据集' }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ datasets: [expect.objectContaining({ datasetVersionId: '201' })] }));
  });

  it('keeps invalid Dataset input guarded until the user explicitly discards it', async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    const onEditingChange = vi.fn();
    render(<ReportDatasetBindingDrawer definition={definition()} catalogDatasets={[catalogDataset()]} open disabled={false} onClose={onClose} onChange={vi.fn()} onEditingChange={onEditingChange} />);
    await user.type(screen.getByLabelText('数据集键'), 'unapplied');
    await user.click(screen.getByRole('button', { name: '保存数据集' }));
    expect(await screen.findByText('请选择已发布数据集')).toBeInTheDocument();
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.click(within(screen.getByRole('dialog', { name: '新增数据集' })).getByRole('button', { name: /取\s*消/ }));
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByText('放弃未保存的修改？')).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByLabelText('数据集键')).toHaveValue('unapplied');
    await user.click(within(screen.getByRole('dialog', { name: '新增数据集' })).getByRole('button', { name: '关闭' }));
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
  });

  it('explains how to make a Dataset available before a report can bind it', () => {
    render(<ReportDatasetBindingDrawer definition={definition()} catalogDatasets={[]} open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);

    expect(screen.getByText('当前没有可绑定的已发布数据集')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '前往数据集' })).toHaveAttribute('href', '/platform/bi/datasets');
    expect(screen.getByRole('button', { name: '保存数据集' })).toBeDisabled();
  });

  it('saves a pinned Dataset binding with public parameter, selected fields, sorting, uniqueness, and row cap', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportDatasetBindingDrawer definition={definition()} catalogDatasets={[catalogDataset()]} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await selectOption(user, '已发布数据集', 'SALES · v3');
    await user.type(screen.getByLabelText('数据集键'), 'sales');
    await user.type(screen.getByLabelText('参数 report_region'), 'PARAM(region)');
    await user.click(screen.getByRole('checkbox', { name: '字段 amount' }));
    await user.click(screen.getByRole('checkbox', { name: '字段 customer' }));
    await selectOption(user, '排序字段', 'amount');
    await selectOption(user, '排序方向', '降序');
    await user.click(screen.getByRole('button', { name: '添加排序' }));
    await user.click(screen.getByRole('checkbox', { name: '唯一字段 customer' }));
    await user.clear(screen.getByLabelText('最大行数'));
    await user.type(screen.getByLabelText('最大行数'), '75');
    await user.click(screen.getByRole('button', { name: '保存数据集' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      datasets: [{
        datasetKey: 'sales', datasetVersionId: '101', maximumRows: 75,
        parameterBindings: { report_region: { type: 'PARAM_REF', parameterKey: 'region' } },
        selectedFields: ['amount', 'customer'], orderBy: [{ fieldKey: 'amount', direction: 'DESC' }], uniqueLookupFields: ['customer']
      }]
    }));
  });

  it('keeps the drawer open with required, row-cap, and duplicate-sort errors', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportDatasetBindingDrawer definition={definition()} catalogDatasets={[catalogDataset()]} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await selectOption(user, '已发布数据集', 'SALES · v3');
    await user.type(screen.getByLabelText('数据集键'), 'sales');
    await selectOption(user, '排序字段', 'amount');
    await user.click(screen.getByRole('button', { name: '添加排序' }));
    await user.click(screen.getByRole('button', { name: '添加排序' }));
    await user.clear(screen.getByLabelText('最大行数'));
    await user.type(screen.getByLabelText('最大行数'), '101');
    await user.click(screen.getByRole('button', { name: '保存数据集' }));

    expect((await screen.findAllByText(/必填参数 report_region/)).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/最大行数不能超过目录上限 100/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/排序字段 amount 重复/).length).toBeGreaterThan(0);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('shows stale fields and bindings as repair errors when the selected catalog changes', async () => {
    const user = userEvent.setup();
    render(<ReportDatasetBindingDrawer
      definition={definition({ datasets: [{ datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100, parameterBindings: { retired_filter: { type: 'LITERAL', value: { type: 'TEXT', value: 'old' } } }, selectedFields: ['retired_amount'], orderBy: [], uniqueLookupFields: [] }] })}
      datasetKey="sales" catalogDatasets={[catalogDataset(), catalogDataset({ datasetVersionId: '102', revisionNo: 4, outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }], inputParameters: [] })]}
      open disabled={false} onClose={vi.fn()} onChange={vi.fn()}
    />);

    await selectOption(user, '已发布数据集', 'SALES · v4');

    expect(await screen.findByText(/字段 retired_amount 不在当前 Dataset 目录中/)).toBeInTheDocument();
    expect(screen.getByText(/参数 retired_filter 不在当前 Dataset 目录中/)).toBeInTheDocument();
  });

  it('keeps historical fields read-only until explicitly choosing a published replacement', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportDatasetBindingDrawer
      definition={definition({ datasets: [{ datasetKey: 'sales', datasetVersionId: '101', maximumRows: 100, parameterBindings: {}, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [] }] })}
      datasetKey="sales" catalogDatasets={[{ ...catalogDataset(), boundOnly: true }, catalogDataset({ datasetVersionId: '102', revisionNo: 4, inputParameters: [] })]}
      open disabled={false} onClose={vi.fn()} onChange={onChange}
    />);
    expect(screen.getByLabelText('数据集键')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存数据集' })).toBeDisabled();
    await selectOption(user, '已发布数据集', 'SALES · v4');
    expect(onChange).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '保存数据集' }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      datasets: [expect.objectContaining({ datasetKey: 'sales', datasetVersionId: '102', selectedFields: ['amount'] })]
    }));
  });

  it('shows archived pinned IDs and blocks destructive edits when catalog metadata is unavailable', () => {
    render(<ReportDatasetBindingDrawer
      definition={definition({ datasets: [{ datasetKey: 'sales', datasetVersionId: 'archived-101', maximumRows: 100, parameterBindings: {}, selectedFields: ['legacy'], orderBy: [], uniqueLookupFields: [] }] })}
      datasetKey="sales" catalogDatasets={[]} open disabled={false} onClose={vi.fn()} onChange={vi.fn()}
    />);

    expect(screen.getByText('已固定版本：archived-101')).toBeInTheDocument();
    expect(screen.getByText(/目录元数据不可用，已阻止破坏性编辑/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '保存数据集' })).toBeDisabled();
  });

  it('rejects a stable Dataset ID without a pinned version', () => {
    const onChange = vi.fn();
    render(<ReportDatasetBindingDrawer
      definition={definition({ datasets: [{ datasetKey: 'sales', datasetId: '10', datasetVersionId: null, maximumRows: 100, parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [] } as unknown as ReportDefinitionPayload['datasets'][number]] })}
      datasetKey="sales" catalogDatasets={[catalogDataset({ inputParameters: [] })]} open disabled={false} onClose={vi.fn()} onChange={onChange}
    />);

    expect(screen.getByRole('combobox', { name: '已发布数据集' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存数据集' })).toBeDisabled();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('keeps stale selected and unique fields visible until the author explicitly removes them', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportDatasetBindingDrawer
      definition={definition({ datasets: [{ datasetKey: 'sales', datasetVersionId: '102', maximumRows: 100, parameterBindings: {}, selectedFields: ['retired_amount'], orderBy: [], uniqueLookupFields: ['retired_amount'] }] })}
      datasetKey="sales" catalogDatasets={[catalogDataset({ datasetVersionId: '102', revisionNo: 4, inputParameters: [], outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }] })]}
      open disabled={false} onClose={vi.fn()} onChange={onChange}
    />);

    await user.click(screen.getByRole('button', { name: '移除选择字段 retired_amount' }));
    await user.click(screen.getByRole('button', { name: '移除唯一字段 retired_amount' }));
    await user.click(screen.getByRole('button', { name: '保存数据集' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      datasets: [expect.objectContaining({ selectedFields: [], uniqueLookupFields: [] })]
    }));
  });
});

async function selectOption(user: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await user.click(screen.getByRole('combobox', { name: label }));
  await user.click(await screen.findByTitle(option));
}

function catalogDataset(overrides: Partial<ReportCatalogDataset> = {}): ReportCatalogDataset {
  return {
    datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3,
    contentDigest: 'a'.repeat(64), maximumRows: 100,
    inputParameters: [{ parameterKey: 'report_region', valueType: 'TEXT', required: true }],
    outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }, { fieldKey: 'customer', valueType: 'TEXT' }], ...overrides
  };
}

function definition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title: '测试报表',
    parameters: [{ parameterKey: 'region', valueType: 'TEXT', required: true }],
    datasets: [], workbook: { sheets: [] }, resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai', locale: 'zh-CN', ...overrides
  };
}
