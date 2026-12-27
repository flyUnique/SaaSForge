import { useBiEditorLoad } from '../resource-editor/useBiEditorLoad';
import { usePagedCatalog } from '../../../shared/hooks/usePagedCatalog';
import type { PageResult } from '../../../shared/api/pageTypes';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { useBiMetadataSave } from '../resource-editor/useBiMetadataSave';
import { useBiDraftChanges } from '../resource-editor/useBiDraftChanges';
import { BiFieldError, biMetadataValues } from '../resource-editor/biEditorFields';
import { BiMetadataFields } from '../resource-editor/BiMetadataFields';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { BiDefinitionNotice, BiEditorError, focusBiFeedback } from '../resource-editor/BiEditorFeedback';
import { useBiEditorAction } from '../resource-editor/useBiEditorAction';
import { Alert, Button, Card, Form, Input, Select, Space, Typography } from 'antd';
import type { Layout } from 'react-grid-layout';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';

import type { BiValidationResult } from '../../../entities/bi/commonTypes';
import type { BiDashboardFilterBinding, BiDashboardRendererSpec, BiDashboardVersion, BiDashboardWidget } from '../../../entities/bi/dashboardTypes';
import type { BiChartSummary } from '../../../entities/bi/visualizationTypes';
import {
  createDashboard,
  getDashboard,
  getDashboardVersion,
  getChart,
  getChartVersion,
  listCharts,
  previewDashboardVersion,
  publishDashboardVersion,
  updateDashboardDraft,
  updateDashboardMetadata,
  validateDashboardVersion
} from '../../../shared/api/biApi';
import { BiValidationSummary } from '../resource-editor/BiValidationSummary';
import type { BiLifecyclePermissions } from '../resource-editor/biLifecycleModel';
import { AnalyticsEditorShell } from '../workspace/AnalyticsEditorShell';
import {
  dashboardRendererCatalog,
  dashboardRendererOptions,
  dashboardRendererSlots,
  resolveDashboardRendererRegistration
} from '../dashboard-viewer/dashboardRenderers';
import { DashboardFilterEditor } from './DashboardFilterEditor';
import { DashboardGrid } from './DashboardGrid';
import { DashboardWidgetInspector } from './DashboardWidgetInspector';
import type { DashboardDraftWidget } from './dashboardLayoutModel';
import {
  addWidget,
  applyGridLayout,
  dashboardCapacityIssues,
  normalizeWidgetKey,
  resolveWidgetCollisions,
  widgetKeyIssue,
  widgetTitleIssue
} from './dashboardLayoutModel';
import './dashboardDesigner.css';

type DashboardDesignerProps = {
  versionId?: string;
  permissions: BiLifecyclePermissions;
  embedded?: boolean;
  onSaved?: (version: BiDashboardVersion) => void;
  onPublished?: (version: BiDashboardVersion) => void;
};

type DashboardRendererMode = 'GRID' | string;

const emptyWidget: DashboardDraftWidget = {
  widgetKey: '',
  chartVersionId: '',
  x: 0,
  y: 0,
  w: 4,
  h: 3,
  title: ''
};

export function DashboardDesigner({
  versionId: initialVersionId,
  permissions,
  embedded = false,
  onSaved,
  onPublished
}: DashboardDesignerProps) {
  const { message } = useFeedback();
  const confirm = useConfirmAction();
  const changes = useBiDraftChanges();
  const metadata = useBiMetadataSave(getDashboard, updateDashboardMetadata);
  const [loadedVersion, setLoadedVersion] = useState<BiDashboardVersion>();
  const [basics, setBasics] = useState(() => biMetadataValues());
  const { code, name, description } = basics;
  const [chartPage, setChartPage] = useState<PageResult<BiChartSummary>>();
  const chartSearch = usePagedCatalog(chartPage, query => listCharts({ ...query, enabled: true, versionStatus: 'PUBLISHED' }), item => item.chartId, '图表');
  const [pinnedLabels, setPinnedLabels] = useState<Record<string, string>>({});
  const [draftWidget, setDraftWidget] = useState<DashboardDraftWidget>();
  const [widgets, setWidgets] = useState<DashboardDraftWidget[]>([]);
  const [filterBindings, setFilterBindings] = useState<BiDashboardFilterBinding[]>([]);
  const [rendererMode, setRendererMode] = useState<DashboardRendererMode>('GRID');
  const [rendererDirty, setRendererDirty] = useState(false);
  const [rendererSlots, setRendererSlots] = useState<Record<string, string>>({});
  const [rendererOptions, setRendererOptions] = useState<Record<string, string>>({});
  const [selectedWidgetKey, setSelectedWidgetKey] = useState<string>();
  const [versionId, setVersionId] = useState<string>();
  const [versionNo, setVersionNo] = useState<string>();
  const [validation, setValidation] = useState<BiValidationResult>();
  const [error, setError] = useState<string>();
  const [widgetError, setWidgetError] = useState<string>();
  // Keep invalid input out of grid identities, renderer slots and filter bindings.
  const [rejectedKey, setRejectedKey] = useState<string>();
  const dirty = changes.dirty || rejectedKey !== undefined;
  const addingWidget = draftWidget !== undefined;
  const operation = useBiEditorAction(initialVersionId, addingWidget ? setWidgetError : setError);
  const fields = useBiFieldFeedback(initialVersionId, operation.pending);
  const [previewWarning, setPreviewWarning] = useState<string>();
  const [previewDefinition, setPreviewDefinition] = useState<BiDashboardVersion>();
  const previewHeading = useRef<HTMLHeadingElement>(null);
  useLayoutEffect(() => {
    if (previewDefinition?.status === 'DRAFT') focusBiFeedback(previewHeading.current);
  }, [previewDefinition]);
  useEffect(() => {
    setPreviewDefinition(undefined);
    setPreviewWarning(undefined);
  }, [initialVersionId, changes.definitionDirty]);

  const immutableDefinition = Boolean(loadedVersion && loadedVersion.status !== 'DRAFT');
  const publishedPreview = previewDefinition?.status === 'PUBLISHED';
  const addWidgetLabel = addingWidget && widgets.length > 0 ? '确认添加' : '添加 Widget';
  const selectedWidget = draftWidget ?? widgets.find(widget => widget.widgetKey === selectedWidgetKey) ?? emptyWidget;
  const offPageCharts = [...new Set([...widgets, draftWidget].map(widget => widget?.chartVersionId)
    .filter(id => id && !chartPage?.items.some(chart => chart.currentPublishedVersionId === id)))].sort().join(',');
  useEffect(() => {
    if (!offPageCharts || !chartPage) return;
    let active = true;
    void Promise.all(offPageCharts.split(',').map(async id => {
      try {
        const chartVersion = await getChartVersion(id);
        if (chartVersion.versionId === id) {
          const chart = await getChart(chartVersion.chartId);
          if (chart.chartId === chartVersion.chartId && chart.enabled && chart.currentPublishedVersionId === id) {
            return [id, `${chart.name} (${chart.code})`];
          }
        }
      } catch {
        // Keep the pinned ID even when metadata is no longer available.
      }
      return [id, `图表版本 ID ${id} 暂不可用`];
    })).then(entries => { if (active) setPinnedLabels(Object.fromEntries(entries)); });
    return () => { active = false; };
  }, [offPageCharts, chartPage]);
  const chartLabelByVersionId = useMemo(() => ({
    ...pinnedLabels,
    ...Object.fromEntries((chartPage?.items ?? [])
      .filter(chart => chart.currentPublishedVersionId)
      .map(chart => [chart.currentPublishedVersionId ?? '', `${chart.name} (${chart.code})`]))
  }), [chartPage, pinnedLabels]);
  const widgetOptions = useMemo(() => widgets.map((widget) => ({
    label: `${widget.title.trim() || widget.widgetKey} (${widget.widgetKey})`,
    value: widget.widgetKey
  })), [widgets]);
  const capacityIssues = dashboardCapacityIssues({
    widgets,
    filters: [],
    uniqueDatasetVersionIds: []
  });
  const rendererCatalog = useMemo(() => dashboardRendererCatalog(), []);
  const rendererRegistration = rendererMode === 'GRID'
    ? undefined
    : resolveDashboardRendererRegistration(rendererMode);

  const loadInitial = useCallback(async (isActive: () => boolean) => {
    setError(undefined);
    const page = await listCharts({
      pageNo: 1,
      pageSize: 50,
      enabled: true,
      versionStatus: 'PUBLISHED'
    });
    if (!isActive()) {
      return false;
    }
    setChartPage(page);
    setPinnedLabels({});
    if (initialVersionId) {
      const version = await getDashboardVersion(initialVersionId);
      const dashboard = await getDashboard(version.dashboardId);
      if (!isActive()) {
        return false;
      }
      metadata.initialize(version.dashboardId, dashboard);
      setLoadedVersion(version);
      setBasics(biMetadataValues(dashboard));
      setDraftWidget(undefined);
      setWidgetError(undefined);
      setRejectedKey(undefined);
      setWidgets(version.widgets.map(toDraftWidget));
      setFilterBindings(version.filterBindings);
      setSelectedWidgetKey(version.widgets[0]?.widgetKey);
      applyRendererSpec(version.renderer, version.widgets);
      setVersionId(version.versionId);
      setVersionNo(version.versionNo);
      setValidation(version.validation);
    }
    return true;
  }, [initialVersionId, metadata]);
  const { initialReady, notice } = useBiEditorLoad(initialVersionId, '看板', loadInitial);
  const metadataReadonly = !initialReady || !permissions.canWrite || operation.pending;
  const readonly = metadataReadonly || immutableDefinition;
  const canArrange = !readonly && !addingWidget;
  const canvasHint = !widgets.length || operation.pending ? undefined
    : addingWidget ? '完成添加后可调整布局'
    : canArrange ? '拖拽或调整尺寸后保存草稿' : '选择组件查看配置';

  function checkPendingKey() {
    if (rejectedKey === undefined) return true;
    const issue = widgetKeyIssue(rejectedKey, widgets, selectedWidgetKey);
    if (issue) fields.report(issue);
    return !issue;
  }

  function changeWidgetKey(widgetKey: string) {
    if (addingWidget) {
      fields.clear('widgetKey');
      updateSelectedWidget({ ...selectedWidget, widgetKey });
      return;
    }
    const issue = widgetKeyIssue(widgetKey, widgets, selectedWidgetKey);
    if (issue) {
      setRejectedKey(widgetKey);
      fields.report(issue);
      return;
    }
    setRejectedKey(undefined);
    fields.clear('widgetKey');
    if (widgetKey !== selectedWidgetKey) updateSelectedWidget({ ...selectedWidget, widgetKey });
  }

  function cancelWidget() {
    fields.clear('widgetKey', 'widgetTitle', 'widgetChart');
    setDraftWidget(undefined);
    setWidgetError(undefined);
  }

  async function selectWidget(key: string) {
    if (operation.isLocked() || !checkPendingKey()) return;
    if (addingWidget) {
      if (!await confirm({
        title: '放弃正在添加的 Widget？',
        content: '当前输入尚未添加到看板。',
        okText: '放弃添加', cancelText: '继续添加'
      })) return;
      cancelWidget();
    }
    fields.clear('widgetKey', 'widgetTitle', 'widgetChart');
    setWidgetError(undefined);
    setSelectedWidgetKey(key);
  }

  function addDraftWidget() {
    if (readonly || operation.isLocked() || !checkPendingKey()) return;
    if (!addingWidget && widgets.length) {
      fields.clear('widgetKey', 'widgetTitle', 'widgetChart');
      setWidgetError(undefined);
      const bottom = Math.max(...widgets.map(widget => widget.y + widget.h));
      setDraftWidget({ ...emptyWidget, y: bottom });
      return;
    }
    if (!draftWidget?.chartVersionId) {
      fields.report(new BiFieldError('widgetChart', '请选择已发布 Chart Version'));
      return;
    }
    const widgetKey = normalizeWidgetKey(draftWidget.widgetKey);
    const issue = widgetKeyIssue(widgetKey, widgets) ?? widgetTitleIssue(draftWidget.title);
    if (issue) {
      fields.report(issue);
      return;
    }
    return operation.run('添加 Widget', async isCurrent => {
      const chart = await getChartVersion(draftWidget.chartVersionId);
      if (!isCurrent()) return;
      if (chart.status !== 'PUBLISHED') {
        fields.report(new BiFieldError('widgetChart', '请选择已发布 Chart Version'));
        return;
      }
      const nextWidget = {
        ...draftWidget, widgetKey, chartVersionId: chart.versionId,
        title: draftWidget.title.trim() || chart.chartType
      };
      const next = addWidget(widgets, nextWidget);
      changes.markDirty();
      setWidgets(resolveWidgetCollisions(next));
      setSelectedWidgetKey(nextWidget.widgetKey);
      if (rendererRegistration) {
        const firstEmptySlot = rendererRegistration.dataSlots
          .find((slot) => slot.required && !rendererSlots[slot.slotKey]);
        if (firstEmptySlot) {
          setRendererSlots((current) => ({
            ...current,
            [firstEmptySlot.slotKey]: nextWidget.widgetKey
          }));
        }
      }
      setDraftWidget(undefined);
    });
  }

  function commitWidget(next: DashboardDraftWidget, previousKey: string | undefined, remappedBindings?: BiDashboardFilterBinding[]) {
    if (previousKey === undefined) {
      setDraftWidget(next);
      return;
    }
    changes.markDirty();
    setWidgets(current => resolveWidgetCollisions(current.map(widget => widget.widgetKey === previousKey ? next : widget)));
    setFilterBindings(current => (remappedBindings ?? current).map(binding => binding.widgetKey === previousKey
      ? { ...binding, widgetKey: next.widgetKey } : binding));
    if (previousKey !== next.widgetKey) {
      if (Object.values(rendererSlots).includes(previousKey)) setRendererDirty(true);
      setRendererSlots(current => Object.fromEntries(Object.entries(current).map(([slot, key]) => [slot, key === previousKey ? next.widgetKey : key])));
    }
    setSelectedWidgetKey(current => current === previousKey ? next.widgetKey : current);
  }

  function updateSelectedWidget(next: DashboardDraftWidget) {
    setWidgetError(undefined);
    const previousKey = addingWidget ? undefined : selectedWidgetKey;
    if (next.title !== selectedWidget.title) fields.clear('widgetTitle');
    if (next.chartVersionId !== selectedWidget.chartVersionId) fields.clear('widgetChart');
    const bound = filterBindings.filter(binding => binding.widgetKey === previousKey);
    if (next.chartVersionId === selectedWidget.chartVersionId || bound.length === 0) {
      commitWidget(next, previousKey);
      return;
    }
    void operation.run('替换图表', async isCurrent => {
      const chart = await getChartVersion(next.chartVersionId);
      const hasQueryParameterBinding = bound.some(binding => binding.queryParameterName !== undefined);
      const previousChart = hasQueryParameterBinding ? await getChartVersion(selectedWidget.chartVersionId) : undefined;
      if (!isCurrent()) return;
      const compatible = chart.status === 'PUBLISHED' && bound.every(binding => binding.dimensionVersionId
        ? chart.dimensions.some(dimension => dimension.dimensionVersionId === binding.dimensionVersionId)
        : previousChart?.datasetVersionId === chart.datasetVersionId);
      if (!compatible) {
        fields.report(new BiFieldError('widgetChart', '所选图表与已绑定筛选器不兼容。请选择保留原维度且绑定相同 Dataset Version 的图表，或保留当前图表后编辑其他配置。'));
        return;
      }
      commitWidget(next, previousKey, filterBindings.map(binding => binding.widgetKey === previousKey
        ? { ...binding, chartVersionId: chart.versionId } : binding));
    });
  }

  function handleLayoutChange(layout: Layout) {
    try {
      setWidgets((current) => applyGridLayout(current, layout));
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '布局更新失败');
    }
  }

  function applyRendererSpec(renderer: BiDashboardRendererSpec | undefined, versionWidgets: BiDashboardWidget[]) {
    if (renderer?.rendererType === 'CUSTOM' && renderer.rendererKey) {
      const nextSlots = dashboardRendererSlots(renderer.rendererConfig);
      const registration = resolveDashboardRendererRegistration(renderer.rendererKey);
      if (registration && !nextSlots[registration.dataSlots[0]?.slotKey ?? ''] && versionWidgets[0]) {
        nextSlots[registration.dataSlots[0]?.slotKey ?? ''] = versionWidgets[0].widgetKey;
      }
      setRendererMode(renderer.rendererKey);
      setRendererSlots(nextSlots);
      setRendererOptions(toTextOptions(dashboardRendererOptions(renderer.rendererConfig)));
      return;
    }
    setRendererMode('GRID');
    setRendererSlots({});
    setRendererOptions({});
  }

  function changeRendererMode(value: DashboardRendererMode) {
    setRendererDirty(true);
    setRendererMode(value);
    if (value === 'GRID') {
      setRendererSlots({});
      setRendererOptions({});
      return;
    }
    const registration = resolveDashboardRendererRegistration(value);
    if (registration) {
      const nextSlots: Record<string, string> = {};
      if (widgets[0]) {
        const firstRequiredSlot = registration.dataSlots.find((slot) => slot.required);
        if (firstRequiredSlot) {
          nextSlots[firstRequiredSlot.slotKey] = widgets[0].widgetKey;
        }
      }
      setRendererSlots(nextSlots);
      setRendererOptions({});
    }
  }

  function buildRendererSpec(): BiDashboardRendererSpec {
    if (!rendererDirty && loadedVersion) return loadedVersion.renderer;
    if (rendererMode === 'GRID') {
      return {
        rendererType: 'GRID',
        rendererConfig: {}
      };
    }
    return {
      rendererType: 'CUSTOM',
      rendererKey: rendererMode,
      rendererConfig: rendererConfigWithEdits(
        loadedVersion?.renderer.rendererType === 'CUSTOM' && loadedVersion.renderer.rendererKey === rendererMode
          ? loadedVersion.renderer.rendererConfig : {}, rendererSlots, rendererOptions)

    };
  }

  async function saveDraft() {
    if (!initialReady || !permissions.canWrite) return;
    if (immutableDefinition && changes.definitionDirty) { setError('版本定义只读，请在资源列表创建草稿后修改定义。'); return; }
    const submittedRevision = changes.revision();
    const submittedDefinitionRevision = changes.definitionRevision();
    return operation.run('保存', async (isCurrent) => {
      if (!fields.validMetadata(basics, !versionId) || !checkPendingKey()) return;
      if (loadedVersion && !changes.definitionDirty) {
        await metadata.save(loadedVersion.dashboardId, { name: name.trim(), description: description.trim() || undefined }, isCurrent);
        if (!isCurrent()) return;
        changes.markSaved(submittedRevision);
        onSaved?.(loadedVersion);
        return;
      }
      for (const widget of widgets) {
        const issue = widgetTitleIssue(widget.title);
        if (issue) {
          setSelectedWidgetKey(widget.widgetKey);
          fields.report(issue);
          return;
        }
      }
      if (capacityIssues.length > 0) {
        setError(capacityIssues[0]);
        return;
      }
      const renderer = buildRendererSpec();
      if (renderer.rendererType === 'CUSTOM') {
        const missingSlot = rendererRegistration?.dataSlots
          .find((slot) => slot.required && !rendererSlots[slot.slotKey]?.trim());
        if (missingSlot) {
          setError(`请选择${missingSlot.label}`);
          return;
        }
      }
      const payload = {
        code: code.trim(),
        name: name.trim(),
        description: description.trim() || undefined,
        title: loadedVersion?.title ?? name.trim(),
        subtitle: loadedVersion?.subtitle,
        viewPermissionCode: loadedVersion?.viewPermissionCode,
        versionDescription: loadedVersion ? loadedVersion.description : description.trim() || undefined,
        layout: loadedVersion ? { gridColumns: loadedVersion.gridColumns, rowHeight: loadedVersion.rowHeight, gridGap: loadedVersion.gridGap } : { gridColumns: 12, rowHeight: 32, gridGap: 8 },
        renderer,
        widgets: widgets.map(toDashboardWidget),
        filters: loadedVersion?.filters ?? [],
        filterBindings
      };
      const created = loadedVersion && !changes.definitionDirty ? loadedVersion : versionId && versionNo
        ? await updateDashboardDraft(versionId, {
            ...payload,
            expectedVersionNo: versionNo
          })
        : await createDashboard(payload);
      if (!isCurrent()) return;
      setVersionId(created.versionId);
      setVersionNo(created.versionNo);
      setValidation(created.validation);
      setLoadedVersion(created);
      setFilterBindings(created.filterBindings);
      setRendererDirty(false);
      changes.markDraftSaved(submittedDefinitionRevision);
      await metadata.save(created.dashboardId, { name: payload.name, description: payload.description }, isCurrent);
      if (!isCurrent()) return;
      setPreviewWarning(undefined);
      setPreviewDefinition(undefined);
      changes.markSaved(submittedRevision);
      onSaved?.(created);

    });
  }

  async function validateDraft() {
    if (!initialReady || immutableDefinition || !permissions.canWrite) return;
    return operation.run('校验', async (isCurrent) => {
      if (!versionId || !versionNo) {
        setError('请先保存草稿');
        return;
      }
      await validateDashboardVersion(versionId, versionNo);
      const refreshed = await getDashboardVersion(versionId);
      if (!isCurrent()) return;
      setVersionNo(refreshed.versionNo);
      setLoadedVersion(refreshed);
      setValidation(refreshed.validation);
    });
  }

  async function previewDraft() {
    if (!initialReady || immutableDefinition || addingWidget || dirty || !permissions.canWrite) return;
    if (!versionId || !versionNo) {
      setError('请先保存草稿');
      return;
    }
    return operation.run('预览', async isCurrent => {
      setPreviewWarning(undefined);
      setPreviewDefinition(undefined);
      try {
        const preview = await previewDashboardVersion(versionId, versionNo);
        if (!isCurrent()) return;
        setPreviewDefinition(preview.definition);
        if (preview.validation.valid) message.success('预览通过，已生成下方看板预览');
        else setPreviewWarning('预览完成，存在校验问题');
      } catch (caught) {
        if (isCurrent()) setError(caught instanceof Error && caught.message.trim() ? caught.message : '看板预览失败');
      }
    });
  }

  async function publishDraft() {
    if (!initialReady || immutableDefinition || !permissions.canPublish || dirty || validation?.valid !== true) return;
    return operation.run('发布', async (isCurrent) => {
      if (!versionId || !versionNo) {
        return;
      }
      const published = await publishDashboardVersion(versionId, {
        expectedVersionNo: versionNo,
        expectedDashboardVersionNo: metadata.versionNo() ?? versionNo
      });
      if (!isCurrent()) return;
      setVersionId(published.versionId);
      setVersionNo(published.versionNo);
      setValidation(published.validation);
      metadata.advance(published.dashboardId);
      setLoadedVersion(published);
      setPreviewWarning(undefined);
      setPreviewDefinition(current => current?.versionId === published.versionId ? published : undefined);
      onPublished?.(published);
    });
  }

  const actions = (
    <Space className="bi-dashboard-action-bar" wrap>
      <Button aria-label={immutableDefinition ? '保存信息' : '保存草稿'} disabled={!initialReady || addingWidget || !permissions.canWrite || operation.pending} loading={operation.activeAction === '保存'} onClick={saveDraft}>{immutableDefinition ? '保存信息' : '保存草稿'}</Button>
      <Button aria-label="校验" disabled={!initialReady || immutableDefinition || addingWidget || dirty || !permissions.canWrite || operation.pending || !versionId} loading={operation.activeAction === '校验'} onClick={validateDraft}>校验</Button>
      <Button
        aria-label="预览"
        disabled={!initialReady || immutableDefinition || addingWidget || dirty || !permissions.canWrite || operation.pending || !versionId}
        loading={operation.activeAction === '预览'}
        onClick={previewDraft}
      >预览</Button>
      <Button
        aria-label="发布"
        type="primary"
        disabled={!initialReady || immutableDefinition || addingWidget || dirty || !permissions.canPublish || operation.pending || !versionId || widgets.length === 0 || capacityIssues.length > 0 || validation?.valid !== true}
        loading={operation.activeAction === '发布'} onClick={publishDraft}
      >发布</Button>
    </Space>
  );

  const content = (
    <AnalyticsEditorShell dirty={dirty || addingWidget} busy={operation.pending} showHeading={!embedded}
      title="看板设计"
      actions={actions}
    >
      <div className="bi-dashboard-designer-shell">
        {notice}
      <BiEditorError message={error} />
        <BiDefinitionNotice version={loadedVersion} canWrite={permissions.canWrite} />
        <div className="bi-dashboard-section">
        <Card title="Dashboard 信息" size="small" className="bi-dashboard-basics-card">
          <Form scrollToFirstError={{ focus: true }} layout="vertical" className="bi-dashboard-basics-form">
            <BiMetadataFields values={basics} fields={fields} prefix="Dashboard "
              codeReadonly={readonly || Boolean(versionId)} readonly={metadataReadonly}
              onChange={value => { changes.markMetadataDirty(); setError(undefined); setBasics(value); }} />
          </Form>
        </Card>
        <Card title="看板渲染" size="small" className="bi-dashboard-renderer-card">
          <Form scrollToFirstError={{ focus: true }} layout="vertical" className="bi-dashboard-renderer-form">
            <Form.Item label="看板渲染方式">
              <Select showSearch optionFilterProp="label"
                aria-label="看板渲染方式"
                value={rendererMode}
                disabled={readonly}
                options={[
                  { label: '基础网格', value: 'GRID' },
                  ...rendererCatalog.map((renderer) => ({
                    label: renderer.label,
                    value: renderer.rendererKey
                  }))
                ]}
                onChange={changes.track(changeRendererMode)}
              />
            </Form.Item>
            {rendererRegistration && (
              <>
                {rendererRegistration.description && (
                  <Typography.Text type="secondary">{rendererRegistration.description}</Typography.Text>
                )}
                {rendererRegistration.dataSlots.map((slot) => (
                  <Form.Item
                    key={slot.slotKey}
                    label={slot.label}
                    extra={slot.description}
                    required={slot.required}
                  >
                    <Select showSearch optionFilterProp="label"
                      aria-label={slot.label}
                      allowClear={!slot.required}
                      value={rendererSlots[slot.slotKey] || undefined}
                      disabled={readonly}
                      placeholder={slot.required ? `请选择${slot.label}` : '可选'}
                      options={widgetOptions}
                      onChange={(value) => { changes.markDirty(); setRendererDirty(true); return setRendererSlots((current) => ({
                        ...current,
                        [slot.slotKey]: value ?? ''
                      })); }}
                    />
                  </Form.Item>
                ))}
                {rendererRegistration.optionFields?.map((field) => (
                  <Form.Item
                    key={field.optionKey}
                    label={field.label}
                    required={field.required}
                  >
                    <Input
                      aria-label={field.label}
                      value={rendererOptions[field.optionKey] ?? ''}
                      disabled={readonly}
                      placeholder={field.placeholder}
                      onChange={(event) => { changes.markDirty(); setRendererDirty(true); return setRendererOptions((current) => ({
                        ...current,
                        [field.optionKey]: event.target.value
                      })); }}
                    />
                  </Form.Item>
                ))}
              </>
            )}
          </Form>
        </Card>
        </div>
        <div>
        <div className="bi-dashboard-layout-main">
          <div className="bi-dashboard-workspace">
            <Card
              title="12 列画布"
              size="small"
              className="bi-dashboard-canvas-card"
              extra={canvasHint && <Typography.Text type="secondary">{canvasHint}</Typography.Text>}
            >
              <DashboardGrid
                layoutConfig={loadedVersion ? { gridColumns: loadedVersion.gridColumns, rowHeight: loadedVersion.rowHeight, gridGap: loadedVersion.gridGap } : undefined}
                widgets={widgets}
                chartLabelByVersionId={chartLabelByVersionId}
                selectedWidgetKey={addingWidget ? undefined : selectedWidgetKey}
                canWrite={canArrange}
                onLayoutChange={handleLayoutChange}
                onUserChange={changes.markDirty}
                onSelectWidget={key => void selectWidget(key)}
              />
            </Card>
            <Card title="筛选器绑定" size="small" className="bi-dashboard-filter-card">
              <DashboardFilterEditor
                ready={initialReady}
                filters={loadedVersion?.filters ?? []}
                bindings={filterBindings}
                widgetLabels={Object.fromEntries(widgets.map(widget => [widget.widgetKey, widget.title || widget.widgetKey]))}
              />
            </Card>
          </div>
          <Card title="Widget 配置" size="small" className="bi-dashboard-sidebar">
            <DashboardWidgetInspector widget={selectedWidget} charts={chartSearch.items} search={chartSearch}
              pinnedLabel={chartLabelByVersionId[selectedWidget.chartVersionId]} readonly={readonly}
              fields={fields} rejectedKey={rejectedKey} onKeyChange={changeWidgetKey} onChange={updateSelectedWidget} />
            {widgetError && <Alert type="error" showIcon message={widgetError} />}
            <Space wrap>
              <Button
                aria-label={addWidgetLabel}
                disabled={readonly}
                loading={operation.activeAction === '添加 Widget'}
                onClick={() => void addDraftWidget()}
              >
                {addWidgetLabel}
              </Button>
              {addingWidget && <Button disabled={readonly} onClick={cancelWidget}>取消添加</Button>}
            </Space>
          </Card>
        </div>
        </div>
        <div className="bi-dashboard-section">
        {capacityIssues.length > 0 && <Alert type="warning" showIcon message="容量提示" description={capacityIssues.join('；')} />}
        {previewWarning && <Alert type="warning" showIcon message={previewWarning} />}
        {previewDefinition && (
          <Card
            title={<Typography.Title level={4} tabIndex={-1} ref={previewHeading}>看板预览</Typography.Title>}
            size="small"
            className="bi-dashboard-preview-card"
            extra={<Typography.Text type="secondary">版本 {previewDefinition.revisionNo} · {publishedPreview ? '已发布结构预览' : '草稿结构预览'}</Typography.Text>}
          >
            <Alert
              type="info"
              showIcon
              className="bi-dashboard-preview-note"
              message={publishedPreview
                ? '这里展示已发布的看板布局。打开看板可查看实时数据。'
                : '这里展示已保存的草稿布局。发布后打开看板可查看实时数据。'}
            />
            <div data-testid="dashboard-preview">
              <DashboardStructurePreview
                version={previewDefinition}
                chartLabelByVersionId={chartLabelByVersionId}
              />
            </div>
          </Card>
        )}
        {widgets.length === 0 && <Typography.Text type="secondary">请添加至少一个 Widget。</Typography.Text>}
        {initialReady && <BiValidationSummary modified={changes.definitionDirty} validation={validation} />}
        </div>
      </div>
    </AnalyticsEditorShell>
  );

  if (embedded) {
    return content;
  }

  return (
    <Card title="Dashboard 设计器">
      {content}
    </Card>
  );
}

type DashboardStructurePreviewProps = {
  version: BiDashboardVersion;
  chartLabelByVersionId: Record<string, string>;
};

function DashboardStructurePreview({ version, chartLabelByVersionId }: DashboardStructurePreviewProps) {
  return (
    <DashboardGrid
      layoutConfig={{ gridColumns: version.gridColumns, rowHeight: version.rowHeight, gridGap: version.gridGap }}
      widgets={version.widgets.map(toDraftWidget)}
      chartLabelByVersionId={chartLabelByVersionId}
      canWrite={false}
    />
  );
}

function rendererConfigWithEdits(
  original: Record<string, unknown>, slots: Record<string, string>, options: Record<string, string>
): Record<string, unknown> {
  const originalOptions = original.options && typeof original.options === 'object' && !Array.isArray(original.options)
    ? original.options as Record<string, unknown> : {};
  return {
    ...original,
    slots: compactStringRecord(slots),
    options: {
      ...Object.fromEntries(Object.entries(originalOptions).filter(([, value]) => typeof value !== 'string')),
      ...compactStringRecord(options)
    }
  };
}

function compactStringRecord(config: Record<string, string>): Record<string, string> {
  return Object.fromEntries(
    Object.entries(config)
      .map(([key, value]) => [key, value.trim()])
      .filter(([, value]) => value !== '')
  );
}

function toTextOptions(options: Record<string, unknown>): Record<string, string> {
  return Object.fromEntries(
    Object.entries(options)
      .filter(([, value]) => typeof value === 'string')
      .map(([key, value]) => [key, value as string])
  );
}

function toDraftWidget(widget: BiDashboardWidget): DashboardDraftWidget {
  return {
    widgetKey: widget.widgetKey,
    chartVersionId: widget.chartVersionId,
    x: widget.x,
    y: widget.y,
    w: widget.w,
    h: widget.h,
    title: widget.titleOverride ?? '',
    minW: widget.minW, minH: widget.minH, visible: widget.visible, refreshSeconds: widget.refreshSeconds
  };
}

function toDashboardWidget(widget: DashboardDraftWidget): BiDashboardWidget {
  return {
    widgetKey: widget.widgetKey,
    chartVersionId: widget.chartVersionId,
    x: widget.x,
    y: widget.y,
    w: widget.w,
    h: widget.h,
    titleOverride: widget.title.trim() || undefined,
    minW: widget.minW ?? 1, minH: widget.minH ?? 1, visible: widget.visible ?? true, refreshSeconds: widget.refreshSeconds
  };
}
