import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { Alert, Button, Checkbox, Form, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../../entities/reporting/formulaTypes';
import type { PageResult } from '../../../../shared/api/pageTypes';
import { usePagedCatalog } from '../../../../shared/hooks/usePagedCatalog';
import { reportingApi, type ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { reportExpressionDisplay } from '../../formula-editor/reportExpressionDisplay';
import { createCellAddressIndex } from '../reportDesignerModel';
import { reconcileDatasetBinding, renameReportResource, validateReportResourceKey, type ReportResourceDiagnostic } from './reportResourceModel';
import { createDatasetBinding, datasetBindingDiagnostics, isUnavailablePinnedDataset, parseDatasetParameterExpression } from './reportDatasetBindingModel';

export type ReportDatasetBindingDrawerProps = {
  definition: ReportDefinitionPayload;
  datasetKey?: string;
  catalogDatasets: ReportCatalogDataset[];
  catalogPage?: PageResult<ReportCatalogDataset>;
  open: boolean;
  disabled: boolean;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onEditingChange?: (editing: boolean) => void;
  onChange: (nextDefinition: ReportDefinitionPayload) => void;
};

type BindingState = {
  datasetKey: string;
  datasetVersionId?: string;
  parameterBindings: Record<string, string>;
  selectedFields: string[];
  orderBy: Array<{ fieldKey: string; direction: 'ASC' | 'DESC' }>;
  uniqueLookupFields: string[];
  maximumRows: number;
};

export function ReportDatasetBindingDrawer({
  definition, datasetKey, catalogDatasets, catalogPage, open, disabled, onClose, returnFocusTo, onChange, onEditingChange
}: ReportDatasetBindingDrawerProps) {
  const search = usePagedCatalog(open ? catalogPage : undefined, reportingApi.listCatalogDatasets, item => item.datasetVersionId, '数据集');
  const [selection, setSelection] = useState<ReportCatalogDataset>();
  const options = (catalogPage ? search.items : catalogDatasets).filter(candidate => !candidate.boundOnly);
  const empty = catalogPage ? catalogPage.total === 0 : options.length === 0;
  const existing = definition.datasets.find((dataset) => dataset.datasetKey === datasetKey);
  const archivedWithoutMetadata = existing !== undefined && isUnavailablePinnedDataset(existing, catalogDatasets);
  const [state, setState] = useState<BindingState>(() => bindingState(existing, definition));
  const [sortField, setSortField] = useState<string>();
  const [sortDirection, setSortDirection] = useState<'ASC' | 'DESC'>('ASC');
  const [error, setError] = useState<string>();
  const initialState = useMemo(() => bindingState(existing, definition), [existing, definition]);
  const dirty = JSON.stringify(state) !== JSON.stringify(initialState) || sortField !== undefined || sortDirection !== 'ASC';
  const editor = useEditorInteraction({ open, identity: datasetKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useEffect(() => {
    if (open) {
      setSelection(undefined);
      setState(bindingState(existing, definition));
      setSortField(undefined);
      setSortDirection('ASC');
      setError(undefined);
    }
  }, [open, datasetKey, existing, definition]);

  const catalog = catalogDatasets.find(candidate => candidate.datasetVersionId === state.datasetVersionId)
    ?? (selection?.datasetVersionId === state.datasetVersionId ? selection : undefined);
  const diagnostics = useMemo(() => {
    if (catalog === undefined) return [];
    try {
      return datasetBindingDiagnostics(toBinding(state, catalog, definition), catalog, definition);
    } catch {
      return [];
    }
  }, [catalog, definition, state]);
  const canSelect = !disabled && !archivedWithoutMetadata;
  const editable = canSelect && !catalog?.boundOnly;

  function selectCatalog(nextVersionId: string) {
    const nextCatalog = options.find((candidate) => candidate.datasetVersionId === nextVersionId);
    if (nextCatalog === undefined) return;
    setSelection(nextCatalog);
    setState((current) => ({
      ...current,
      datasetVersionId: nextCatalog.datasetVersionId,
      maximumRows: current.datasetVersionId === undefined ? nextCatalog.maximumRows : current.maximumRows
    }));
  }

  function updateBindingText(parameterKey: string, value: string) {
    setState((current) => ({ ...current, parameterBindings: { ...current.parameterBindings, [parameterKey]: value } }));
  }

  function addSort() {
    if (sortField === undefined) return;
    setState((current) => ({ ...current, orderBy: [...current.orderBy, { fieldKey: sortField, direction: sortDirection }] }));
  }

  function save() {
    if (!editable) return;
    if (catalog === undefined) {
      setError('请选择已发布数据集');
      return;
    }
    let nextBinding;
    try {
      nextBinding = toBinding(state, catalog, definition);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '参数表达式无法解析');
      return;
    }
    const keyError = validateReportResourceKey(state.datasetKey.trim(), definition.datasets.map((dataset) => dataset.datasetKey), existing?.datasetKey);
    if (keyError !== undefined) {
      setError(keyError);
      return;
    }
    const blocking = datasetBindingDiagnostics(nextBinding, catalog, definition).filter((diagnostic) => diagnostic.severity === 'ERROR');
    if (blocking.length > 0) {
      setError(blocking.map((diagnostic) => diagnostic.message).join('；'));
      return;
    }
    try {
      const nextKey = state.datasetKey.trim();
      const renamed = existing !== undefined && existing.datasetKey !== nextKey
        ? renameReportResource(definition, { type: 'DATASET', key: existing.datasetKey }, nextKey)
        : definition;
      const savedBinding = { ...nextBinding, datasetKey: nextKey };
      onChange(existing === undefined
        ? { ...renamed, datasets: [...renamed.datasets, savedBinding] }
        : { ...renamed, datasets: renamed.datasets.map((dataset) => dataset.datasetKey === nextKey ? savedBinding : dataset) });
      onClose();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '数据集无法保存');
    }
  }

  const reconciliation = catalog === undefined || existing === undefined ? undefined : reconcileDatasetBinding(existing, catalog);
  const staleParameterKeys = reconciliation?.missingParameterKeys ?? [];
  return <Drawer
    title={existing === undefined ? '新增数据集' : '编辑数据集'}
    aria-label={existing === undefined ? '新增数据集' : '编辑数据集'}
    open={open}
    returnFocusTo={returnFocusTo}
    onClose={() => void editor.close()}
    width={520}
    destroyOnClose
    footer={<Space wrap><Button onClick={() => void editor.close()}>取消</Button><Button type="primary" disabled={!editable || empty} onClick={save}>保存数据集</Button></Space>}
  >
    {catalog?.boundOnly && <Alert type="warning" showIcon message="历史版本仅可查看"
      description={empty ? '暂无可迁移的已发布版本，可先解除依赖后移除此绑定。' : '选择已发布版本后，请核对字段与参数，保存后才会替换原绑定。'} style={{ marginBottom: 16 }} />}
    {archivedWithoutMetadata && <Alert type="warning" showIcon message="目录元数据不可用，已阻止破坏性编辑" description={<Typography.Text>已固定版本：{existing.datasetVersionId ?? '未知版本'}</Typography.Text>} style={{ marginBottom: 16 }} />}
    {empty && existing === undefined && <Alert
      type="info" showIcon message="当前没有可绑定的已发布数据集"
      description={<>请先创建并发布数据集，再返回报表绑定。<a href="/platform/bi/datasets">前往数据集</a></>}
      style={{ marginBottom: 16 }}
    />}
    {error !== undefined && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="数据集键"><Input aria-label="数据集键" disabled={!editable} value={state.datasetKey} onChange={(event) => setState((current) => ({ ...current, datasetKey: event.target.value }))} /></Form.Item>
      <Form.Item label="已发布数据集">
        <Select {...(catalogPage ? search.selectProps : { showSearch: true, optionFilterProp: 'label' })}
          aria-label="已发布数据集" disabled={!canSelect || empty} value={state.datasetVersionId}
          labelRender={({ label, value }) => label ?? (catalog ? `${catalog.datasetCode} · v${catalog.revisionNo}` : value)}
          options={options.map(candidate => ({ value: candidate.datasetVersionId, label: `${candidate.datasetCode} · v${candidate.revisionNo}` }))}
          onChange={selectCatalog} />
        {canSelect && search.footer}
      </Form.Item>
      {catalog !== undefined && <>
        <Typography.Text type="secondary">{catalog.datasetName} · {catalog.datasetCode} · v{catalog.revisionNo}</Typography.Text>
        <Form.Item label="输入参数" style={{ marginTop: 12 }}>
          <Space direction="vertical" style={{ width: '100%' }}>
            {catalog.inputParameters.map((parameter) => <Input key={parameter.parameterKey} aria-label={`参数 ${parameter.parameterKey}`} disabled={!editable} placeholder={parameter.required ? '必填表达式' : '可选表达式'} value={state.parameterBindings[parameter.parameterKey] ?? ''} onChange={(event) => updateBindingText(parameter.parameterKey, event.target.value)} />)}
            {staleParameterKeys.map((parameterKey) => <Input key={parameterKey} aria-label={`参数 ${parameterKey}`} disabled={!editable} value={state.parameterBindings[parameterKey] ?? ''} onChange={(event) => updateBindingText(parameterKey, event.target.value)} />)}
          </Space>
        </Form.Item>
        <Form.Item label="选择字段"><Space direction="vertical">{catalog.outputFields.map((field) => <Checkbox key={field.fieldKey} aria-label={`字段 ${field.fieldKey}`} disabled={!editable} checked={state.selectedFields.includes(field.fieldKey)} onChange={(event) => setState((current) => ({ ...current, selectedFields: event.target.checked ? [...current.selectedFields, field.fieldKey] : current.selectedFields.filter((key) => key !== field.fieldKey) }))}>{field.fieldKey}</Checkbox>)}{state.selectedFields.filter((fieldKey) => !catalog.outputFields.some((field) => field.fieldKey === fieldKey)).map((fieldKey, index) => <Space key={`${fieldKey}-${index}`}><Typography.Text type="danger">{fieldKey}</Typography.Text><Button type="link" aria-label={`移除选择字段 ${fieldKey}`} disabled={!editable} onClick={() => setState((current) => ({ ...current, selectedFields: current.selectedFields.filter((key) => key !== fieldKey) }))}>移除</Button></Space>)}</Space></Form.Item>
        <Form.Item label="排序"><Space wrap style={{ width: '100%' }}><Select showSearch optionFilterProp="label" style={{ width: 180, maxWidth: '100%' }} placeholder="请选择排序字段" notFoundContent="暂无可用字段" aria-label="排序字段" disabled={!editable} value={sortField} options={catalog.outputFields.map((field) => ({ value: field.fieldKey, label: field.fieldKey }))} onChange={setSortField} /><Select showSearch optionFilterProp="label" style={{ width: 100, maxWidth: '100%' }} aria-label="排序方向" disabled={!editable} value={sortDirection} options={[{ value: 'ASC', label: '升序' }, { value: 'DESC', label: '降序' }]} onChange={setSortDirection} /><Button disabled={!editable || sortField === undefined} onClick={addSort}>添加排序</Button></Space><Space direction="vertical" style={{ marginTop: 8 }}>{state.orderBy.map((order, index) => <Space wrap key={`${order.fieldKey}-${index}`}><Typography.Text>{order.fieldKey} · {order.direction}</Typography.Text><Button type="link" disabled={!editable} onClick={() => setState((current) => ({ ...current, orderBy: current.orderBy.filter((_, candidate) => candidate !== index) }))}>移除排序</Button></Space>)}</Space></Form.Item>
        <Form.Item label="唯一查找字段"><Space direction="vertical">{catalog.outputFields.map((field) => <Checkbox key={field.fieldKey} aria-label={`唯一字段 ${field.fieldKey}`} disabled={!editable} checked={state.uniqueLookupFields.includes(field.fieldKey)} onChange={(event) => setState((current) => ({ ...current, uniqueLookupFields: event.target.checked ? [...current.uniqueLookupFields, field.fieldKey] : current.uniqueLookupFields.filter((key) => key !== field.fieldKey) }))}>{field.fieldKey}</Checkbox>)}{state.uniqueLookupFields.filter((fieldKey) => !catalog.outputFields.some((field) => field.fieldKey === fieldKey)).map((fieldKey, index) => <Space key={`${fieldKey}-${index}`}><Typography.Text type="danger">{fieldKey}</Typography.Text><Button type="link" aria-label={`移除唯一字段 ${fieldKey}`} disabled={!editable} onClick={() => setState((current) => ({ ...current, uniqueLookupFields: current.uniqueLookupFields.filter((key) => key !== fieldKey) }))}>移除</Button></Space>)}</Space></Form.Item>
        <Form.Item label="最大行数"><InputNumber aria-label="最大行数" disabled={!editable} min={1} value={state.maximumRows} onChange={(value) => setState((current) => ({ ...current, maximumRows: Number(value ?? 0) }))} /></Form.Item>
      </>}
    </Form>
    {diagnostics.map((diagnostic) => <Diagnostic key={`${diagnostic.code}-${diagnostic.location}`} diagnostic={diagnostic} />)}
  </Drawer>;
}

function bindingState(existing: ReportDefinitionPayload['datasets'][number] | undefined, definition: ReportDefinitionPayload): BindingState {
  if (existing === undefined) return { datasetKey: '', parameterBindings: {}, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 1 };
  const index = createCellAddressIndex(definition.workbook, definition.workbook.sheets[0]?.sheetKey ?? '');
  return {
    datasetKey: existing.datasetKey,
    datasetVersionId: existing.datasetVersionId ?? undefined,
    parameterBindings: Object.fromEntries(Object.entries(existing.parameterBindings).map(([key, expression]) => [key, reportExpressionDisplay(expression, index).text])),
    selectedFields: [...existing.selectedFields], orderBy: existing.orderBy.map((order) => ({ ...order })), uniqueLookupFields: [...existing.uniqueLookupFields], maximumRows: existing.maximumRows
  };
}

function toBinding(state: BindingState, catalog: ReportCatalogDataset, definition: ReportDefinitionPayload) {
  const sheetKey = definition.workbook.sheets[0]?.sheetKey ?? '';
  const parameterBindings = Object.fromEntries(Object.entries(state.parameterBindings).flatMap(([key, text]) => text.trim() === '' ? [] : [[key, parseDatasetParameterExpression(text, definition, sheetKey)] as [string, ReportExpression]]));
  return {
    ...createDatasetBinding(catalog, state.datasetKey.trim()),
    maximumRows: state.maximumRows,
    parameterBindings,
    selectedFields: [...state.selectedFields],
    orderBy: state.orderBy.map((order) => ({ ...order })),
    uniqueLookupFields: [...state.uniqueLookupFields]
  };
}

function Diagnostic({ diagnostic }: { diagnostic: ReportResourceDiagnostic }) {
  return <Alert type={diagnostic.severity === 'ERROR' ? 'error' : 'warning'} showIcon message={diagnostic.message} style={{ marginTop: 8 }} />;
}
