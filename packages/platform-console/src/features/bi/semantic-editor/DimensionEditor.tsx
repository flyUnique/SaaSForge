import { useBiEditorLoad } from '../resource-editor/useBiEditorLoad';
import { useBiMetadataSave } from '../resource-editor/useBiMetadataSave';
import { useBiDraftChanges } from '../resource-editor/useBiDraftChanges';
import { BiFieldError, biMetadataValues } from '../resource-editor/biEditorFields';
import { BiEditorError } from '../resource-editor/BiEditorFeedback';
import { BiMetadataFields } from '../resource-editor/BiMetadataFields';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { useBiEditorAction } from '../resource-editor/useBiEditorAction';
import { Alert, Button, Card, Form, Input, Space, Typography, Select } from 'antd';
import { useCallback, useMemo, useState } from 'react';

import type { BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import type { BiValidationResult } from '../../../entities/bi/commonTypes';
import type {
  BiDimensionSemanticType,
  BiDimensionVersion,
  BiDimensionValueType
} from '../../../entities/bi/visualizationTypes';
import {
  createDimension,
  getDatasetVersion,
  getDimension,
  getDimensionVersion,
  publishDimensionVersion,
  updateDimensionDraft,
  updateDimensionMetadata,
  validateDimensionVersion
} from '../../../shared/api/biApi';
import { BiValidationSummary } from '../resource-editor/BiValidationSummary';
import { AnalyticsEditorShell } from '../workspace/AnalyticsEditorShell';
import type { BiLifecyclePermissions } from '../resource-editor/biLifecycleModel';
import {
  datasetOutputColumns,
  newDimensionValues,
  toDimensionDraftPayload
} from './semanticFormModel';

type DimensionEditorProps = {
  datasetVersion?: BiDatasetVersion;
  versionId?: string;
  permissions: BiLifecyclePermissions;
  embedded?: boolean;
  onSaved?: (version: BiDimensionVersion) => void;
  onPublished?: (version: BiDimensionVersion) => void;
};

export function DimensionEditor({
  datasetVersion,
  versionId: initialVersionId,
  permissions,
  embedded = false,
  onSaved,
  onPublished
}: DimensionEditorProps) {
  const initial = useMemo(
    () => datasetVersion ? newDimensionValues(datasetVersion) : undefined,
    [datasetVersion]
  );
  const [loadedDatasetVersion, setLoadedDatasetVersion] = useState<BiDatasetVersion>();
  const changes = useBiDraftChanges();
  const metadata = useBiMetadataSave(getDimension, updateDimensionMetadata);
  const [loadedVersion, setLoadedVersion] = useState<BiDimensionVersion>();
  const [basics, setBasics] = useState(() => biMetadataValues(initial));
  const { code, name, description } = basics;
  const [sourceColumn, setSourceColumn] = useState(initial?.sourceColumn ?? '');
  const [valueType, setValueType] = useState<BiDimensionValueType>(initial?.valueType ?? 'STRING');
  const [semanticType, setSemanticType] = useState<BiDimensionSemanticType>(initial?.semanticType ?? 'CATEGORY');
  const [analysisTimeZone, setAnalysisTimeZone] = useState('');
  const [draftVersionId, setDraftVersionId] = useState<string>();
  const [versionNo, setVersionNo] = useState<string>();
  const [validation, setValidation] = useState<BiValidationResult>();
  const [error, setError] = useState<string>();
  const operation = useBiEditorAction(`${initialVersionId ?? ''}:${datasetVersion?.versionId ?? ''}`, setError);
  const fields = useBiFieldFeedback(`${initialVersionId ?? ''}:${datasetVersion?.versionId ?? ''}`, operation.pending);

  const loadInitial = useCallback(async (isActive: () => boolean) => {
    setError(undefined);
    if (!initialVersionId) return true;
    const version = await getDimensionVersion(initialVersionId);
    const [dimension, loadedDataset] = await Promise.all([
      getDimension(version.dimensionId),
      getDatasetVersion(version.datasetVersionId)
    ]);
    if (!isActive()) {
      return false;
    }
    setLoadedDatasetVersion(loadedDataset);
    metadata.initialize(version.dimensionId, dimension);
    setLoadedVersion(version);
    setBasics(biMetadataValues(dimension));
    setSourceColumn(version.sourceColumn);
    setValueType(version.valueType);
    setSemanticType(version.semanticType);
    setAnalysisTimeZone(version.analysisTimeZone ?? '');
    setDraftVersionId(version.versionId);
    setVersionNo(version.versionNo);
    setValidation(version.validation);
    return true;
  }, [initialVersionId, metadata]);
  const { initialReady, notice } = useBiEditorLoad(initialVersionId, '维度', loadInitial);

  const effectiveDatasetVersion = initialVersionId ? loadedDatasetVersion : datasetVersion ?? loadedDatasetVersion;

  if (!initialReady) {
    return notice;
  }

  if (!effectiveDatasetVersion) {
    return <Alert type="info" showIcon message="请选择已发布 Dataset Version 后再配置维度" />;
  }

  const columns = datasetOutputColumns(effectiveDatasetVersion);
  const immutableDefinition = Boolean(loadedVersion && loadedVersion.status !== 'DRAFT');
  const metadataReadonly = !initialReady || !permissions.canWrite || operation.pending;
  const readonly = metadataReadonly || immutableDefinition;
  const showTimeZone = valueType === 'DATETIME' && semanticType === 'TIME';

  async function saveDraft() {
    if (!initialReady || !permissions.canWrite) return;
    if (immutableDefinition && changes.definitionDirty) { setError('版本定义只读，请在资源列表创建草稿后修改定义。'); return; }
    const submittedRevision = changes.revision();
    const submittedDefinitionRevision = changes.definitionRevision();
    return operation.run('保存', async (isCurrent) => {
      if (!fields.validMetadata(basics, !draftVersionId)) return;
      if (loadedVersion && !changes.definitionDirty) {
        await metadata.save(loadedVersion.dimensionId, { name: name.trim(), description: description.trim() || undefined }, isCurrent);
        if (!isCurrent()) return;
        changes.markSaved(submittedRevision);
        onSaved?.(loadedVersion);
        return;
      }
      const activeDatasetVersion = effectiveDatasetVersion;
      if (!activeDatasetVersion) {
        setError('请选择已发布 Dataset Version 后再配置维度');
        return;
      }
      let payload;
      try {
        payload = toDimensionDraftPayload({
          code, name, description,
          datasetId: activeDatasetVersion.datasetId,
          sourceColumn, valueType, semanticType,
          temporalSemantics: loadedVersion?.temporalSemantics ?? 'ISO_V1',
          timeGranularities: semanticType === 'TIME' ? loadedVersion?.timeGranularities?.length ? loadedVersion.timeGranularities : ['DAY'] : [],
          filterOperators: loadedVersion?.filterOperators ?? ['EQ', 'IN'],
          analysisTimeZone: showTimeZone ? analysisTimeZone : undefined
        });
      } catch (caught) {
        if (!(caught instanceof BiFieldError)) throw caught;
        fields.report(caught);
        return;
      }
      const draftPayload = { ...payload, nullLabel: loadedVersion?.nullLabel, displayFormat: loadedVersion?.displayFormat, defaultSort: loadedVersion?.defaultSort };
      const created = draftVersionId && versionNo
        ? await updateDimensionDraft(draftVersionId, { ...draftPayload, expectedVersionNo: versionNo })
        : await createDimension(draftPayload);
      if (!isCurrent()) return;
      setDraftVersionId(created.versionId);
      setVersionNo(created.versionNo);
      setValidation(created.validation);
      setLoadedVersion(created);
      changes.markDraftSaved(submittedDefinitionRevision);
      await metadata.save(created.dimensionId, { name: payload.name, description: payload.description }, isCurrent);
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
      await validateDimensionVersion(draftVersionId, versionNo);
      const refreshed = await getDimensionVersion(draftVersionId);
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
      const published = await publishDimensionVersion(draftVersionId, {
        expectedVersionNo: versionNo,
        expectedDimensionVersionNo: metadata.versionNo() ?? versionNo
    });
    if (!isCurrent()) return;
    setDraftVersionId(published.versionId);
    setVersionNo(published.versionNo);
    setValidation(published.validation);
    metadata.advance(published.dimensionId);
    setLoadedVersion(published);
    onPublished?.(published);
    });
  }

  const content = (
    <AnalyticsEditorShell dirty={changes.dirty} busy={operation.pending} showHeading={!embedded} title="维度编辑"
      actions={<Space wrap>
        <Button aria-label={immutableDefinition ? '保存信息' : '保存草稿'} disabled={!initialReady || !permissions.canWrite || operation.pending} loading={operation.activeAction === '保存'} onClick={saveDraft}>{immutableDefinition ? '保存信息' : '保存草稿'}</Button>
        <Button aria-label="校验" disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canWrite || operation.pending || !draftVersionId} loading={operation.activeAction === '校验'} onClick={validateDraft}>校验</Button>
        <Button aria-label="发布" type="primary" disabled={!initialReady || immutableDefinition || changes.dirty || !permissions.canPublish || operation.pending || !draftVersionId || validation?.valid !== true} loading={operation.activeAction === '发布'} onClick={publishDraft}>发布</Button>
      </Space>}
    >
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <BiEditorError message={error} />
        {immutableDefinition && <Alert type="info" showIcon message="版本定义只读" description={permissions.canWrite ? '名称和描述可通过“保存信息”维护。修改定义请在资源列表创建草稿。' : '修改定义请在资源列表创建草稿。'} />}
        <Typography.Text type="secondary">数据集版本 {effectiveDatasetVersion.versionId}</Typography.Text>
        <div>
        <Form scrollToFirstError={{ focus: true }} layout="vertical">
          <BiMetadataFields values={basics} fields={fields}
            codeReadonly={readonly || Boolean(draftVersionId)} readonly={metadataReadonly}
            onChange={value => { changes.markMetadataDirty(); setError(undefined); setBasics(value); }} />
          <Form.Item label="来源列" {...fields.feedback('sourceColumn')}>
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择来源列"} notFoundContent="暂无可用选项" {...fields.control('sourceColumn')} aria-label="来源列" value={sourceColumn || undefined} disabled={readonly} allowClear onChange={(value: string | undefined) => { fields.clear('sourceColumn'); setError(undefined); changes.markDirty(); setSourceColumn(value ?? ''); }}>
              {columns.map((column) => (
                <Select.Option label={column.name} key={column.name} value={column.name}>{column.name}</Select.Option>
              ))}
            </Select>
          </Form.Item>
          <Form.Item label="值类型" {...fields.feedback('valueType')}>
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择值类型"} notFoundContent="暂无可用选项" {...fields.control('valueType')} aria-label="值类型" value={valueType} disabled={readonly} onChange={(value: string) => {
                fields.clear('valueType', 'analysisTimeZone'); setError(undefined); changes.markDirty();
                if (value !== 'DATE' && value !== 'DATETIME') setSemanticType('CATEGORY');
                setValueType(value as BiDimensionValueType);
              }}>
              {['STRING', 'BOOLEAN', 'DATE', 'DATETIME', 'INTEGER', 'DECIMAL'].map((item) => (
                <Select.Option label={item} key={item} value={item}>{item}</Select.Option>
              ))}
            </Select>
          </Form.Item>
          <Form.Item label="语义类型">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择语义类型"} notFoundContent="暂无可用选项" aria-label="语义类型" value={semanticType} disabled={readonly} onChange={(value: string) => { fields.clear('valueType', 'analysisTimeZone'); setError(undefined); changes.markDirty(); setSemanticType(value as BiDimensionSemanticType); }}>
              <Select.Option label={"CATEGORY"} value="CATEGORY">CATEGORY</Select.Option>
              <Select.Option label={"TIME"} value="TIME">TIME</Select.Option>
            </Select>
          </Form.Item>
          {showTimeZone && (
            <Form.Item label="分析时区" {...fields.feedback('analysisTimeZone')}>
              <Input {...fields.control('analysisTimeZone')} aria-label="分析时区" placeholder="请输入 IANA 时区，例如 UTC" value={analysisTimeZone} disabled={readonly} onChange={(event) => { fields.clear('analysisTimeZone'); setError(undefined); changes.markDirty(); setAnalysisTimeZone(event.target.value); }} />
            </Form.Item>
          )}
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

  return embedded ? content : <Card title="维度编辑器">{content}</Card>;
}
