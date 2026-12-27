import { useBiEditorLoad } from '../resource-editor/useBiEditorLoad';
import { useBiMetadataSave } from '../resource-editor/useBiMetadataSave';
import { useBiDraftChanges } from '../resource-editor/useBiDraftChanges';
import { biMetadataValues } from '../resource-editor/biEditorFields';
import { BiMetadataFields } from '../resource-editor/BiMetadataFields';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { BiEditorError, BiPreviewHeading } from '../resource-editor/BiEditorFeedback';
import { useBiEditorAction } from '../resource-editor/useBiEditorAction';
import { ApiError } from '../../../shared/api/httpClient';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { Alert, Button, Card, Form, Space, Typography, Select } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';

import type { BiDatasetSummary, BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import type { BiValidationResult } from '../../../entities/bi/commonTypes';
import type {
  BiChartDimensionBinding,
  BiChartMetricBinding,
  BiChartType,
  BiChartVersion,
  CreateChartPayload,
  BiDimensionSummary,
  BiDimensionVersion,
  BiMetricSummary,
  BiMetricVersion
} from '../../../entities/bi/visualizationTypes';
import {
  biChartTypes
} from '../../../entities/bi/visualizationTypes';
import {
  createChart,
  getChart,
  getChartVersion,
  getDatasetVersion,
  getDimensionVersion,
  getMetricVersion,
  listDatasets,
  listDimensions,
  listMetrics,
  previewChartVersion,
  previewPublishedDatasetVersion,
  publishChartVersion,
  updateChartDraft,
  updateChartMetadata,
  validateChartVersion
} from '../../../shared/api/biApi';
import { BiChartRenderer } from '../visualization/BiChartRenderer';
import { BiValidationSummary } from '../resource-editor/BiValidationSummary';
import type { BiLifecyclePermissions } from '../resource-editor/biLifecycleModel';
import { AnalyticsEditorShell } from '../workspace/AnalyticsEditorShell';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import type { PageResult } from '../../../shared/api/pageTypes';
import { usePagedCatalog } from '../../../shared/hooks/usePagedCatalog';
import { chartBindingsForType, validateChartCompatibility } from './chartCompatibility';

type BindingLookup = { pending: true } | { pending: false; error: string };

type ChartEditorProps = {
  versionId?: string;
  permissions: BiLifecyclePermissions;
  embedded?: boolean;
  onSaved?: (version: BiChartVersion) => void;
  onPublished?: (version: BiChartVersion) => void;
};

export function ChartEditor({
  versionId: initialVersionId,
  permissions,
  embedded = false,
  onSaved,
  onPublished
}: ChartEditorProps) {
  const requests = useRequestEpoch();
  const datasetIdentity = useRef('');
  const confirm = useConfirmAction();
  const [datasetsPage, setDatasetsPage] = useState<PageResult<BiDatasetSummary>>();
  const [dimensionsPage, setDimensionsPage] = useState<PageResult<BiDimensionSummary>>();
  const [metricsPage, setMetricsPage] = useState<PageResult<BiMetricSummary>>();
  const [selectedDatasetVersionId, setSelectedDatasetVersionId] = useState('');
  const [selectedDimensionVersionId, setSelectedDimensionVersionId] = useState('');
  const [dimensionBindings, setDimensionBindings] = useState<BiChartDimensionBinding[]>([]);
  const [dimensionLookup, setDimensionLookup] = useState<BindingLookup>();
  const [metricBindings, setMetricBindings] = useState<BiChartMetricBinding[]>([]);
  const [metricLookup, setMetricLookup] = useState<BindingLookup>();
  const [selectedMetricVersionId, setSelectedMetricVersionId] = useState('');
  const [datasetVersion, setDatasetVersion] = useState<BiDatasetVersion>();
  const [dimensionVersion, setDimensionVersion] = useState<BiDimensionVersion>();
  const [metricVersion, setMetricVersion] = useState<BiMetricVersion>();
  const changes = useBiDraftChanges();
  const metadata = useBiMetadataSave(getChart, updateChartMetadata);
  const [loadedVersion, setLoadedVersion] = useState<BiChartVersion>();
  const [basics, setBasics] = useState(() => biMetadataValues());
  const { code, name, description } = basics;
  const [chartType, setChartType] = useState<BiChartType>('BAR');
  const [draftVersionId, setDraftVersionId] = useState<string>();
  const [versionNo, setVersionNo] = useState<string>();
  const [validation, setValidation] = useState<BiValidationResult>();
  const [preview, setPreview] = useState<Awaited<ReturnType<typeof previewChartVersion>>>();
  const [previewRowCount, setPreviewRowCount] = useState<number>();
  useEffect(() => {
    setPreview(undefined);
    setPreviewRowCount(undefined);
  }, [initialVersionId, changes.definitionDirty]);
  const [error, setError] = useState<string>();
  const [rejectedPins, setRejectedPins] = useState<string>();
  const operation = useBiEditorAction(initialVersionId, setError);
  const fields = useBiFieldFeedback(initialVersionId, operation.pending);

  const immutableDefinition = Boolean(loadedVersion && loadedVersion.status !== 'DRAFT');
  const published = { enabled: true, versionStatus: 'PUBLISHED' as const };
  const datasetSearch = usePagedCatalog(datasetsPage, query => listDatasets({ ...query, ...published }), item => item.datasetId, '数据集');
  const dimensionSearch = usePagedCatalog(dimensionsPage,
    query => listDimensions({ ...query, ...published, datasetId: datasetVersion?.datasetId }), item => item.dimensionId, '维度');
  const metricSearch = usePagedCatalog(metricsPage,
    query => listMetrics({ ...query, ...published, datasetId: datasetVersion?.datasetId }), item => item.metricId, '指标');
  const unresolvedBinding = Boolean(dimensionLookup || metricLookup);
  const { dimensions, metrics } = chartBindingsForType({ chartType, dimensions: dimensionBindings, metrics: metricBindings });
  const reviewedPins = JSON.stringify([datasetVersion?.versionId, dimensions.map(item => item.dimensionVersionId), metrics.map(item => item.metricVersionId)]);
  const requiresReview = rejectedPins === reviewedPins;
  const compatibilityIssues = validateChartCompatibility({ chartType, dimensions, metrics });

  async function changeChartType(next: BiChartType) {
    const message = next === 'KPI' ? '将关闭图例、移除 Top N，只能保留一个指标。请在保存前清除维度和多余指标。'
      : next === 'TABLE' ? '将把所有维度和指标改为表格列，保留原有字段。'
      : chartType === 'TABLE' ? '将把第一列维度改为分类、其余维度改为系列，指标改为数值。' : undefined;
    if (message && (loadedVersion || dimensions.length || metrics.length) && !await confirm({
      title: '切换图表类型？', content: message, okText: '确认切换', cancelText: '保留原类型'
    })) return;
    changes.markDirty();
    setChartType(next);
  }

  const loadSemanticCatalog = useCallback(async (nextDatasetVersion: BiDatasetVersion) => {
    const isCurrent = requests.begin('loadSemanticCatalog');
    try {
      const [dimensionPage, metricPage] = await Promise.all([
        listDimensions({
          pageNo: 1,
          pageSize: 50,
          enabled: true,
          versionStatus: 'PUBLISHED',
          datasetId: nextDatasetVersion.datasetId
        }),
        listMetrics({
          pageNo: 1,
          pageSize: 50,
          enabled: true,
          versionStatus: 'PUBLISHED',
          datasetId: nextDatasetVersion.datasetId
        })
      ]);
      if (!isCurrent() || datasetIdentity.current !== nextDatasetVersion.versionId) return;
      setDimensionsPage(dimensionPage);
      setMetricsPage(metricPage);
      return true;
    } catch (caught) {
      if (isCurrent() && datasetIdentity.current === nextDatasetVersion.versionId) {
        throw caught instanceof Error ? caught : new Error('维度与指标目录加载失败');
      }
      return false;
    }
  }, [requests]);

  const loadInitial = useCallback(async (isActive: () => boolean) => {
    const isCurrent = requests.begin('loadDataset');
    setRejectedPins(undefined);
    setError(undefined);
    const page = await listDatasets({
      pageNo: 1,
      pageSize: 50,
      enabled: true,
      versionStatus: 'PUBLISHED'
    });
    if (!isActive() || !isCurrent()) {
      return false;
    }
    setDatasetsPage(page);
    if (initialVersionId) {
      const loadedVersion = await getChartVersion(initialVersionId);
      const [chart, loadedDatasetVersion] = await Promise.all([
        getChart(loadedVersion.chartId),
        getDatasetVersion(loadedVersion.datasetVersionId)
      ]);
      if (!isActive() || !isCurrent()) {
        return false;
      }
      setDraftVersionId(loadedVersion.versionId);
      setVersionNo(loadedVersion.versionNo);
      setValidation(loadedVersion.validation);
      metadata.initialize(loadedVersion.chartId, chart);
      setLoadedVersion(loadedVersion);
      setDimensionBindings(loadedVersion.dimensions);
      setMetricBindings(loadedVersion.metrics);
      setBasics(biMetadataValues(chart));
      setChartType(loadedVersion.chartType);
      setSelectedDatasetVersionId(loadedVersion.datasetVersionId);
      datasetIdentity.current = loadedDatasetVersion.versionId;
      setDatasetVersion(loadedDatasetVersion);
      if (!await loadSemanticCatalog(loadedDatasetVersion)) return false;
      if (!isActive() || !isCurrent()) {
        return false;
      }
      const firstDimension = loadedVersion.dimensions[0];
      if (firstDimension) {
        const loadedDimension = await getDimensionVersion(firstDimension.dimensionVersionId);
        if (!isActive() || !isCurrent()) {
          return false;
        }
        setSelectedDimensionVersionId(loadedDimension.versionId);
        setDimensionVersion(loadedDimension);
      }
      const firstMetric = loadedVersion.metrics[0];
      if (firstMetric) {
        const loadedMetric = await getMetricVersion(firstMetric.metricVersionId);
        if (!isActive() || !isCurrent()) {
          return false;
        }
        setSelectedMetricVersionId(loadedMetric.versionId);
        setMetricVersion(loadedMetric);
      }
    }
    return true;
  }, [initialVersionId, loadSemanticCatalog, requests, metadata]);
  const { initialReady, notice } = useBiEditorLoad(initialVersionId, '图表', loadInitial);
  const metadataReadonly = !initialReady || !permissions.canWrite || operation.pending;
  const readonly = metadataReadonly || immutableDefinition;


  async function loadDataset(versionId: string) {
    setDimensionBindings([]);
    setDimensionLookup(undefined);
    setMetricBindings([]);
    setMetricLookup(undefined);
    const isCurrent = requests.begin('loadDataset');
    datasetIdentity.current = versionId.trim();
    requests.invalidate('loadDimension');
    requests.invalidate('loadMetric');
    requests.invalidate('loadSemanticCatalog');
    setDatasetVersion(undefined);
    setDimensionVersion(undefined);
    setMetricVersion(undefined);
    setSelectedDimensionVersionId('');
    setSelectedMetricVersionId('');
    setDimensionsPage(undefined);
    setMetricsPage(undefined);
    setError(undefined);
    if (!versionId.trim()) return;
    try {
      const version = await getDatasetVersion(versionId.trim());
      if (!isCurrent()) return;
      if (version.status !== 'PUBLISHED') {
        setError('请选择已发布 Dataset Version');
        return;
      }
      setDatasetVersion(version);
      await loadSemanticCatalog(version);
    } catch (caught) {
      if (isCurrent()) setError(caught instanceof Error ? caught.message : 'Dataset 加载失败');
    }
  }

  async function loadDimension(versionId: string) {
    const isCurrent = requests.begin('loadDimension');
    const parentId = datasetIdentity.current;
    const ownsParent = () => isCurrent() && parentId === datasetIdentity.current;
    setError(undefined);
    if (!versionId) {
      setDimensionVersion(undefined);
      setDimensionBindings([]);
      setDimensionLookup(undefined);
      return;
    }
    setDimensionLookup({ pending: true });
    try {
      const version = await getDimensionVersion(versionId);
      if (!ownsParent()) return;
      if (version.versionId !== versionId || version.status !== 'PUBLISHED') throw new Error('请选择已发布维度版本');
      if (version.datasetVersionId !== parentId) throw new Error('维度必须来自当前 Dataset Version');
      setDimensionVersion(version);
      setDimensionBindings(current => [dimensionBinding(version), ...current.slice(1)]);
      setDimensionLookup(undefined);
    } catch (caught) {
      if (ownsParent()) setDimensionLookup({ pending: false, error: caught instanceof Error ? caught.message : '维度加载失败' });
    }
  }

  async function loadMetric(versionId: string) {
    const isCurrent = requests.begin('loadMetric');
    const parentId = datasetIdentity.current;
    const ownsParent = () => isCurrent() && parentId === datasetIdentity.current;
    setError(undefined);
    if (!versionId) {
      setMetricVersion(undefined);
      setMetricBindings([]);
      setMetricLookup(undefined);
      return;
    }
    setMetricLookup({ pending: true });
    try {
      const version = await getMetricVersion(versionId);
      if (!ownsParent()) return;
      if (version.versionId !== versionId || version.status !== 'PUBLISHED') throw new Error('请选择已发布指标版本');
      if (version.datasetVersionId !== parentId) throw new Error('指标必须来自当前 Dataset Version');
      setMetricVersion(version);
      setMetricBindings(current => [metricBinding(version), ...current.slice(1)]);
      setMetricLookup(undefined);
    } catch (caught) {
      if (ownsParent()) setMetricLookup({ pending: false, error: caught instanceof Error ? caught.message : '指标加载失败' });
    }
  }

  async function applyAuthoritativeVersion(next: BiChartVersion, isCurrent: () => boolean) {
    const firstDimension = next.dimensions[0]?.dimensionVersionId;
    const firstMetric = next.metrics[0]?.metricVersionId;
    const [dataset, dimension, metric] = await Promise.all([
      datasetVersion?.versionId === next.datasetVersionId ? datasetVersion : getDatasetVersion(next.datasetVersionId),
      firstDimension ? dimensionVersion?.versionId === firstDimension ? dimensionVersion : getDimensionVersion(firstDimension) : undefined,
      firstMetric ? metricVersion?.versionId === firstMetric ? metricVersion : getMetricVersion(firstMetric) : undefined
    ]);
    if (!isCurrent()) return;
    setDatasetVersion(dataset);
    datasetIdentity.current = next.datasetVersionId;
    setSelectedDatasetVersionId(next.datasetVersionId);
    setDimensionVersion(dimension);
    setMetricVersion(metric);
    setSelectedDimensionVersionId(firstDimension ?? '');
    setSelectedMetricVersionId(firstMetric ?? '');
    setDimensionBindings(next.dimensions);
    setMetricBindings(next.metrics);
    setLoadedVersion(next);
  }

  function refreshVersions() {
    return operation.run('刷新可选版本', async isCurrent => {
      const page = await listDatasets({ pageNo: 1, pageSize: 50, ...published });
      if (!isCurrent()) return;
      setDatasetsPage(page);
      if (datasetVersion) await loadSemanticCatalog(datasetVersion);
    });
  }

  async function saveDraft() {
    if (!initialReady || !permissions.canWrite || unresolvedBinding || requiresReview) return;
    if (immutableDefinition && changes.definitionDirty) { setError('版本定义只读，请在资源列表创建草稿后修改定义。'); return; }
    const submittedRevision = changes.revision();
    const submittedDefinitionRevision = changes.definitionRevision();
    return operation.run('保存', async (isCurrent) => {
      if (!fields.validMetadata(basics, !draftVersionId)) return;
      if (loadedVersion && !changes.definitionDirty) {
        await metadata.save(loadedVersion.chartId, { name: name.trim(), description: description.trim() || undefined }, isCurrent);
        if (!isCurrent()) return;
        changes.markSaved(submittedRevision);
        onSaved?.(loadedVersion);
        return;
      }
      if (!datasetVersion) {
        setError('请先加载 Dataset Version');
        return;
      }
      if (compatibilityIssues.length > 0) {
        setError(compatibilityIssues[0]);
        return;
      }
      setError(undefined);
      const style = loadedVersion?.style ?? { legend: true, tooltip: true, labels: false, colors: [] };
      const sort = loadedVersion?.sort;
      const payload: CreateChartPayload = {
        code: code.trim(),
        name: name.trim(),
        description: description.trim() || undefined,
        datasetVersionId: datasetVersion.versionId,
        chartType,
        dimensions: dimensions.map(({ dimensionVersionId, role, timeGranularity }) => ({ dimensionVersionId, role, timeGranularity })),
        metrics: metrics.map(({ metricVersionId, role }) => ({ metricVersionId, role })),
        style: chartType === 'KPI' ? { ...style, legend: false } : style,
        sort: sort && sort.bindingOrder < (sort.target === 'DIMENSION' ? dimensions : metrics).length ? sort : undefined,
        topN: chartType === 'KPI' ? undefined : loadedVersion?.topN
      };
      if (!isCurrent()) return;
      let created: BiChartVersion;
      try {
        created = draftVersionId && versionNo
          ? await updateChartDraft(draftVersionId, { ...payload, expectedVersionNo: versionNo })
          : await createChart(payload);
      } catch (caught) {
        if (caught instanceof ApiError && ['BI_CHART_DATASET_CHANGED', 'BI_CHART_DEPENDENCY_CHANGED'].includes(caught.code ?? '')) {
          if (isCurrent()) setRejectedPins(reviewedPins);
          return;
        }
        throw caught;
      }
      if (!isCurrent()) return;
      setRejectedPins(undefined);
      setDraftVersionId(created.versionId);
      setVersionNo(created.versionNo);
      setValidation(created.validation);
      setLoadedVersion(created);
      changes.markDraftSaved(submittedDefinitionRevision);
      await metadata.save(created.chartId, { name: payload.name, description: payload.description }, isCurrent);
      if (!isCurrent()) return;
      await applyAuthoritativeVersion(created, isCurrent);
      if (!isCurrent()) return;
      changes.markSaved(submittedRevision);
      onSaved?.(created);

    });
  }

  async function validateDraft() {
    if (!initialReady || immutableDefinition || !permissions.canWrite) return;
    return operation.run('校验', async (isCurrent) => {
      if (!draftVersionId || !versionNo) {
        setError('请先保存草稿');
        return;
      }
      await validateChartVersion(draftVersionId, versionNo);
      const refreshed = await getChartVersion(draftVersionId);
      if (!isCurrent()) return;
      setVersionNo(refreshed.versionNo);
      await applyAuthoritativeVersion(refreshed, isCurrent);
      if (!isCurrent()) return;
      setValidation(refreshed.validation);
    });
  }

  async function previewDraft() {
    if (!initialReady || immutableDefinition || changes.dirty || !permissions.canWrite) return;
    if (!draftVersionId || !versionNo) {
      setError('请先保存草稿');
      return;
    }
    if (!datasetVersion) {
      setError('请先加载 Dataset Version');
      return;
    }
    return operation.run('预览', async isCurrent => {
      setPreview(undefined);
      setPreviewRowCount(undefined);
      try {
        const result = await previewPublishedDatasetVersion(datasetVersion.versionId, { viewerFilterValues: {} });
        if (!isCurrent()) return;
        const chartPreview = await previewChartVersion(draftVersionId, {
          expectedVersionNo: versionNo,
          filters: [],
          result
        });
        if (!isCurrent()) return;
        setPreview(chartPreview);
        setPreviewRowCount(result.rows.length);
      } catch (caught) {
        if (isCurrent()) setError(caught instanceof Error && caught.message.trim() ? caught.message : '图表预览失败');
      }
    });
  }

  async function publishDraft() {
    if (!initialReady || immutableDefinition || !permissions.canPublish || changes.dirty || validation?.valid !== true) return;
    return operation.run('发布', async (isCurrent) => {
      if (!draftVersionId || !versionNo) {
        return;
      }
      const published = await publishChartVersion(draftVersionId, {
        expectedVersionNo: versionNo,
        expectedChartVersionNo: metadata.versionNo() ?? versionNo
    });
    if (!isCurrent()) return;
    setDraftVersionId(published.versionId);
    setVersionNo(published.versionNo);
    setValidation(published.validation);
    metadata.advance(published.chartId);
    setLoadedVersion(published);
    onPublished?.(published);
    });
  }

  const actions = (
    <Space wrap>
      <Button aria-label={immutableDefinition ? '保存信息' : '保存草稿'} disabled={!initialReady || !permissions.canWrite || operation.pending || unresolvedBinding || requiresReview} loading={operation.activeAction === '保存'} onClick={saveDraft}>{immutableDefinition ? '保存信息' : '保存草稿'}</Button>
      <Button aria-label="校验" disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canWrite || operation.pending || !draftVersionId} loading={operation.activeAction === '校验'} onClick={validateDraft}>校验</Button>
      <Button
        aria-label="预览"
        disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canWrite || operation.pending || !draftVersionId}
        loading={operation.activeAction === '预览'}
        onClick={previewDraft}
      >
        预览
      </Button>
      <Button
        aria-label="发布"
        type="primary"
        disabled={!initialReady || immutableDefinition || !permissions.canPublish || operation.pending || changes.dirty || !draftVersionId || compatibilityIssues.length > 0 || validation?.valid !== true}
        loading={operation.activeAction === '发布'} onClick={publishDraft}
      >发布</Button>
    </Space>
  );

  const content = (
    <AnalyticsEditorShell dirty={changes.dirty} busy={operation.pending} showHeading={!embedded}
      title="图表编辑"
      actions={actions}
    >
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        {notice}
      <BiEditorError message={error} />
      {requiresReview && <Alert type="warning" showIcon message="数据集、维度或指标的发布版本已变更"
        description="本次未写入，草稿已保留。请刷新可选版本，核对并重新选择后保存。"
        action={<Button disabled={operation.pending || unresolvedBinding} onClick={refreshVersions}>刷新可选版本</Button>} />}
        {immutableDefinition && <Alert type="info" showIcon message="版本定义只读" description={permissions.canWrite ? '名称和描述可通过“保存信息”维护。修改定义请在资源列表创建草稿。' : '修改定义请在资源列表创建草稿。'} />}
        <Form scrollToFirstError={{ focus: true }} layout="vertical">
          <div>
          <Form.Item label="Dataset">
            <Select {...datasetSearch.selectProps} style={{ width: 220, maxWidth: '100%' }} placeholder="请选择Dataset"
              aria-label="Dataset"
              value={selectedDatasetVersionId || undefined}
              disabled={readonly}
              allowClear
              onChange={(nextValue: string | undefined) => { changes.markDirty();
                const value = nextValue ?? '';
                setSelectedDatasetVersionId(value);
                void loadDataset(value);
              }}
            >
              {datasetSearch.items.filter(item => item.currentPublishedVersionId).map((dataset) => (
                <Select.Option label={[dataset.name, " (", dataset.code, ")"].join('')}
                  key={dataset.currentPublishedVersionId ?? dataset.datasetId}
                  value={dataset.currentPublishedVersionId ?? ''}
                >
                  {dataset.name} ({dataset.code})
                </Select.Option>
              ))}
            </Select>
            {!readonly && datasetSearch.footer}
          </Form.Item>
          {datasetVersion && <Typography.Text type="secondary">已加载 Dataset Version {datasetVersion.versionId}</Typography.Text>}
          <Form.Item label="维度">
            <Select {...dimensionSearch.selectProps} style={{ width: 220, maxWidth: '100%' }} placeholder="请选择维度"
              aria-label="维度"
              value={selectedDimensionVersionId || undefined}
              disabled={readonly || !datasetVersion}
              allowClear
              onChange={(nextValue: string | undefined) => { changes.markDirty();
                const value = nextValue ?? '';
                setSelectedDimensionVersionId(value);
                void loadDimension(value);
              }}
            >
              {dimensionSearch.items.filter(item => item.currentPublishedVersionId).map((dimension) => (
                <Select.Option label={[dimension.name, " (", dimension.code, ")"].join('')}
                  key={dimension.currentPublishedVersionId ?? dimension.dimensionId}
                  value={dimension.currentPublishedVersionId ?? ''}
                >
                  {dimension.name} ({dimension.code})
                </Select.Option>
              ))}
            </Select>
            {!readonly && dimensionSearch.footer}
          </Form.Item>
          {dimensionLookup && (dimensionLookup.pending ? <span role="status">正在核对维度版本…</span> :
            <Alert type="error" showIcon message={dimensionLookup.error} action={<Space wrap>
              <Button onClick={() => void loadDimension(selectedDimensionVersionId)}>重试维度</Button>
              <Button onClick={() => {
                setSelectedDimensionVersionId(dimensionVersion?.versionId ?? '');
                setDimensionLookup(undefined);
              }}>保留原维度</Button>
            </Space>} />)}
          {dimensions.length > 1 && <Typography.Text type="secondary">另有 {dimensions.length - 1} 个维度，替换只影响首项，清空会移除全部维度。</Typography.Text>}
          {dimensionVersion && <Typography.Text type="secondary">已加载维度 {dimensionVersion.versionId}</Typography.Text>}
          <Form.Item label="指标">
            <Select {...metricSearch.selectProps} style={{ width: 220, maxWidth: '100%' }} placeholder="请选择指标"
              aria-label="指标"
              value={selectedMetricVersionId || undefined}
              disabled={readonly || !datasetVersion}
              allowClear
              onChange={(nextValue: string | undefined) => { changes.markDirty();
                const value = nextValue ?? '';
                setSelectedMetricVersionId(value);
                void loadMetric(value);
              }}
            >
              {metricSearch.items.filter(item => item.currentPublishedVersionId).map((metric) => (
                <Select.Option label={[metric.name, " (", metric.code, ")"].join('')}
                  key={metric.currentPublishedVersionId ?? metric.metricId}
                  value={metric.currentPublishedVersionId ?? ''}
                >
                  {metric.name} ({metric.code})
                </Select.Option>
              ))}
            </Select>
            {!readonly && metricSearch.footer}
          </Form.Item>
          {metricLookup && (metricLookup.pending ? <span role="status">正在核对指标版本…</span> :
            <Alert type="error" showIcon message={metricLookup.error} action={<Space wrap>
              <Button onClick={() => void loadMetric(selectedMetricVersionId)}>重试指标</Button>
              <Button onClick={() => {
                setSelectedMetricVersionId(metricVersion?.versionId ?? '');
                setMetricLookup(undefined);
              }}>保留原指标</Button>
            </Space>} />)}
          {metrics.length > 1 && <Typography.Text type="secondary">另有 {metrics.length - 1} 个指标，替换只影响首项，清空会移除全部指标。</Typography.Text>}
          {metricVersion && <Typography.Text type="secondary">已加载指标 {metricVersion.versionId}</Typography.Text>}
          </div>
          <div>
          <BiMetadataFields values={basics} fields={fields}
            codeReadonly={readonly || Boolean(draftVersionId)} readonly={metadataReadonly}
            onChange={value => { changes.markMetadataDirty(); setError(undefined); setBasics(value); }} />
          <Form.Item label="图表类型">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择图表类型"} notFoundContent="暂无可用选项" aria-label="图表类型" value={chartType} disabled={readonly} onChange={(value: BiChartType) => void changeChartType(value)}>
              {biChartTypes.map((item) => (
                <Select.Option label={item} key={item} value={item}>{item}</Select.Option>
              ))}
            </Select>
          </Form.Item>
          </div>
        </Form>
        <div>
          {initialReady && compatibilityIssues.length > 0 && (
            <Alert type="warning" showIcon message="兼容性提示" description={compatibilityIssues.join('；')} />
          )}
          {initialReady && <BiValidationSummary modified={changes.definitionDirty} validation={validation} />}
        </div>
        {preview && (
          <Card
            title={<BiPreviewHeading />}
            size="small"
            extra={<Typography.Text type="secondary">预览成功，数据 {previewRowCount ?? 0} 行</Typography.Text>}
          >
            <BiChartRenderer
              chartType={chartType}
              title={name}
              widget={{
                widgetKey: 'preview',
                status: 'SUCCESS',
                data: preview,
                cacheHit: false,
                refreshedAt: new Date(0).toISOString()
              }}
            />
          </Card>
        )}
      </Space>
    </AnalyticsEditorShell>
  );

  if (embedded) {
    return content;
  }

  return (
    <Card title="图表编辑器">
      {content}
    </Card>
  );
}

function dimensionBinding(version: BiDimensionVersion): BiChartDimensionBinding {
  return {
    dimensionVersionId: version.versionId,
    role: 'CATEGORY',
    orderNo: 0,
    timeGranularity: version.semanticType === 'TIME' ? 'DAY' : undefined
  };
}

function metricBinding(version: BiMetricVersion): BiChartMetricBinding {
  return {
    metricVersionId: version.versionId,
    role: 'VALUE',
    orderNo: 0
  };
}
