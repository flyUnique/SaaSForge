import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportPreviewResult } from '../../../entities/reporting/executionTypes';
import { RepeatRegionEditor } from './RepeatRegionEditor';

describe('RepeatRegionEditor', () => {
  afterEach(cleanup);

  it('shows catalog fields and selected-region preview diagnostics', () => {
    render(<RepeatRegionEditor
      sheetRows={100}
      onBandChange={() => undefined}
      region={region()}
      definitionDatasets={bindings()}
      catalogDatasets={[{
        datasetId: '12',
        datasetCode: 'sales',
        datasetName: 'Sales',
        datasetVersionId: '13',
        revisionNo: 1,
        contentDigest: 'a'.repeat(64),
        maximumRows: 500,
        outputFields: [{ fieldKey: 'orderNo', valueType: 'TEXT' }, { fieldKey: 'area', valueType: 'TEXT' }],
        inputParameters: []
      }]}
      preview={previewWithRegionDiagnostic()}
      onChange={() => undefined}
    />);

    expect(screen.getByRole('combobox', { name: '数据集' })).toBeInTheDocument();
    expect(screen.getByLabelText('行别名')).toHaveValue('row');
    expect(screen.getByRole('combobox', { name: '行键字段' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '排序字段' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '分组字段' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '排序方向' })).toBeDisabled();
    expect(screen.getByText(/勾选唯一字段/)).toBeInTheDocument();
    expect(screen.getByLabelText('最大行数')).toHaveValue('100');
    expect(screen.getByText('行公式无效')).toBeInTheDocument();
  });

  it('clamps maximum rows when the dataset changes to a lower catalog limit', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<RepeatRegionEditor
      sheetRows={100}
      onBandChange={() => undefined}
      region={{ ...region(), maximumRows: 100 }}
      definitionDatasets={bindings()}
      catalogDatasets={catalogDatasets()}
      onChange={onChange}
    />);

    await user.click(screen.getByRole('combobox', { name: '数据集' }));
    await user.click(await screen.findByText('refunds - Refunds'));

    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      datasetKey: 'refunds', rowKeyField: null, groupByField: null, maximumRows: 25
    }), undefined);
  });

  it('resolves field options from a report dataset alias linked to a catalog dataset', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<RepeatRegionEditor
      sheetRows={100}
      onBandChange={() => undefined}
      region={{ ...region(), rowKeyField: null }}
      definitionDatasets={[{
        datasetKey: 'sales',
        datasetVersionId: '13',
        parameterBindings: {},
        selectedFields: ['sale_id', 'region'],
        orderBy: [],
        uniqueLookupFields: ['sale_id'],
        maximumRows: 100
      }]}
      catalogDatasets={[{
        datasetId: '12',
        datasetCode: 'demo_sales_ds',
        datasetName: 'Demo Sales',
        datasetVersionId: '13',
        revisionNo: 1,
        contentDigest: 'a'.repeat(64),
        maximumRows: 500,
        outputFields: [
          { fieldKey: 'sale_id', valueType: 'TEXT' },
          { fieldKey: 'region', valueType: 'TEXT' },
          { fieldKey: 'amount', valueType: 'NUMBER' }
        ],
        inputParameters: []
      }]}
      onChange={onChange}
    />);

    expect(screen.getByText('sales - Demo Sales')).toBeInTheDocument();

    await user.click(screen.getByRole('combobox', { name: '行键字段' }));
    const saleIdOptions = await screen.findAllByText('sale_id');
    await user.click(saleIdOptions[saleIdOptions.length - 1]);

    expect(screen.queryByText(/无此资料|無此資料/)).not.toBeInTheDocument();
    expect(onChange).toHaveBeenLastCalledWith(expect.objectContaining({
      datasetKey: 'sales',
      rowKeyField: 'sale_id'
    }), undefined);
  });
});

function bindings(): import('../../../entities/reporting/definitionTypes').ReportDefinitionPayload['datasets'] {
  return [
    { datasetKey: 'sales', datasetVersionId: '13', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 500 },
    { datasetKey: 'refunds', datasetVersionId: '15', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 25 }
  ];
}

function region() {
  return {
    regionKey: 'sales_lines',
    datasetKey: 'sales',
    rowAlias: 'row',
    rowKeyField: 'orderNo',
    itemBand: { startRowIndex: 5, endRowIndex: 5 },
    maximumRows: 100,
    overflowPolicy: 'SHIFT_DOWN' as const
  };
}

function previewWithRegionDiagnostic(): ReportPreviewResult {
  return {
    cellValues: {},
    regionResults: {},
    slotResults: {},
    diagnostics: [{ code: 'REPORT_REPEAT_REGION_INVALID_ROW_SCOPE', message: '行公式无效', location: 'sales_lines', logicalPath: [] }],
    dependencies: [],
    datasetExecutionStamps: {}
  };
}

function catalogDatasets() {
  return [{
    datasetId: '12', datasetCode: 'sales', datasetName: 'Sales', datasetVersionId: '13', revisionNo: 1,
    contentDigest: 'a'.repeat(64), maximumRows: 500, outputFields: [{ fieldKey: 'orderNo', valueType: 'TEXT' }], inputParameters: []
  }, {
    datasetId: '14', datasetCode: 'refunds', datasetName: 'Refunds', datasetVersionId: '15', revisionNo: 1,
    contentDigest: 'b'.repeat(64), maximumRows: 25, outputFields: [{ fieldKey: 'refundNo', valueType: 'TEXT' }], inputParameters: []
  }];
}
