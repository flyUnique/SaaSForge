import { DeleteOutlined, EditOutlined } from '@ant-design/icons';
import { Alert, Button, Space, Tooltip, Typography } from 'antd';
import { useCallback, useEffect, useImperativeHandle, useRef, type Ref, useState, type ComponentType, type ReactNode } from 'react';

import type { ReportDefinitionPayload, ReportValidationIssueView } from '../../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../../entities/reporting/rendererTypes';
import type { PageResult } from '../../../../shared/api/pageTypes';
import type { ReportCatalogDataset } from '../../../../shared/api/reportingApi';
import { DetailDrawer } from '../../../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../../../shared/design/useFeedback';
import { valueTypeLabels } from '../../parameters/parameterLabels';
import { shareReportModuleLoad } from '../reportWorkspaceModules';
import { useReportWorkspaceModule } from '../useReportWorkspaceModule';
import {
  removeReportResource, ReportResourceInUseError, reportResourceDiagnostics, resourceTargetFromValidationIssue,
  resourceTypeLabels, selectedRenderer, structuredResourceTarget, workbookReference, type RendererCatalogStatus,
  type ReportResourceDiagnostic, type ReportResourceTarget, type ReportWorkbookReference
} from './reportResourceModel';
import { resultSlotLabels } from './reportResultSlotModel';
import { isUnavailablePinnedDataset } from './reportDatasetBindingModel';
import { ReportResultViewPanel } from '../ReportResultViewPanel';

const ReportDatasetBindingDrawer = resourceDrawer('数据集编辑器', async () => (await import('./ReportDatasetBindingDrawer')).ReportDatasetBindingDrawer);
const ReportParameterDrawer = resourceDrawer('参数编辑器', async () => (await import('./ReportParameterDrawer')).ReportParameterDrawer);
const ReportResultSlotDrawer = resourceDrawer('结果槽位编辑器', async () => (await import('./ReportResultSlotDrawer')).ReportResultSlotDrawer);

function resourceDrawer<P extends { open: boolean; onClose: () => void }>(label: string, load: () => Promise<ComponentType<P>>) {
  const loadDrawer = shareReportModuleLoad(load);
  return function ResourceDrawer(props: P) {
    const { value: Editor, fallback } = useReportWorkspaceModule(loadDrawer, label, label, props.open);
    if (Editor) return <Editor {...props} />;
    if (!props.open) return null;
    return <DetailDrawer open title={label} onClose={props.onClose}>{fallback}</DetailDrawer>;
  };
}

export type ReportResourceEditorTarget = {
  type: ReportResourceTarget['type'];
  key?: string;
  trigger?: HTMLElement;
};

export type ReportResourcePanelProps = {
  definition: ReportDefinitionPayload;
  catalogDatasets: ReportCatalogDataset[];
  catalogPage?: PageResult<ReportCatalogDataset>;
  checkingDatasets?: boolean;
  onLocateReference?: (target: ReportWorkbookReference) => void;
  editResource?: Ref<(target: ReportResourceEditorTarget) => void>;
  diagnostics?: readonly ReportResourceDiagnostic[];
  rendererCatalog: ReportRendererCatalogItem[];
  rendererCatalogStatus?: RendererCatalogStatus;
  validationIssues?: ReportValidationIssueView[];
  disabled: boolean;
  onEditingChange?: (editing: boolean) => void;
  onChange: (nextDefinition: ReportDefinitionPayload) => void;
};

export function ReportResourcePanel({
  definition,
  catalogDatasets,
  catalogPage,
  checkingDatasets = false,
  editResource,
  onLocateReference,
  diagnostics: checkedResources,
  rendererCatalog,
  rendererCatalogStatus = 'READY',
  validationIssues = [],
  disabled,
  onChange,
  onEditingChange
}: ReportResourcePanelProps) {
  const confirm = useConfirmAction();
  const blocked = useRef<HTMLDivElement>(null);
  type ResourceType = ReportResourceTarget['type'];
  const [editor, setEditor] = useState<ReportResourceEditorTarget & { index: number; open: boolean }>();
  const buttons = useRef(new Map<string, HTMLButtonElement>());
  const [referenceError, setReferenceError] = useState<ReportResourceInUseError>();
  useEffect(() => { if (referenceError) blocked.current?.focus(); }, [referenceError]);
  useEffect(() => { setReferenceError(undefined); }, [definition]);
  const [editingSources, setEditingSources] = useState({ parameter: false, dataset: false, slot: false, renderer: false });
  const updateEditing = useCallback((source: keyof typeof editingSources, editing: boolean) => {
    setEditingSources(current => current[source] === editing ? current : { ...current, [source]: editing });
  }, []);
  const parameterEditing = useCallback((editing: boolean) => updateEditing('parameter', editing), [updateEditing]);
  const datasetEditing = useCallback((editing: boolean) => updateEditing('dataset', editing), [updateEditing]);
  const slotEditing = useCallback((editing: boolean) => updateEditing('slot', editing), [updateEditing]);
  const rendererEditing = useCallback((editing: boolean) => updateEditing('renderer', editing), [updateEditing]);
  const editing = Object.values(editingSources).some(Boolean);
  const editingCallback = useRef(onEditingChange);
  editingCallback.current = onEditingChange;
  useEffect(() => { editingCallback.current?.(editing); }, [editing]);
  useEffect(() => () => editingCallback.current?.(false), []);

  function buttonRef(id: string) {
    return (node: HTMLButtonElement | null) => {
      if (node) buttons.current.set(id, node);
      else buttons.current.delete(id);
    };
  }

  function resourceKeys(type: ResourceType) {
    switch (type) {
      case 'PARAMETER': return definition.parameters.map(item => item.parameterKey);
      case 'DATASET': return definition.datasets.map(item => item.datasetKey);
      case 'SLOT': return definition.resultSlots.map(item => item.slotKey);
    }
  }

  function openResource(target?: ReportResourceEditorTarget) {
    if (!target) return;
    setReferenceError(undefined);
    const index = target.key === undefined ? -1 : resourceKeys(target.type).indexOf(target.key);
    setEditor({ ...target, index, open: true });
  }

  function drawer(type: ResourceType) {
    const current = editor?.type === type ? editor : undefined;
    return {
      open: Boolean(current?.open),
      onClose: () => setEditor(previous => previous?.type === type ? { ...previous, open: false } : previous),
      returnFocusTo: () => {
        if (!current) return;
        if (current.trigger?.isConnected) return current.trigger;
        // The lazy loading drawer is replaced on first use. A rename also replaces
        // its row, but preserves its position within this resource group.
        const create = buttons.current.get(type);
        if (current.key === undefined) return create;
        const key = resourceKeys(type)[current.index] ?? current.key;
        return buttons.current.get(type + ':' + current.key) ?? buttons.current.get(type + ':' + key) ?? create;
      }
    };
  }

  const diagnostics = checkedResources ?? reportResourceDiagnostics(definition, catalogDatasets, selectedRenderer(definition, rendererCatalog), rendererCatalogStatus, checkingDatasets);
  const backendDiagnostics = validationIssues.map((issue) => ({ issue, target: resourceTargetFromValidationIssue(issue) }));

  useImperativeHandle(editResource, () => openResource);

  async function removeResource(target: ReportResourceTarget) {
    try {
      const next = removeReportResource(definition, target, selectedRenderer(definition, rendererCatalog));
      setReferenceError(undefined);
      await confirm({
        title: `删除${resourceTypeLabels[target.type]}“${target.key}”？`,
        content: '删除只影响当前草稿，已发布版本保持不变。',
        danger: true, okText: '确认删除', returnFocusTo: () => buttons.current.get(target.type),
        onConfirm: async () => onChange(next)
      });
    } catch (caught) {
      if (caught instanceof ReportResourceInUseError) setReferenceError(caught);
      else throw caught;
    }
  }

  function resourceItem(target: ReportResourceTarget, description: ReactNode, locked = false) {
    const label = `${resourceTypeLabels[target.type]} ${target.key}`;
    const unavailable = disabled || (target.type === 'DATASET' && checkingDatasets);
    return <li key={target.key} className="report-resource-item">
      <div>
        <span className="report-resource-key" title={target.key}>{target.key}</span>
        <div className="report-resource-description">{description}</div>
      </div>
      <Tooltip title={`编辑${label}`}>
        <Button ref={buttonRef(target.type + ':' + target.key)} type="text" disabled={unavailable} icon={<EditOutlined />} aria-label={`编辑${label}`} onClick={() => openResource(target)} />
      </Tooltip>
      <Tooltip title={`删除${label}`}>
        <Button type="text" disabled={unavailable || locked} danger icon={<DeleteOutlined />} aria-label={`删除${label}`} onClick={() => void removeResource(target)} />
      </Tooltip>
    </li>;
  }

  function locateReference(location: string) {
    const resource = structuredResourceTarget(location.split('/'));
    if (resource) return <Button type="link" size="small"
      disabled={disabled || (resource.type === 'DATASET' && checkingDatasets)}
      aria-label={`定位${resourceTypeLabels[resource.type]} ${resource.key}`} onClick={() => openResource(resource)}>定位</Button>;
    const target = workbookReference(location);
    if (target && onLocateReference) return <Button type="link" size="small" disabled={disabled}
      aria-label={`定位${target.type === 'CELL' ? '单元格' : '重复区域'} ${target.key}`}
      onClick={() => onLocateReference(target)}>定位</Button>;
  }

  return <section aria-label="报表资源">
    <Typography.Text strong>资源目录</Typography.Text>
    {referenceError !== undefined && <div ref={blocked} tabIndex={-1} className="report-resource-blocked">
      <Alert type="warning" message="资源仍被引用，无法删除" closable onClose={() => setReferenceError(undefined)}
        description={<ul>{referenceError.references.map(reference => <li key={reference.location}>
          {reference.label}{locateReference(reference.location)}
        </li>)}</ul>} />
    </div>}
    {diagnostics.map((diagnostic) => <Alert key={`${diagnostic.code}-${diagnostic.location}`} type={diagnostic.severity === 'ERROR' ? 'error' : 'warning'} showIcon message={diagnostic.message} style={{ marginTop: 12 }} />)}
    {backendDiagnostics.map(({ issue, target }) => <Alert key={`backend-${issue.code}-${issue.location}`} type="error" showIcon message={target === undefined
      ? `${issue.code} · ${issue.location}`
      : <Space><span>{issue.code} · {issue.location}</span><Button type="link" size="small" aria-label={`定位 ${issue.code} ${issue.location}`} onClick={() => openResource(target)}>定位</Button></Space>} style={{ marginTop: 12 }} />)}
    <ResourceSection title="参数" disabled={disabled} createRef={buttonRef('PARAMETER')} onCreate={() => openResource({ type: 'PARAMETER' })}>
      {definition.parameters.map(parameter => resourceItem({ type: 'PARAMETER', key: parameter.parameterKey },
        valueTypeLabels[parameter.valueType] + (parameter.required ? ' · 必填' : '')))}
    </ResourceSection>
    <ResourceSection title="数据集" disabled={disabled || checkingDatasets} createRef={buttonRef('DATASET')} onCreate={() => openResource({ type: 'DATASET' })}>
      {definition.datasets.map(dataset => {
        const metadata = catalogDatasets.find(item => item.datasetVersionId === dataset.datasetVersionId);
        const unavailable = isUnavailablePinnedDataset(dataset, catalogDatasets);
        return resourceItem({ type: 'DATASET', key: dataset.datasetKey }, <>
          <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>{metadata?.datasetName ?? dataset.datasetVersionId ?? '未绑定版本'}</Typography.Text>
          {metadata?.boundOnly && <Typography.Text type="warning">历史版本 · 只读</Typography.Text>}
          {!checkingDatasets && unavailable && <Typography.Text type="danger">固定版本目录元数据不可用，无法删除</Typography.Text>}
        </>, unavailable);
      })}
    </ResourceSection>
    <ResourceSection title="结果槽位" disabled={disabled} createRef={buttonRef('SLOT')} onCreate={() => openResource({ type: 'SLOT' })}>
      {definition.resultSlots.map(slot => resourceItem({ type: 'SLOT', key: slot.slotKey }, resultSlotLabels[slot.type]))}
    </ResourceSection>
    <div className="report-resource-group">
      <ReportResultViewPanel draft={definition} rendererCatalog={rendererCatalog} showSlotDiagnostics={false} disabled={disabled} onChange={onChange} onEditingChange={rendererEditing} />
    </div>
    <ReportParameterDrawer
      definition={definition}
      parameterKey={editor?.type === 'PARAMETER' ? editor.key : undefined}
      {...drawer('PARAMETER')}
      disabled={disabled}
      onEditingChange={parameterEditing}
      onChange={onChange}
    />
    <ReportDatasetBindingDrawer
      definition={definition}
      datasetKey={editor?.type === 'DATASET' ? editor.key : undefined}
      catalogDatasets={catalogDatasets}
      catalogPage={catalogPage}
      {...drawer('DATASET')}
      disabled={disabled || checkingDatasets}
      onEditingChange={datasetEditing}
      onChange={onChange}
    />
    <ReportResultSlotDrawer
      definition={definition}
      slotKey={editor?.type === 'SLOT' ? editor.key : undefined}
      catalogDatasets={catalogDatasets}
      renderer={selectedRenderer(definition, rendererCatalog)}
      {...drawer('SLOT')}
      disabled={disabled}
      onEditingChange={slotEditing}
      onChange={onChange}
    />
  </section>;
}

function ResourceSection({ title, disabled, createRef, onCreate, children }: {
  title: string; disabled: boolean; createRef: Ref<HTMLButtonElement>; onCreate: () => void; children: ReactNode[];
}) {
  return <section className="report-resource-group" aria-label={title}>
    <div className="report-resource-head">
      <Typography.Text strong>{title}</Typography.Text>
      <Button ref={createRef} type="link" disabled={disabled} onClick={onCreate}>新增{title}</Button>
    </div>
    {children.length ? <ul>{children}</ul> : <Typography.Text type="secondary">暂无{title}</Typography.Text>}
  </section>;
}
