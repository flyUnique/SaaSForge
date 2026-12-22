import { Alert, Form, Input, InputNumber, Select, Space } from 'antd';

import type { ReportDefinitionPayload, ReportRepeatRegionDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportPreviewResult } from '../../../entities/reporting/executionTypes';
import type { ReportCatalogDataset } from '../../../shared/api/reportingApi';

export function RepeatRegionEditor({
  region,
  definitionDatasets = [],
  catalogDatasets,
  preview,
  currentSort,
  onChange
}: {
  sheetKey: string;
  region: ReportRepeatRegionDefinition;
  definitionDatasets?: ReportDefinitionPayload['datasets'];
  catalogDatasets: ReportCatalogDataset[];
  preview?: ReportPreviewResult;
  currentSort?: { fieldKey: string; direction: 'ASC' | 'DESC' } | null;
  onChange: (next: ReportRepeatRegionDefinition, sort: { fieldKey: string; direction: 'ASC' | 'DESC' } | null) => void;
}) {
  const definitionDataset = definitionDatasets.find((candidate) => candidate.datasetKey === region.datasetKey);
  const dataset = resolveCatalogDataset(definitionDataset, catalogDatasets);
  const fields = resolveDatasetFields(definitionDataset, dataset);
  const maximumRows = dataset?.maximumRows ?? definitionDataset?.maximumRows ?? region.maximumRows;
  const datasetOptions = reportDatasetOptions(definitionDatasets, catalogDatasets);
  const sort = currentSort ?? null;
  const diagnostics = preview?.diagnostics.filter((diagnostic) => diagnostic.location === region.regionKey) ?? [];

  function emit(update: Partial<ReportRepeatRegionDefinition>, nextSort = sort) {
    onChange({ ...region, ...update, overflowPolicy: 'SHIFT_DOWN' }, nextSort);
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
    <Form.Item label="行别名"><Input aria-label="行别名" value={region.rowAlias} onChange={(event) => emit({ rowAlias: event.target.value })} /></Form.Item>
    <Form.Item label="行键字段"><Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择" notFoundContent="暂无可用选项" aria-label="行键字段" allowClear value={region.rowKeyField ?? undefined} options={fieldOptions(fields)} onChange={(rowKeyField: string | undefined) => emit({ rowKeyField: rowKeyField ?? null })} /></Form.Item>
    <Form.Item label="排序"><Space.Compact block><Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择" notFoundContent="暂无可用选项" aria-label="排序字段" allowClear value={sort?.fieldKey} options={fieldOptions(fields)} onChange={(fieldKey: string | undefined) => emit({}, fieldKey === undefined ? null : { fieldKey, direction: sort?.direction ?? 'ASC' })} /><Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择" notFoundContent="暂无可用选项" aria-label="排序方向" value={sort?.direction ?? 'ASC'} options={[{ value: 'ASC', label: '升序' }, { value: 'DESC', label: '降序' }]} onChange={(direction: 'ASC' | 'DESC') => emit({}, { fieldKey: sort?.fieldKey ?? fields[0]?.fieldKey ?? '', direction })} /></Space.Compact></Form.Item>
    <Form.Item label="分组字段"><Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择" notFoundContent="暂无可用选项" aria-label="分组字段" allowClear value={region.groupByField ?? undefined} options={fieldOptions(fields)} onChange={(groupByField: string | undefined) => emit({ groupByField: groupByField ?? null })} /></Form.Item>
    <Form.Item label="分带"><Space wrap><InputNumber aria-label="表头行数" min={0} value={bandRows(region.headerBand)} onChange={(value) => emitBands(region, emit, Number(value ?? 0), bandRows(region.itemBand), bandRows(region.footerBand))} /><InputNumber aria-label="明细行数" min={1} value={bandRows(region.itemBand)} onChange={(value) => emitBands(region, emit, bandRows(region.headerBand), Number(value ?? 1), bandRows(region.footerBand))} /><InputNumber aria-label="表尾行数" min={0} value={bandRows(region.footerBand)} onChange={(value) => emitBands(region, emit, bandRows(region.headerBand), bandRows(region.itemBand), Number(value ?? 0))} /></Space></Form.Item>
    <Form.Item label="最大行数"><InputNumber aria-label="最大行数" min={1} max={maximumRows} value={region.maximumRows} onChange={(value) => emit({ maximumRows: Math.min(Number(value ?? 1), maximumRows) })} /></Form.Item>
    {diagnostics.map((diagnostic) => <Alert key={`${diagnostic.code}-${diagnostic.location}`} type="warning" showIcon message={diagnostic.message} />)}
  </Form>;
}

function resolveCatalogDataset(
  definitionDataset: ReportDefinitionPayload['datasets'][number] | undefined,
  catalogDatasets: ReportCatalogDataset[]
): ReportCatalogDataset | undefined {
  return catalogDatasets.find((candidate) => candidate.datasetVersionId === definitionDataset?.datasetVersionId);
}

function resolveDatasetFields(
  definitionDataset: ReportDefinitionPayload['datasets'][number] | undefined,
  catalogDataset: ReportCatalogDataset | undefined
): ReportCatalogDataset['outputFields'] {
  const catalogFields = catalogDataset?.outputFields ?? [];
  if (definitionDataset === undefined || definitionDataset.selectedFields.length === 0) {
    return catalogFields;
  }
  const catalogByKey = new Map(catalogFields.map((field) => [field.fieldKey, field]));
  const selectedFields = definitionDataset.selectedFields.map((fieldKey) => (
    catalogByKey.get(fieldKey) ?? { fieldKey, valueType: 'TEXT' }
  ));
  const selectedKeys = new Set(definitionDataset.selectedFields);
  return [
    ...selectedFields,
    ...catalogFields.filter((field) => !selectedKeys.has(field.fieldKey))
  ];
}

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

function fieldOptions(fields: ReportCatalogDataset['outputFields']) {
  return fields.map((field) => ({ value: field.fieldKey, label: field.fieldKey }));
}

function bandRows(band: ReportRepeatRegionDefinition['itemBand'] | null | undefined): number {
  return band === null || band === undefined ? 0 : band.endRowIndex - band.startRowIndex + 1;
}

function emitBands(
  region: ReportRepeatRegionDefinition,
  emit: (update: Partial<ReportRepeatRegionDefinition>) => void,
  headerRows: number,
  itemRows: number,
  footerRows: number
) {
  const itemStart = region.itemBand.startRowIndex;
  const itemBand = { startRowIndex: itemStart, endRowIndex: itemStart + itemRows - 1 };
  emit({
    headerBand: headerRows === 0 ? null : { startRowIndex: itemStart - headerRows, endRowIndex: itemStart - 1 },
    itemBand,
    footerBand: footerRows === 0 ? null : { startRowIndex: itemBand.endRowIndex + 1, endRowIndex: itemBand.endRowIndex + footerRows }
  });
}
