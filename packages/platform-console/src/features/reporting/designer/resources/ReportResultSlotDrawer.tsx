import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { Alert, Button, Checkbox, Form, Input, Radio, Select, Space } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';

import type { ReportDefinitionPayload, ReportResultSlotDefinition } from '../../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { renameReportResource, validateReportResourceKey } from './reportResourceModel';
import {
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
  const [error, setError] = useState<string>();
  const dirty = JSON.stringify(state) !== JSON.stringify(slotState(existing));
  const editor = useEditorInteraction({ open, identity: slotKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useEffect(() => {
    if (open) {
      setState(slotState(existing));
      setError(undefined);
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
  const rangeDiagnostics = useMemo(() => state.type !== 'CELL_RANGE' ? [] : validateResultSlotGraph(
    definition.resultSlots,
    definition,
    catalogDatasets
  ).filter((diagnostic) => diagnostic.location.startsWith(`resultSlots/${state.slotKey}/`)), [catalogDatasets, definition, state.slotKey, state.type]);
  const chartDiagnostics = useMemo(() => state.type !== 'CHART' ? [] : validateResultSlotGraph(
    definition.resultSlots,
    definition,
    catalogDatasets
  ).filter((diagnostic) => diagnostic.location.startsWith(`resultSlots/${state.slotKey}/chartSpec/`)), [catalogDatasets, definition, state.slotKey, state.type]);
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

  function save() {
    const nextKey = state.slotKey.trim();
    const keyError = validateReportResourceKey(nextKey, definition.resultSlots.map((slot) => slot.slotKey), existing?.slotKey);
    if (keyError !== undefined) {
      setError(keyError);
      return;
    }
    const nextSlot = buildSlot({ ...state, slotKey: nextKey });
    if (nextSlot === undefined) {
      setError('请完整填写当前 Slot 类型所需配置');
      return;
    }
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
        .filter((diagnostic) => diagnostic.severity === 'ERROR');
      if (blocking.length > 0) {
        setError(blocking.map((diagnostic) => diagnostic.message).join('；'));
        return;
      }
      onChange(nextDefinition);
      onClose();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '结果槽位无法保存');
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
    {error !== undefined && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="槽位键"><Input aria-label="槽位键" disabled={!editable} value={state.slotKey} onChange={(event) => setState((current) => ({ ...current, slotKey: event.target.value }))} /></Form.Item>
      <Form.Item label="Slot 类型"><Select showSearch optionFilterProp="label" aria-label="Slot 类型" disabled={!editable} value={state.type} options={Object.entries(resultSlotLabels).map(([value, label]) => ({ value, label }))} onChange={setType} /></Form.Item>
      {state.type === 'SCALAR' && <Form.Item label="单元格"><Select showSearch optionFilterProp="label" aria-label="单元格" disabled={!editable} value={state.cellKey} options={sourceOptions.cells} onChange={(cellKey) => setState((current) => ({ ...current, cellKey }))} /></Form.Item>}
      {state.type === 'TABLE' && <>
        <Form.Item label="表格来源"><Radio.Group disabled={!editable} value={state.tableSourceType} onChange={(event) => setTableSourceType(event.target.value)}>
          <Radio value="DATASET">数据集</Radio><Radio value="REGION">重复区域</Radio><Radio value="SLOT">来源 Slot</Radio>
        </Radio.Group></Form.Item>
        {state.tableSourceType === 'DATASET' && <Form.Item label="数据集来源"><Select showSearch optionFilterProp="label" aria-label="数据集来源" disabled={!editable} value={state.datasetKey} options={sourceOptions.datasets} onChange={(datasetKey) => setState((current) => ({ ...current, datasetKey }))} /></Form.Item>}
        {state.tableSourceType === 'REGION' && <Form.Item label="重复区域来源"><Select showSearch optionFilterProp="label" aria-label="重复区域来源" disabled={!editable} value={state.regionKey} options={sourceOptions.regions} onChange={(regionKey) => setState((current) => ({ ...current, regionKey }))} /></Form.Item>}
        {state.tableSourceType === 'SLOT' && <Form.Item label="来源 Slot"><Select showSearch optionFilterProp="label" aria-label="来源 Slot" disabled={!editable} value={state.sourceSlotKey} options={sourceOptions.tableSlots} onChange={(sourceSlotKey) => setState((current) => ({ ...current, sourceSlotKey }))} /></Form.Item>}
      </>}
      {state.type === 'CELL_RANGE' && <>
        <Form.Item label="起始单元格"><Select showSearch optionFilterProp="label" aria-label="起始单元格" disabled={!editable} value={state.startCellKey} options={sourceOptions.cells} onChange={setRangeStartCell} /></Form.Item>
        <Form.Item label="结束单元格"><Select showSearch optionFilterProp="label" aria-label="结束单元格" disabled={!editable || state.startCellKey === undefined} value={state.endCellKey} options={rangeEndOptions} onChange={(endCellKey) => setState((current) => ({ ...current, endCellKey }))} /></Form.Item>
        {rangeDiagnostics.map((diagnostic) => <Alert key={`${diagnostic.code}-${diagnostic.location}`} type="error" showIcon message={diagnostic.message} style={{ marginBottom: 12 }} />)}
      </>}
      {state.type === 'CHART' && <>
        <Form.Item label="图表表格来源"><Select showSearch optionFilterProp="label" aria-label="图表表格来源" disabled={!editable} value={state.tableSlotKey} options={sourceOptions.tableSlots} onChange={(tableSlotKey) => setState((current) => ({ ...current, tableSlotKey, dimensionColumnKey: undefined, measureColumnKeys: [] }))} /></Form.Item>
        <Form.Item label="图表维度列"><Select showSearch optionFilterProp="label" aria-label="图表维度列" disabled={!editable || state.tableSlotKey === undefined} value={state.dimensionColumnKey} options={chartColumns.map(option)} onChange={(dimensionColumnKey) => setState((current) => ({ ...current, dimensionColumnKey }))} /></Form.Item>
        <Form.Item label="图表度量列"><Space direction="vertical">{chartColumns.map((columnKey) => <Checkbox key={columnKey} aria-label={`图表度量列 ${columnKey}`} disabled={!editable || state.tableSlotKey === undefined} checked={state.measureColumnKeys.includes(columnKey)} onChange={(event) => setState((current) => ({ ...current, measureColumnKeys: event.target.checked ? [...current.measureColumnKeys, columnKey] : current.measureColumnKeys.filter((key) => key !== columnKey) }))}>{columnKey}</Checkbox>)}</Space></Form.Item>
        {chartDiagnostics.map((diagnostic) => <Alert key={`${diagnostic.code}-${diagnostic.location}`} type="error" showIcon message={diagnostic.message} style={{ marginBottom: 12 }} />)}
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

function buildSlot(state: SlotState): ReportResultSlotDefinition | undefined {
  switch (state.type) {
    case 'SCALAR': return state.cellKey === undefined ? undefined : { slotKey: state.slotKey, type: 'SCALAR', cellKey: state.cellKey };
    case 'TABLE':
      if (state.tableSourceType === 'DATASET') return state.datasetKey === undefined ? undefined : { slotKey: state.slotKey, type: 'TABLE', datasetKey: state.datasetKey };
      if (state.tableSourceType === 'REGION') return state.regionKey === undefined ? undefined : { slotKey: state.slotKey, type: 'TABLE', regionKey: state.regionKey };
      return state.sourceSlotKey === undefined ? undefined : { slotKey: state.slotKey, type: 'TABLE', sourceSlotKey: state.sourceSlotKey };
    case 'CELL_RANGE': return state.startCellKey === undefined || state.endCellKey === undefined
      ? undefined : { slotKey: state.slotKey, type: 'CELL_RANGE', startCellKey: state.startCellKey, endCellKey: state.endCellKey };
    case 'CHART': return state.tableSlotKey === undefined || state.dimensionColumnKey === undefined || state.measureColumnKeys.length === 0
      ? undefined : { slotKey: state.slotKey, type: 'CHART', chartSpec: { tableSlotKey: state.tableSlotKey, dimensionColumnKey: state.dimensionColumnKey, measureColumnKeys: [...state.measureColumnKeys] } };
  }
}

function option(value: string) {
  return { value, label: value };
}
