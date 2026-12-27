import { renderWithDesign as render } from '../../../../test-support/renderWithDesign';
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import { ReportResultSlotDrawer } from './ReportResultSlotDrawer';

describe('ReportResultSlotDrawer', () => {
  afterEach(cleanup);

  it('guards incomplete Slot edits on Escape and preserves them when discard is cancelled', async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    const onEditingChange = vi.fn();
    render(<ReportResultSlotDrawer definition={definition()} catalogDatasets={[]} open disabled={false} onClose={onClose} onChange={vi.fn()} onEditingChange={onEditingChange} />);
    await user.type(screen.getByLabelText('槽位键'), 'unapplied');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));
    expect(screen.getByRole('combobox', { name: '单元格' })).toHaveFocus();
    expect(screen.getByRole('combobox', { name: '单元格' })).toHaveAccessibleDescription('请选择单元格');
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    fireEvent.keyDown(screen.getByRole('dialog', { name: '新增结果槽位' }), { key: 'Escape', keyCode: 27, which: 27 });
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByText('放弃未保存的修改？')).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByLabelText('槽位键')).toHaveValue('unapplied');
    await user.click(within(screen.getByRole('dialog', { name: '新增结果槽位' })).getByRole('button', { name: /取\s*消/ }));
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
  });

  it('creates a SCALAR Slot with exactly its Cell source', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderDrawer(onChange);

    await user.type(screen.getByLabelText('槽位键'), 'total');
    await user.click(screen.getByRole('combobox', { name: 'Slot 类型' }));
    await selectDropdownOption(user, '标量');
    await user.click(screen.getByRole('combobox', { name: '单元格' }));
    await selectDropdownOption(user, 'total_cell');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      resultSlots: [{ slotKey: 'total', type: 'SCALAR', cellKey: 'total_cell' }]
    }));
  });

  it('switches TABLE sources exclusively and saves only the selected source field', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderDrawer(onChange);

    await user.type(screen.getByLabelText('槽位键'), 'sales_table');
    await user.click(screen.getByRole('combobox', { name: 'Slot 类型' }));
    await selectDropdownOption(user, '表格');
    await user.click(screen.getByRole('radio', { name: '数据集' }));
    await user.click(screen.getByRole('combobox', { name: '数据集来源' }));
    await selectDropdownOption(user, 'sales');
    await user.click(screen.getByRole('radio', { name: '重复区域' }));
    expect(screen.queryByRole('combobox', { name: '数据集来源' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: '重复区域来源' }));
    await selectDropdownOption(user, 'lines');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      resultSlots: [{ slotKey: 'sales_table', type: 'TABLE', regionKey: 'lines' }]
    }));
  });

  it('creates a CELL_RANGE Slot from two existing Cells', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderDrawer(onChange);

    await user.type(screen.getByLabelText('槽位键'), 'summary_range');
    await user.click(screen.getByRole('combobox', { name: 'Slot 类型' }));
    await selectDropdownOption(user, '单元格范围');
    await choose(user, '起始单元格', 'total_cell');
    await choose(user, '结束单元格', 'end_cell');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      resultSlots: [{ slotKey: 'summary_range', type: 'CELL_RANGE', startCellKey: 'total_cell', endCellKey: 'end_cell' }]
    }));
  });

  it('offers CELL_RANGE end cells only from the start sheet and clears an incompatible end after start changes', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderDrawer(onChange, twoSheetDefinition());

    await user.type(screen.getByLabelText('槽位键'), 'summary_range');
    await choose(user, 'Slot 类型', '单元格范围');
    await choose(user, '起始单元格', 'total_cell');
    await user.click(screen.getByRole('combobox', { name: '结束单元格' }));
    const activeDropdown = document.querySelector<HTMLElement>('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
    expect(activeDropdown).not.toBeNull();
    expect(within(activeDropdown!).getByTitle('end_cell')).toBeInTheDocument();
    expect(within(activeDropdown!).queryByTitle('detail_cell')).not.toBeInTheDocument();
    await selectDropdownOption(user, 'end_cell');

    await choose(user, '起始单元格', 'detail_cell');
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(screen.getByRole('combobox', { name: '结束单元格' })).toHaveFocus();
    expect(screen.getByRole('combobox', { name: '结束单元格' })).toHaveAccessibleDescription('请选择结束单元格');
    expect(onChange).not.toHaveBeenCalled();
  });

  it('enables CHART columns only after selecting a TABLE source and requires a dimension and measure', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderDrawer(onChange, definition({ resultSlots: [{ slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' }] }));

    await user.type(screen.getByLabelText('槽位键'), 'sales_chart');
    await user.click(screen.getByRole('combobox', { name: 'Slot 类型' }));
    await selectDropdownOption(user, '图表');
    expect(screen.getByRole('combobox', { name: '图表维度列' })).toBeDisabled();
    await choose(user, '图表表格来源', 'sales_table');
    expect(screen.getByRole('combobox', { name: '图表维度列' })).toBeEnabled();
    await choose(user, '图表维度列', 'region');
    await user.click(screen.getByRole('checkbox', { name: '图表度量列 amount' }));
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      resultSlots: [{ slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' }, {
        slotKey: 'sales_chart', type: 'CHART', chartSpec: { tableSlotKey: 'sales_table', dimensionColumnKey: 'region', measureColumnKeys: ['amount'] }
      }]
    }));
  });

  it('blocks a type change that would break another slot and focuses cyclic source selections', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResultSlotDrawer definition={definition({
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'copy', type: 'TABLE', sourceSlotKey: 'sales_table' }
      ]
    })} slotKey="sales_table" catalogDatasets={[catalog()]} open disabled={false} onClose={vi.fn()} onChange={onChange} />);
    await user.click(screen.getByRole('radio', { name: '来源 Slot' }));
    await choose(user, '来源 Slot', 'copy');
    const save = screen.getByRole('button', { name: '保存结果槽位' });
    await user.click(save);
    expect(screen.getByRole('combobox', { name: '来源 Slot' })).toHaveAccessibleDescription(/循环引用/);
    expect(screen.getByRole('combobox', { name: '来源 Slot' })).toHaveFocus();
    await choose(user, 'Slot 类型', '标量');
    await choose(user, '单元格', 'total_cell');
    await user.click(save);
    expect(screen.getByLabelText('槽位键')).toHaveAccessibleDescription(/表格 Slot 来源 sales_table 不存在或类型不兼容/);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('keeps stale CHART columns visible and refuses to save them after a TABLE contract changes', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportResultSlotDrawer definition={definition({
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: ['amount'], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
      resultSlots: [
        { slotKey: 'sales_table', type: 'TABLE', datasetKey: 'sales' },
        { slotKey: 'sales_chart', type: 'CHART', chartSpec: { tableSlotKey: 'sales_table', dimensionColumnKey: 'region', measureColumnKeys: ['legacy'] } },
        { slotKey: 'next_chart', type: 'CHART', chartSpec: { tableSlotKey: 'sales_table', dimensionColumnKey: 'region', measureColumnKeys: ['old'] } }
      ]
    })} slotKey="sales_chart" catalogDatasets={[catalog()]} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    expect(screen.getByText('图表维度列 region 不在表格 Slot sales_table 中')).toBeInTheDocument();
    expect(screen.getByText('图表度量列 legacy 不在表格 Slot sales_table 中')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));

    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByRole('combobox', { name: '图表维度列' })).toHaveFocus();
    await choose(user, '图表维度列', 'amount');
    expect(screen.queryByText('图表维度列 region 不在表格 Slot sales_table 中')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));
    const legacy = screen.getByRole('checkbox', { name: '图表度量列 legacy' });
    expect(legacy).toHaveFocus();
    await user.click(legacy);
    expect(screen.queryByText('图表度量列 legacy 不在表格 Slot sales_table 中')).not.toBeInTheDocument();
    const amount = screen.getByRole('checkbox', { name: '图表度量列 amount' });
    await waitFor(() => expect(amount).toHaveFocus());
    await user.click(amount);
    await user.click(screen.getByRole('button', { name: '保存结果槽位' }));
    expect(onChange.mock.calls[0][0].resultSlots[2].chartSpec.measureColumnKeys).toEqual(['old']);
    expect(onChange.mock.calls[0][0].resultSlots[1].chartSpec).toEqual({
      tableSlotKey: 'sales_table', dimensionColumnKey: 'amount', measureColumnKeys: ['amount']
    });
  });
});

function renderDrawer(onChange: ReturnType<typeof vi.fn>, value = definition()) {
  render(<ReportResultSlotDrawer definition={value} catalogDatasets={[catalog()]} open disabled={false} onClose={vi.fn()} onChange={onChange} />);
}

async function choose(user: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await user.click(screen.getByRole('combobox', { name: label }));
  await selectDropdownOption(user, option);
}

async function selectDropdownOption(user: ReturnType<typeof userEvent.setup>, option: string) {
  const options = await screen.findAllByTitle(option);
  await user.click(options.at(-1)!);
}

function definition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1, title: '测试', parameters: [],
    datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }],
    workbook: { sheets: [{ sheetKey: 'summary', title: '汇总', cells: [cell('total_cell', 0), cell('end_cell', 1)], mergedRanges: [], repeatRegions: [{ regionKey: 'lines', datasetKey: 'sales', rowAlias: 'line', itemBand: { startRowIndex: 0, endRowIndex: 1 }, maximumRows: 100, overflowPolicy: 'SHIFT_DOWN' }] }] },
    resultSlots: [], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Shanghai', locale: 'zh-CN', ...overrides
  };
}

function twoSheetDefinition(): ReportDefinitionPayload {
  return definition({
    workbook: {
      sheets: [
        { sheetKey: 'summary', title: '汇总', cells: [cell('total_cell', 0), cell('end_cell', 1)], mergedRanges: [], repeatRegions: [] },
        { sheetKey: 'detail', title: '明细', cells: [cell('detail_cell', 0, 'detail')], mergedRanges: [], repeatRegions: [] }
      ]
    }
  });
}

function cell(cellKey: string, rowIndex: number, sheetKey = 'summary') {
  return { cellKey, position: { sheetKey, rowIndex, columnIndex: 0 }, kind: 'VALUE' as const, valueType: 'TEXT' as const, style: { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true } };
}

function catalog() {
  return { datasetId: '10', datasetCode: 'SALES', datasetName: '销售', datasetVersionId: '101', revisionNo: 3, contentDigest: 'a'.repeat(64), maximumRows: 100, inputParameters: [], outputFields: [{ fieldKey: 'region', valueType: 'TEXT' }, { fieldKey: 'amount', valueType: 'NUMBER' }] };
}
