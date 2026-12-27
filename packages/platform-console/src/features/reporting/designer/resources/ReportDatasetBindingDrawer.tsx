import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { Alert, Button, Checkbox, Form, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useEffect, useLayoutEffect, useMemo, useState } from 'react';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportExpression } from '../../../../entities/reporting/formulaTypes';
import type { PageResult } from '../../../../shared/api/pageTypes';
import { usePagedCatalog } from '../../../../shared/hooks/usePagedCatalog';
import { reportingApi, type ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { reportExpressionDisplay } from '../../formula-editor/reportExpressionDisplay';
import { createCellAddressIndex } from '../reportDesignerModel';
import { useResourceValidation } from './useResourceValidation';
import { renameReportResource, validateReportResourceKey, type ReportResourceDiagnostic } from './reportResourceModel';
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
  const initialState = useMemo(() => bindingState(existing, definition), [existing, definition]);
  const dirty = JSON.stringify(state) !== JSON.stringify(initialState) || sortField !== undefined || sortDirection !== 'ASC';
  const editor = useEditorInteraction({ open, identity: datasetKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useLayoutEffect(() => {
    if (open) {
      setSelection(undefined);
      setState(bindingState(existing, definition));
      setSortField(undefined);
      setSortDirection('ASC');
    }
  }, [open, datasetKey, existing, definition]);

  const catalog = catalogDatasets.find(candidate => candidate.datasetVersionId === state.datasetVersionId)
    ?? (selection?.datasetVersionId === state.datasetVersionId ? selection : undefined);
  const parsed = useMemo(() => catalog && toBinding(state, catalog, definition), [catalog, definition, state]);
  const diagnostics = useMemo(() => parsed?.binding && catalog
    ? datasetBindingDiagnostics(parsed.binding, catalog, definition) : [], [catalog, definition, parsed]);
  const blocking = diagnostics.filter(issue => issue.severity === 'ERROR').map(issue => ({
    field: issue.location.slice(`datasets/${state.datasetKey.trim()}/`.length).replace(/^(orderBy\/\d+)\/fieldKey$/, '$1'),
    message: issue.message
  }));
  const { field: control, feedback, focus, reject } = useResourceValidation(state, blocking);
  const canSelect = !disabled && !archivedWithoutMetadata;
  const editable = canSelect && !catalog?.boundOnly;

  function selectCatalog(nextVersionId: string) {
    const nextCatalog = options.find((candidate) => candidate.datasetVersionId === nextVersionId);
    if (nextCatalog === undefined) return;
    setSelection(nextCatalog);
    setSortField(undefined);
    setSortDirection('ASC');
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
    if (!catalog || !parsed) return reject('catalog', '请选择已发布数据集');
    const keyError = validateReportResourceKey(state.datasetKey.trim(), definition.datasets.map(dataset => dataset.datasetKey), existing?.datasetKey);
    if (keyError) return reject('datasetKey', keyError);
    if (parsed.error) return reject(parsed.error.field, parsed.error.message);
    const nextBinding = parsed.binding;
    if (blocking.length) return reject(blocking[0].field);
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
      reject('datasetKey', caught instanceof Error ? caught.message : '数据集无法保存');
    }
  }

  const staleParameterKeys = Object.keys(state.parameterBindings).filter(key =>
    !catalog?.inputParameters.some(parameter => parameter.parameterKey === key));
  function removeBinding(key: string) {
    setState(current => {
      const parameterBindings = { ...current.parameterBindings };
      delete parameterBindings[key];
      return { ...current, parameterBindings };
    });
    focus('catalog');
  }

  function bindingInput(key: string, required: boolean) {
    const name = 'parameterBindings/' + key;
    return <Form.Item key={key} label={key} required={required} style={{ marginBottom: 8 }}>
      <Input {...control(name)} aria-label={`参数 ${key}`} aria-required={required} disabled={!editable}
        placeholder={required ? '必填表达式' : '可选表达式'} value={state.parameterBindings[key] ?? ''}
        onChange={event => updateBindingText(key, event.target.value)} />
      {staleParameterKeys.includes(key) && <Button type="link" disabled={!editable} aria-label={`移除旧参数 ${key}`}
        onClick={() => removeBinding(key)}>移除旧参数</Button>}
      {feedback(name)}
    </Form.Item>;
  }

  function fieldChoices(source: 'selectedFields' | 'uniqueLookupFields') {
    if (!catalog) return null;
    const selected = state[source];
    const label = source === 'selectedFields' ? '选择字段' : '唯一查找字段';
    const fieldLabel = source === 'selectedFields' ? '字段' : '唯一字段';
    const stale = selected.filter(key => !catalog.outputFields.some(field => field.fieldKey === key));
    function toggle(key: string, checked: boolean) {
      setState(current => ({
        ...current, [source]: checked ? [...current[source], key] : current[source].filter(item => item !== key)
      }));
    }
    return <Form.Item label={label}>
      <Space direction="vertical">
        {catalog.outputFields.map(({ fieldKey }) => <Checkbox key={fieldKey} aria-label={fieldLabel + ' ' + fieldKey}
          disabled={!editable} checked={selected.includes(fieldKey)} onChange={event => toggle(fieldKey, event.target.checked)}>
          {fieldKey}
        </Checkbox>)}
        {stale.map(key => <div key={key}>
          <Space wrap>
            <Typography.Text type="danger">{key}</Typography.Text>
            <Button {...control(source + '/' + key)} type="link" disabled={!editable}
              aria-label={`移除${source === 'selectedFields' ? '选择字段' : '唯一字段'} ${key}`}
              onClick={() => { toggle(key, false); focus('catalog'); }}>移除</Button>
          </Space>
          {feedback(source + '/' + key)}
        </div>)}
      </Space>
    </Form.Item>;
  }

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
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="数据集键"><Input {...control('datasetKey')} aria-label="数据集键" disabled={!editable} value={state.datasetKey} onChange={({ target: { value } }) => setState(current => ({ ...current, datasetKey: value }))} />{feedback('datasetKey')}</Form.Item>
      <Form.Item label="已发布数据集">
        <Select {...(catalogPage ? search.selectProps : { showSearch: true, optionFilterProp: 'label' })}
          {...control('catalog')} aria-label="已发布数据集" disabled={!canSelect || empty} value={state.datasetVersionId}
          labelRender={({ label, value }) => label ?? (catalog ? `${catalog.datasetCode} · v${catalog.revisionNo}` : value)}
          options={options.map(candidate => ({ value: candidate.datasetVersionId, label: `${candidate.datasetCode} · v${candidate.revisionNo}` }))}
          onChange={selectCatalog} />
        {feedback('catalog')}
        {canSelect && search.footer}
      </Form.Item>
      {catalog !== undefined && <>
        <Typography.Text type="secondary">{catalog.datasetName} · {catalog.datasetCode} · v{catalog.revisionNo}</Typography.Text>
        {(catalog.inputParameters.length > 0 || staleParameterKeys.length > 0) &&
          <section aria-label="输入参数" style={{ marginBlock: 12 }}>
            <Typography.Text strong>输入参数</Typography.Text>
            {catalog.inputParameters.map(parameter => bindingInput(parameter.parameterKey, parameter.required))}
            {staleParameterKeys.map(key => bindingInput(key, false))}
          </section>}
        {fieldChoices('selectedFields')}
        <Form.Item label="排序">
          <Space wrap style={{ width: '100%' }}>
            <Select {...control('sortField')} showSearch optionFilterProp="label" style={{ width: 180, maxWidth: '100%' }}
              placeholder="请选择排序字段" notFoundContent="暂无可用字段" aria-label="排序字段" disabled={!editable} value={sortField}
              options={catalog.outputFields.map(field => ({ value: field.fieldKey, label: field.fieldKey }))} onChange={setSortField} />
            <Select showSearch optionFilterProp="label" style={{ width: 100, maxWidth: '100%' }} aria-label="排序方向"
              disabled={!editable} value={sortDirection} options={[{ value: 'ASC', label: '升序' }, { value: 'DESC', label: '降序' }]}
              onChange={setSortDirection} />
            <Button disabled={!editable || sortField === undefined} onClick={addSort}>添加排序</Button>
          </Space>
          <Space direction="vertical" style={{ marginTop: 8 }}>
            {state.orderBy.map((order, index) => <div key={`${order.fieldKey}-${index}`}>
              <Space wrap>
                <Typography.Text>{order.fieldKey} · {order.direction}</Typography.Text>
                <Button {...control('orderBy/' + index)} type="link" disabled={!editable} onClick={() => {
                  setState(current => ({ ...current, orderBy: current.orderBy.filter((_, candidate) => candidate !== index) }));
                  focus('sortField');
                }}>移除排序</Button>
              </Space>
              {feedback('orderBy/' + index)}
            </div>)}
          </Space>
        </Form.Item>
        {fieldChoices('uniqueLookupFields')}
        <Form.Item label="最大行数">
          <InputNumber {...control('maximumRows')} aria-label="最大行数" disabled={!editable} value={state.maximumRows}
            onChange={value => setState(current => ({ ...current, maximumRows: Number(value ?? 0) }))} />
          {feedback('maximumRows')}
        </Form.Item>
      </>}
    </Form>
    {diagnostics.filter(item => item.severity === 'WARNING').map((diagnostic) => <Diagnostic key={`${diagnostic.code}-${diagnostic.location}`} diagnostic={diagnostic} />)}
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
  const parameterBindings: Record<string, ReportExpression> = {};
  for (const [key, text] of Object.entries(state.parameterBindings)) {
    if (!text.trim()) continue;
    try {
      parameterBindings[key] = parseDatasetParameterExpression(text, definition, sheetKey);
    } catch (caught) {
      return { error: { field: 'parameterBindings/' + key, message: caught instanceof Error ? caught.message : '参数表达式无法解析' } };
    }
  }
  return { binding: {
    ...createDatasetBinding(catalog, state.datasetKey.trim()),
    maximumRows: state.maximumRows,
    parameterBindings,
    selectedFields: [...state.selectedFields],
    orderBy: state.orderBy.map((order) => ({ ...order })),
    uniqueLookupFields: [...state.uniqueLookupFields]
  } };
}

function Diagnostic({ diagnostic }: { diagnostic: ReportResourceDiagnostic }) {
  return <Alert type={diagnostic.severity === 'ERROR' ? 'error' : 'warning'} showIcon message={diagnostic.message} style={{ marginTop: 8 }} />;
}
