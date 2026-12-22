import { useBiEditorLoad } from '../resource-editor/useBiEditorLoad';
import { useBiMetadataSave } from '../resource-editor/useBiMetadataSave';
import { useBiDraftChanges } from '../resource-editor/useBiDraftChanges';
import { useBiEditorAction } from '../resource-editor/useBiEditorAction';
import { Alert, Button, Card, Form, Input, Space, Typography, Select } from 'antd';
import { useCallback, useMemo, useState } from 'react';

import type { BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import type { BiScalarType, BiValidationResult } from '../../../entities/bi/commonTypes';
import type { BiMetricAggregation, BiMetricVersion } from '../../../entities/bi/visualizationTypes';
import {
  createMetric,
  getDatasetVersion,
  getMetric,
  getMetricVersion,
  publishMetricVersion,
  updateMetricDraft,
  updateMetricMetadata,
  validateMetricVersion
} from '../../../shared/api/biApi';
import { BiValidationSummary } from '../resource-editor/BiValidationSummary';
import { AnalyticsEditorShell } from '../workspace/AnalyticsEditorShell';
import type { BiLifecyclePermissions } from '../resource-editor/biLifecycleModel';
import {
  datasetOutputColumns,
  metricAggregationOptions,
  metricEmptyValuePolicy,
  toMetricDraftPayload,
  validateMetricForm
} from './semanticFormModel';

type MetricEditorProps = {
  datasetVersion?: BiDatasetVersion;
  versionId?: string;
  permissions: BiLifecyclePermissions;
  embedded?: boolean;
  onSaved?: (version: BiMetricVersion) => void;
  onPublished?: (version: BiMetricVersion) => void;
};

export function MetricEditor({
  datasetVersion,
  versionId: initialVersionId,
  permissions,
  embedded = false,
  onSaved,
  onPublished
}: MetricEditorProps) {
  const [loadedDatasetVersion, setLoadedDatasetVersion] = useState<BiDatasetVersion>();
  const effectiveDatasetVersion = initialVersionId ? loadedDatasetVersion : datasetVersion ?? loadedDatasetVersion;
  const columns = useMemo(
    () => effectiveDatasetVersion ? datasetOutputColumns(effectiveDatasetVersion) : [],
    [effectiveDatasetVersion]
  );
  const changes = useBiDraftChanges();
  const metadata = useBiMetadataSave(getMetric, updateMetricMetadata);
  const [loadedVersion, setLoadedVersion] = useState<BiMetricVersion>();
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [sourceColumn, setSourceColumn] = useState('');
  const [aggregation, setAggregation] = useState<BiMetricAggregation>('SUM');
  const [resultType, setResultType] = useState<BiScalarType>('DECIMAL');
  const [draftVersionId, setDraftVersionId] = useState<string>();
  const [versionNo, setVersionNo] = useState<string>();
  const [validation, setValidation] = useState<BiValidationResult>();
  const [error, setError] = useState<string>();
  const operation = useBiEditorAction(`${initialVersionId ?? ''}:${datasetVersion?.versionId ?? ''}`, setError);

  const loadInitial = useCallback(async (isActive: () => boolean) => {
    setError(undefined);
    if (!initialVersionId) return true;
    const version = await getMetricVersion(initialVersionId);
    const [metric, loadedDataset] = await Promise.all([
      getMetric(version.metricId),
      getDatasetVersion(version.datasetVersionId)
    ]);
    if (!isActive()) {
      return false;
    }
    setLoadedDatasetVersion(loadedDataset);
    metadata.initialize(version.metricId, metric);
    setLoadedVersion(version);
    setCode(metric.code);
    setName(metric.name);
    setDescription(metric.description ?? '');
    setSourceColumn(version.sourceColumn ?? '');
    setAggregation(version.aggregation);
    setResultType(version.resultType);
    setDraftVersionId(version.versionId);
    setVersionNo(version.versionNo);
    setValidation(version.validation);
    return true;
  }, [initialVersionId, metadata]);
  const { initialReady, notice } = useBiEditorLoad(initialVersionId, '指标', loadInitial);

  if (!initialReady) {
    return notice;
  }

  if (!effectiveDatasetVersion) {
    return <Alert type="info" showIcon message="请选择已发布 Dataset Version 后再配置指标" />;
  }

  const immutableDefinition = Boolean(loadedVersion && loadedVersion.status !== 'DRAFT');
  const metadataReadonly = !initialReady || !permissions.canWrite || operation.pending;
  const readonly = metadataReadonly || immutableDefinition;

  async function saveDraft() {
    if (!initialReady || !permissions.canWrite) return;
    if (immutableDefinition && changes.definitionDirty) { setError('版本定义只读，请在资源列表创建草稿后修改定义。'); return; }
    const submittedRevision = changes.revision();
    const submittedDefinitionRevision = changes.definitionRevision();
    return operation.run('保存', async (isCurrent) => {
      if (loadedVersion && !changes.definitionDirty) {
        await metadata.save(loadedVersion.metricId, { name: name.trim(), description: description.trim() || undefined }, isCurrent);
        if (!isCurrent()) return;
        changes.markSaved(submittedRevision);
        onSaved?.(loadedVersion);
        return;
      }
      const activeDatasetVersion = effectiveDatasetVersion;
      if (!activeDatasetVersion) {
        setError('请选择已发布 Dataset Version 后再配置指标');
        return;
      }
      const values = {
        code,
        name,
        description,
        datasetId: activeDatasetVersion.datasetId,
        sourceColumn: sourceColumn || undefined,
        aggregation,
        resultType,
        emptyValuePolicy: metricEmptyValuePolicy(aggregation)
      };
      const issues = validateMetricForm(values);
      if (issues.length > 0) {
        setError(issues[0]);
        return;
      }
      setError(undefined);
      const payload = { ...toMetricDraftPayload(values), displayFormat: loadedVersion?.displayFormat, currencyOrUnit: loadedVersion?.currencyOrUnit };
      const created = loadedVersion && !changes.definitionDirty ? loadedVersion : draftVersionId && versionNo
        ? await updateMetricDraft(draftVersionId, {
            ...payload,
            expectedVersionNo: versionNo
          })
        : await createMetric(payload);
      if (!isCurrent()) return;
      setDraftVersionId(created.versionId);
      setVersionNo(created.versionNo);
      setValidation(created.validation);
      setLoadedVersion(created);
      changes.markDraftSaved(submittedDefinitionRevision);
      await metadata.save(created.metricId, { name: payload.name, description: payload.description }, isCurrent);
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
      await validateMetricVersion(draftVersionId, versionNo);
      const refreshed = await getMetricVersion(draftVersionId);
      if (!isCurrent()) return;
      setVersionNo(refreshed.versionNo);
      setLoadedVersion(refreshed);
      setValidation(refreshed.validation);
    });
  }

  async function publishDraft() {
    if (!initialReady || immutableDefinition || !permissions.canPublish || changes.dirty || validation?.valid !== true) return;
    return operation.run('发布', async (isCurrent) => {
      if (!draftVersionId || !versionNo) {
        return;
      }
      const published = await publishMetricVersion(draftVersionId, {
        expectedVersionNo: versionNo,
        expectedMetricVersionNo: metadata.versionNo() ?? versionNo
    });
    if (!isCurrent()) return;
    setDraftVersionId(published.versionId);
    setVersionNo(published.versionNo);
    setValidation(published.validation);
    metadata.advance(published.metricId);
    setLoadedVersion(published);
    onPublished?.(published);
    });
  }

  const content = (
    <AnalyticsEditorShell dirty={changes.dirty} busy={operation.pending} showHeading={!embedded} title="指标编辑"
      actions={<Space wrap>
        <Button aria-label={immutableDefinition ? '保存信息' : '保存草稿'} disabled={!initialReady || !permissions.canWrite || operation.pending} loading={operation.activeAction === '保存'} onClick={saveDraft}>{immutableDefinition ? '保存信息' : '保存草稿'}</Button>
        <Button aria-label="校验" disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canWrite || operation.pending || !draftVersionId} loading={operation.activeAction === '校验'} onClick={validateDraft}>校验</Button>
        <Button aria-label="发布" type="primary" disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canPublish || operation.pending || !draftVersionId || validation?.valid !== true} loading={operation.activeAction === '发布'} onClick={publishDraft}>发布</Button>
      </Space>}
    >
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        {error && <Alert type="error" showIcon message={error} />}
        {immutableDefinition && <Alert type="info" showIcon message="版本定义只读" description={permissions.canWrite ? '名称和描述可通过“保存信息”维护。修改定义请在资源列表创建草稿。' : '修改定义请在资源列表创建草稿。'} />}
        <Typography.Text type="secondary">数据集版本 {effectiveDatasetVersion.versionId}</Typography.Text>
        <div>
        <Form scrollToFirstError={{ focus: true }} layout="vertical">
          <Form.Item label="编码">
            <Input aria-label="编码" value={code} disabled={readonly || Boolean(draftVersionId)} onChange={(event) => { changes.markMetadataDirty(); return setCode(event.target.value); }} />
          </Form.Item>
          <Form.Item label="名称">
            <Input aria-label="名称" value={name} disabled={metadataReadonly} onChange={(event) => { changes.markMetadataDirty(); return setName(event.target.value); }} />
          </Form.Item>
          <Form.Item label="描述">
            <Input aria-label="描述" value={description} disabled={metadataReadonly} onChange={(event) => { changes.markMetadataDirty(); return setDescription(event.target.value); }} />
          </Form.Item>
          <Form.Item label="来源列">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择来源列"} notFoundContent="暂无可用选项" aria-label="来源列" value={sourceColumn || undefined} disabled={readonly || aggregation === 'COUNT_ROWS'} allowClear onChange={(value: string | undefined) => { changes.markDirty(); return setSourceColumn(value ?? ''); }}>
              {columns.map((column) => (
                <Select.Option label={column.name} key={column.name} value={column.name}>{column.name}</Select.Option>
              ))}
            </Select>
          </Form.Item>
          <Form.Item label="聚合方式">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择聚合方式"} notFoundContent="暂无可用选项" aria-label="聚合方式" value={aggregation} disabled={readonly} onChange={(value: string) => { changes.markDirty(); if (value === 'COUNT' || value === 'COUNT_ROWS' || value === 'COUNT_DISTINCT') setResultType('INTEGER'); else if (value === 'AVG') setResultType('DECIMAL'); return setAggregation(value as BiMetricAggregation); }}>
              {metricAggregationOptions.map((item) => (
                <Select.Option label={item} key={item} value={item}>{item}</Select.Option>
              ))}
            </Select>
          </Form.Item>
          <Form.Item label="结果类型">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择结果类型"} notFoundContent="暂无可用选项" aria-label="结果类型" value={resultType} disabled={readonly} onChange={(value: string) => { changes.markDirty(); return setResultType(value as BiScalarType); }}>
              {(aggregation === 'AVG' ? ['DECIMAL'] : aggregation === 'COUNT' || aggregation === 'COUNT_ROWS' || aggregation === 'COUNT_DISTINCT' ? ['INTEGER'] : ['INTEGER', 'DECIMAL']).map((item) => (
                <Select.Option label={item} key={item} value={item}>{item}</Select.Option>
              ))}
            </Select>
          </Form.Item>
        </Form>
        </div>
        <div>
        <Space direction="vertical" size={8}>
          <Typography.Text strong>Dataset 输出列</Typography.Text>
          <Space wrap>
            {columns.map((column) => <Typography.Text key={column.name}>{column.name}</Typography.Text>)}
          </Space>
        </Space>
        </div>
        <BiValidationSummary modified={changes.definitionDirty} validation={validation} />
      </Space>
    </AnalyticsEditorShell>
  );

  return embedded ? content : <Card title="指标编辑器">{content}</Card>;
}
