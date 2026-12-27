import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { Button, Checkbox, Form, Input, Radio, Select, Space } from 'antd';
import { useEffect, useLayoutEffect, useMemo, useState } from 'react';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';

import type { ReportDefinitionPayload, ReportResultSlotDefinition } from '../../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { useResourceValidation, type ResourceIssue } from './useResourceValidation';
import { renameReportResource, validateReportResourceKey } from './reportResourceModel';
import {
  type ResultSlotOption,
  resultSlotColumnKeys,
  resultSlotLabels,
  resultSlotRangeEndOptions,
  resultSlotSourceOptions,
  validateResultSlotGraph
} from './reportResultSlotModel';

export type ReportResultSlotDrawerProps = {
  definition: ReportDefinitionPayload;
  slotKey?: string;
  catalogDatasets: ReportCatalogDataset[];
  renderer?: ReportRendererCatalogItem;
  open: boolean;
  disabled: boolean;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onEditingChange?: (editing: boolean) => void;
  onChange: (nextDefinition: ReportDefinitionPayload) => void;
};

type SlotType = ReportResultSlotDefinition['type'];
type TableSourceType = 'DATASET' | 'REGION' | 'SLOT';
type SlotState = {
  slotKey: string;
  type: SlotType;
  tableSourceType: TableSourceType;
  cellKey?: string;
  datasetKey?: string;
  regionKey?: string;
  sourceSlotKey?: string;
  startCellKey?: string;
  endCellKey?: string;
  tableSlotKey?: string;
  dimensionColumnKey?: string;
  measureColumnKeys: string[];
};

export function ReportResultSlotDrawer({
  definition, slotKey, catalogDatasets, renderer, open, disabled, onClose, returnFocusTo, onChange, onEditingChange
}: ReportResultSlotDrawerProps) {
  const existing = definition.resultSlots.find((slot) => slot.slotKey === slotKey);
  const [state, setState] = useState<SlotState>(() => slotState(existing));
  const dirty = JSON.stringify(state) !== JSON.stringify(slotState(existing));
  const editor = useEditorInteraction({ open, identity: slotKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useLayoutEffect(() => {
    if (open) {
      setState(slotState(existing));
    }
  }, [open, slotKey, existing]);

  const sourceOptions = useMemo(
    () => resultSlotSourceOptions(definition, catalogDatasets, existing?.slotKey),
    [definition, catalogDatasets, existing?.slotKey]
  );
  const chartColumns = useMemo(
    () => state.tableSlotKey === undefined ? [] : resultSlotColumnKeys(definition, catalogDatasets, state.tableSlotKey),
    [definition, catalogDatasets, state.tableSlotKey]
  );
  const rangeEndOptions = useMemo(
    () => resultSlotRangeEndOptions(definition, state.startCellKey),
    [definition, state.startCellKey]
  );
  const nextSlot = useMemo(() => buildSlot(state, chartColumns), [state, chartColumns]);
  const diagnostics = useMemo(() => {
    if ('field' in nextSlot || !existing) return [];
    // Keep the saved key for reference resolution until the rename is applied on save.
    const resultSlots = definition.resultSlots.map(slot =>
      slot === existing ? { ...nextSlot, slotKey: existing.slotKey } : slot);
    const prefix = 'resultSlots/' + existing.slotKey + '/';
    return validateResultSlotGraph(resultSlots, { ...definition, resultSlots }, catalogDatasets)
      .filter(issue => issue.severity === 'ERROR' && issue.location.startsWith(prefix))
      .map(issue => ({ field: issue.location.slice(prefix.length).replace(/^chartSpec\//, ''), message: issue.message }));
  }, [nextSlot, existing, definition, catalogDatasets]);
  const { field, feedback, focus, reject } = useResourceValidation(state, diagnostics);
  const measureColumns = [...new Set([...chartColumns, ...state.measureColumnKeys])];
  const editable = !disabled;

  function setType(type: SlotType) {
    setState((current) => ({ ...emptyState(type), slotKey: current.slotKey }));
  }

  function setTableSourceType(tableSourceType: TableSourceType) {
    setState((current) => ({
      ...current,
      tableSourceType,
      datasetKey: undefined,
      regionKey: undefined,
      sourceSlotKey: undefined
    }));
  }

  function setRangeStartCell(startCellKey: string) {
    const endCellKeys = new Set(resultSlotRangeEndOptions(definition, startCellKey).map((item) => item.value));
    setState((current) => ({
      ...current,
      startCellKey,
      endCellKey: current.endCellKey !== undefined && endCellKeys.has(current.endCellKey)
        ? current.endCellKey
        : undefined
    }));
  }

  function sourceSelect(
    name: Exclude<keyof SlotState, 'slotKey' | 'type' | 'tableSourceType' | 'measureColumnKeys'>,
    label: string,
    options: ResultSlotOption[]
  ) {
    const locked = (name === 'endCellKey' && !state.startCellKey) || (name === 'dimensionColumnKey' && !state.tableSlotKey);
    return <Form.Item label={label}>
      <Select {...field(name)} showSearch optionFilterProp="label" aria-label={label} disabled={!editable || locked}
        value={state[name]} options={options} onChange={(value: string) => {
          if (name === 'startCellKey') return setRangeStartCell(value);
          if (name === 'tableSlotKey') {
            setState(current => ({ ...current, tableSlotKey: value, dimensionColumnKey: undefined, measureColumnKeys: [] }));
          } else {
            setState(current => ({ ...current, [name]: value }));
          }
        }} />
      {feedback(name)}
    </Form.Item>;
  }

  function save() {
    const nextKey = state.slotKey.trim();
    const keyError = validateReportResourceKey(nextKey, definition.resultSlots.map((slot) => slot.slotKey), existing?.slotKey);
    if (keyError) return reject('slotKey', keyError);
    if ('field' in nextSlot) return reject(nextSlot.field, nextSlot.message);
    if (diagnostics.length) return focus(diagnostics[0].field);
    try {
      const renamed = existing !== undefined && existing.slotKey !== nextKey
        ? renameReportResource(definition, { type: 'SLOT', key: existing.slotKey }, nextKey, renderer)
        : definition;
      const nextDefinition = existing === undefined
        ? { ...renamed, resultSlots: [...renamed.resultSlots, nextSlot] }
        : {
          ...renamed,
          resultSlots: renamed.resultSlots.map((slot) => slot.slotKey === nextKey ? nextSlot : slot)
        };
      const blocking = validateResultSlotGraph(nextDefinition.resultSlots, nextDefinition, catalogDatasets)
        .filter(issue => issue.severity === 'ERROR');
      if (blocking.length) {
        // Several charts may need repair after the same dataset change. Only
        // block this edit on its own errors or a newly broken dependency.
        const before = validateResultSlotGraph(definition.resultSlots, definition, catalogDatasets);
        const introduced = blocking.filter(issue => issue.location.startsWith('resultSlots/' + nextKey + '/')
          || !before.some(prior => prior.code === issue.code && prior.location === issue.location));
        if (introduced.length) return reject('slotKey', introduced.map(issue => issue.message).join('；'));
      }
      onChange(nextDefinition);
      onClose();
    } catch (caught) {
      reject('slotKey', caught instanceof Error ? caught.message : '结果槽位无法保存');
    }
  }

  return <Drawer
    title={existing === undefined ? '新增结果槽位' : '编辑结果槽位'}
    aria-label={existing === undefined ? '新增结果槽位' : '编辑结果槽位'}
    open={open}
    returnFocusTo={returnFocusTo}
    onClose={() => void editor.close()}
    width={500}
    destroyOnClose
    footer={<Space wrap><Button onClick={() => void editor.close()}>取消</Button><Button type="primary" disabled={!editable} onClick={save}>保存结果槽位</Button></Space>}
  >
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="槽位键"><Input {...field('slotKey')} aria-label="槽位键" disabled={!editable} value={state.slotKey} onChange={({ target: { value } }) => setState(current => ({ ...current, slotKey: value }))} />{feedback('slotKey')}</Form.Item>
      <Form.Item label="Slot 类型"><Select showSearch optionFilterProp="label" aria-label="Slot 类型" disabled={!editable} value={state.type} options={Object.entries(resultSlotLabels).map(([value, label]) => ({ value, label }))} onChange={setType} /></Form.Item>
      {state.type === 'SCALAR' && sourceSelect('cellKey', '单元格', sourceOptions.cells)}
      {state.type === 'TABLE' && <>
        <Form.Item label="表格来源"><Radio.Group disabled={!editable} value={state.tableSourceType} onChange={(event) => setTableSourceType(event.target.value)}>
          <Radio value="DATASET">数据集</Radio><Radio value="REGION">重复区域</Radio><Radio value="SLOT">来源 Slot</Radio>
        </Radio.Group></Form.Item>
        {state.tableSourceType === 'DATASET' && sourceSelect('datasetKey', '数据集来源', sourceOptions.datasets)}
        {state.tableSourceType === 'REGION' && sourceSelect('regionKey', '重复区域来源', sourceOptions.regions)}
        {state.tableSourceType === 'SLOT' && sourceSelect('sourceSlotKey', '来源 Slot', sourceOptions.tableSlots)}
      </>}
      {state.type === 'CELL_RANGE' && <>
        {sourceSelect('startCellKey', '起始单元格', sourceOptions.cells)}
        {sourceSelect('endCellKey', '结束单元格', rangeEndOptions)}
      </>}
      {state.type === 'CHART' && <>
        {sourceSelect('tableSlotKey', '图表表格来源', sourceOptions.tableSlots)}
        {sourceSelect('dimensionColumnKey', '图表维度列', chartColumns.map(option))}
        <Form.Item label="图表度量列">
          <Space direction="vertical">{measureColumns.map(columnKey => {
            const name = 'measureColumnKeys/' + columnKey;
            const stale = !chartColumns.includes(columnKey);
            return <div key={columnKey}>
              <Checkbox {...field(name)} aria-label={`图表度量列 ${columnKey}`} disabled={!editable || !state.tableSlotKey}
                checked={state.measureColumnKeys.includes(columnKey)}
                onChange={event => {
                  const checked = event.target.checked;
                  setState(current => ({ ...current, measureColumnKeys: checked
                    ? [...current.measureColumnKeys, columnKey]
                    : current.measureColumnKeys.filter(key => key !== columnKey) }));
                  if (stale) focus(chartColumns.length ? 'measureColumnKeys/' + chartColumns[0] : 'tableSlotKey');
                }}>
                {columnKey}{stale && '（已失效，取消勾选移除）'}
              </Checkbox>
              {feedback(name)}
            </div>;
          })}</Space>
        </Form.Item>
      </>}
    </Form>
  </Drawer>;
}

function slotState(slot: ReportResultSlotDefinition | undefined): SlotState {
  if (slot === undefined) return emptyState('SCALAR');
  if (slot.type === 'SCALAR') return { ...emptyState('SCALAR'), slotKey: slot.slotKey, cellKey: slot.cellKey };
  if (slot.type === 'CELL_RANGE') return { ...emptyState('CELL_RANGE'), slotKey: slot.slotKey, startCellKey: slot.startCellKey, endCellKey: slot.endCellKey };
  if (slot.type === 'CHART') return { ...emptyState('CHART'), slotKey: slot.slotKey, tableSlotKey: slot.chartSpec.tableSlotKey, dimensionColumnKey: slot.chartSpec.dimensionColumnKey, measureColumnKeys: [...slot.chartSpec.measureColumnKeys] };
  if ('datasetKey' in slot) return { ...emptyState('TABLE'), slotKey: slot.slotKey, tableSourceType: 'DATASET', datasetKey: slot.datasetKey };
  if ('regionKey' in slot) return { ...emptyState('TABLE'), slotKey: slot.slotKey, tableSourceType: 'REGION', regionKey: slot.regionKey };
  return { ...emptyState('TABLE'), slotKey: slot.slotKey, tableSourceType: 'SLOT', sourceSlotKey: slot.sourceSlotKey };
}

function emptyState(type: SlotType): SlotState {
  return { slotKey: '', type, tableSourceType: 'DATASET', measureColumnKeys: [] };
}

function buildSlot(state: SlotState, chartColumns: string[]): ReportResultSlotDefinition | ResourceIssue {
  const { type, cellKey, startCellKey, endCellKey, tableSlotKey, dimensionColumnKey, measureColumnKeys } = state;
  const slotKey = state.slotKey.trim();
  switch (type) {
    case 'SCALAR':
      if (!cellKey) return { field: 'cellKey', message: '请选择单元格' };
      return { type, slotKey, cellKey };
    case 'TABLE':
      if (state.tableSourceType === 'DATASET') {
        if (!state.datasetKey) return { field: 'datasetKey', message: '请选择数据集来源' };
        return { type, slotKey, datasetKey: state.datasetKey };
      }
      if (state.tableSourceType === 'REGION') {
        if (!state.regionKey) return { field: 'regionKey', message: '请选择重复区域来源' };
        return { type, slotKey, regionKey: state.regionKey };
      }
      if (!state.sourceSlotKey) return { field: 'sourceSlotKey', message: '请选择来源 Slot' };
      return { type, slotKey, sourceSlotKey: state.sourceSlotKey };
    case 'CELL_RANGE':
      if (!startCellKey) return { field: 'startCellKey', message: '请选择起始单元格' };
      if (!endCellKey) return { field: 'endCellKey', message: '请选择结束单元格' };
      return { type, slotKey, startCellKey, endCellKey };
    case 'CHART':
      if (!tableSlotKey) return { field: 'tableSlotKey', message: '请选择图表表格来源' };
      if (!chartColumns.length && (!dimensionColumnKey || !measureColumnKeys.length)) return { field: 'tableSlotKey', message: '请选择有可用列的表格来源' };
      if (!dimensionColumnKey) return { field: 'dimensionColumnKey', message: '请选择图表维度列' };
      if (!measureColumnKeys.length) return { field: 'measureColumnKeys/' + chartColumns[0], message: '图表至少需要一个度量列' };
      return { type, slotKey, chartSpec: { tableSlotKey, dimensionColumnKey, measureColumnKeys } };
  }
}

function option(value: string) {
  return { value, label: value };
}
