import { Alert, Button, Form, Input, InputNumber, Select, Space } from 'antd';
import { useEffect, useId, useState } from 'react';

import type { ReportDefinitionPayload, ReportRepeatRegionDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportPreviewResult } from '../../../entities/reporting/executionTypes';
import type { ReportCatalogDataset } from '../../../shared/api/reportingApi';
import { reportKeyError } from '../designer/resources/reportResourceModel';
import type { RepeatRegionBandCounts } from './repeatRegionModel';

type RowCount = keyof RepeatRegionBandCounts | 'maximumRows';
type Field = RowCount | 'rowAlias';
type Rejected = Partial<Record<Field, { value: string | number | null; message: string }>>;

export function RepeatRegionEditor({
  sheetRows,
  onBandChange,
  onEditingChange,
  region,
  definitionDatasets = [],
  catalogDatasets,
  preview,
  onChange
}: {
  sheetRows: number;
  onBandChange: (counts: RepeatRegionBandCounts) => string | undefined;
  onEditingChange?: (invalid: boolean) => void;
  region: ReportRepeatRegionDefinition;
  definitionDatasets?: ReportDefinitionPayload['datasets'];
  catalogDatasets: ReportCatalogDataset[];
  preview?: ReportPreviewResult;
  onChange: (next: ReportRepeatRegionDefinition, sort?: { fieldKey: string; direction: 'ASC' | 'DESC' } | null) => void;
}) {
  const id = useId();
  const [rejected, setRejected] = useState<Rejected>({});
  const invalid = Object.keys(rejected).length > 0;
  useEffect(() => {
    onEditingChange?.(invalid);
    return () => onEditingChange?.(false);
  }, [invalid, onEditingChange]);

  const definitionDataset = definitionDatasets.find((candidate) => candidate.datasetKey === region.datasetKey);
  const dataset = resolveCatalogDataset(definitionDataset, catalogDatasets);
  const fields = definitionDataset?.selectedFields.filter(key =>
    !dataset || dataset.outputFields.some(field => field.fieldKey === key)) ?? [];
  const rowKeys = fields.filter(key => definitionDataset?.uniqueLookupFields.includes(key));
  const maximumRows = dataset?.maximumRows ?? definitionDataset?.maximumRows ?? region.maximumRows;
  const datasetOptions = reportDatasetOptions(definitionDatasets, catalogDatasets);
  const sort = definitionDataset?.orderBy[0];
  const secondary = definitionDataset?.orderBy.slice(1) ?? [];
  const diagnostics = preview?.diagnostics.filter((diagnostic) => diagnostic.location === region.regionKey) ?? [];

  function emit(update: Partial<ReportRepeatRegionDefinition>, nextSort?: typeof sort | null) {
    onChange({ ...region, ...update, overflowPolicy: 'SHIFT_DOWN' }, nextSort);
  }

  const counts: RepeatRegionBandCounts = {
    headerBandRowCount: bandRows(region.headerBand),
    itemBandRowCount: bandRows(region.itemBand),
    footerBandRowCount: bandRows(region.footerBand)
  };
  const availableHeader = region.groupHeaderBand?.startRowIndex ?? region.itemBand.startRowIndex;

  function record(field: Field, value: string | number | null, message?: string) {
    setRejected(previous => {
      if (message) return { ...previous, [field]: { value, message } };
      if (!previous[field]) return previous;
      const next = { ...previous };
      delete next[field];
      return next;
    });
  }

  function feedback(field: Field) {
    const rejection = rejected[field];
    return {
      id: id + field,
      'aria-invalid': Boolean(rejection),
      'aria-describedby': rejection ? id + field + '-error' : undefined,
      onKeyDown: (event: React.KeyboardEvent) => {
        if (event.key === 'Escape' && rejection) {
          event.preventDefault();
          event.stopPropagation();
          record(field, null);
        }
      }
    };
  }

  function help(field: Field) {
    const error = rejected[field];
    return error && <span role="alert" id={id + field + '-error'}>{error.message}</span>;
  }

  function changeCount(field: RowCount, value: number | null, label: string) {
    const positive = field === 'maximumRows' || field === 'itemBandRowCount';
    if (value === null || !Number.isSafeInteger(value) || value < (positive ? 1 : 0)) {
      return record(field, value, label + (positive ? '必须是正整数' : '必须是非负整数'));
    }
    if (field === 'maximumRows') {
      if (value > maximumRows) return record(field, value, '最大行数不能超过目录上限 ' + maximumRows);
      emit({ maximumRows: value });
      return record(field, value);
    }
    const next = { ...counts, [field]: value };
    if (next.headerBandRowCount > availableHeader) {
      return record(field, value, '表头最多可填 ' + availableHeader + ' 行');
    }
    const end = region.itemBand.startRowIndex + next.itemBandRowCount;
    if ((region.groupFooterBand ? region.groupFooterBand.endRowIndex + 1 : end) + next.footerBandRowCount > sheetRows) {
      return record(field, value, '分带不能超过工作表末行（第 ' + sheetRows + ' 行）');
    }
    record(field, value, onBandChange(next));
  }

  function countInput(field: RowCount, label: string) {
    const current = field === 'maximumRows' ? region.maximumRows : counts[field];
    const error = rejected[field];
    const value = error ? error.value : current;
    return <Form.Item label={label} htmlFor={id + field} help={help(field)}
      validateStatus={rejected[field] ? 'error' : undefined}>
      <InputNumber<number> {...feedback(field)} aria-label={label} style={{ width: '100%' }}
        value={value === null ? null : Number(value)}
        onChange={value => changeCount(field, value, label)} />
    </Form.Item>;
  }

  return <Form scrollToFirstError={{ focus: true }} layout="vertical" size="small">
    <Form.Item label="数据集"><Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择" notFoundContent="暂无可用选项" aria-label="数据集" value={region.datasetKey} options={datasetOptions} onChange={(datasetKey: string) => {
      const targetDefinitionDataset = definitionDatasets.find((candidate) => candidate.datasetKey === datasetKey);
      const targetDataset = resolveCatalogDataset(targetDefinitionDataset, catalogDatasets);
      emit({
        datasetKey,
        rowKeyField: null,
        groupByField: null,
        maximumRows: Math.min(region.maximumRows, targetDataset?.maximumRows ?? targetDefinitionDataset?.maximumRows ?? region.maximumRows)
      });
    }} /></Form.Item>
    <Form.Item label="行别名" htmlFor={id + 'rowAlias'} help={help('rowAlias')} validateStatus={rejected.rowAlias ? 'error' : undefined}>
      <Input {...feedback('rowAlias')} aria-label="行别名" value={String(rejected.rowAlias?.value ?? region.rowAlias)}
        onChange={event => {
          const rowAlias = event.target.value;
          const error = reportKeyError(rowAlias, '行别名');
          record('rowAlias', rowAlias, error);
          if (!error) emit({ rowAlias });
        }} />
    </Form.Item>
    <Form.Item label="行键字段" extra={rowKeys.length ? undefined : '请在数据集中先选择字段并勾选唯一字段。'}>
      <Select {...fieldSelect} aria-label="行键字段" value={region.rowKeyField ?? undefined} options={fieldOptions(rowKeys)}
        onChange={(rowKeyField: string | undefined) => emit({ rowKeyField: rowKeyField ?? null })} />
    </Form.Item>
    <Form.Item label="排序" extra={secondary.length
      ? '后续排序：' + secondary.map(order => order.fieldKey + (order.direction === 'ASC' ? ' 升序' : ' 降序')).join('、')
      : undefined}>
      <Space.Compact block>
        <Select {...fieldSelect} aria-label="排序字段" value={sort?.fieldKey} options={fieldOptions(fields)}
          onChange={(fieldKey: string | undefined) => emit({}, fieldKey === undefined ? null : { fieldKey, direction: sort?.direction ?? 'ASC' })} />
        <Select {...fieldSelect} allowClear={false} aria-label="排序方向" disabled={!sort} value={sort?.direction}
          options={[{ value: 'ASC', label: '升序' }, { value: 'DESC', label: '降序' }]}
          onChange={(direction: 'ASC' | 'DESC') => { if (sort) emit({}, { ...sort, direction }); }} />
      </Space.Compact>
    </Form.Item>
    <Form.Item label="分组字段">
      <Select {...fieldSelect} aria-label="分组字段" value={region.groupByField ?? undefined} options={fieldOptions(fields)}
        onChange={(groupByField: string | undefined) => emit({ groupByField: groupByField ?? null })} />
    </Form.Item>
    <div style={{ display: 'grid', gridTemplateColumns: 'repeat(3, minmax(0, 1fr))', gap: 8 }}>
      {countInput('headerBandRowCount', '表头行数')}
      {countInput('itemBandRowCount', '明细行数')}
      {countInput('footerBandRowCount', '表尾行数')}
    </div>
    {countInput('maximumRows', '最大行数')}
    {invalid && <Button onClick={() => setRejected({})}>撤销无效输入</Button>}
    {diagnostics.map((diagnostic) => <Alert key={`${diagnostic.code}-${diagnostic.location}`} type="warning" showIcon message={diagnostic.message} />)}
  </Form>;
}

function resolveCatalogDataset(
  definitionDataset: ReportDefinitionPayload['datasets'][number] | undefined,
  catalogDatasets: ReportCatalogDataset[]
): ReportCatalogDataset | undefined {
  return catalogDatasets.find((candidate) => candidate.datasetVersionId === definitionDataset?.datasetVersionId);
}

const fieldSelect = {
  showSearch: true,
  allowClear: true,
  optionFilterProp: 'label',
  style: { width: '100%', minWidth: 0 },
  placeholder: '请选择',
  notFoundContent: '暂无可用选项'
};

function reportDatasetOptions(
  definitionDatasets: ReportDefinitionPayload['datasets'],
  catalogDatasets: ReportCatalogDataset[]
) {
  return definitionDatasets.map((dataset) => {
    const catalogDataset = resolveCatalogDataset(dataset, catalogDatasets);
    const labelSuffix = catalogDataset?.datasetName ?? '报表内数据集';
    return { value: dataset.datasetKey, label: `${dataset.datasetKey} - ${labelSuffix}` };
  });
}

function fieldOptions(fields: string[]) {
  return fields.map(field => ({ value: field, label: field }));
}

function bandRows(band: ReportRepeatRegionDefinition['itemBand'] | null | undefined): number {
  return band === null || band === undefined ? 0 : band.endRowIndex - band.startRowIndex + 1;
}
