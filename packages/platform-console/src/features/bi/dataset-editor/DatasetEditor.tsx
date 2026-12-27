import { ApiError } from '../../../shared/api/httpClient';
import { CopyableText } from '../../../shared/design/CopyableText';
import { BiFieldError, validateBiMetadata } from '../resource-editor/biEditorFields';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { useBiEditorLoad } from '../resource-editor/useBiEditorLoad';
import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { useBiMetadataSave } from '../resource-editor/useBiMetadataSave';
import { useBiDraftChanges } from '../resource-editor/useBiDraftChanges';
import { useBiEditorAction } from '../resource-editor/useBiEditorAction';
import { useFeedback } from '../../../shared/design/useFeedback';
import { Alert, Button, Card, Collapse, Descriptions, Empty, Form, Input, InputNumber, Space, Typography, Select } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useState } from 'react';

import type {
  BiDatasetQueryResult,
  BiDatasetVersion,
  BiPublishedQuery,
  DatasetParameterBinding
} from '../../../entities/bi/catalogTypes';
import type { BiScalar, BiValidationResult, BiVersionNo } from '../../../entities/bi/commonTypes';
import {
  createDataset,
  getDataset,
  getDatasetVersion,
  listPublishedQueryCatalog,
  previewDatasetVersion,
  previewPublishedDatasetVersion,
  publishDatasetVersion,
  updateDatasetDraft,
  updateDatasetMetadata,
  validateDatasetVersion
} from '../../../shared/api/biApi';
import { BiValidationSummary } from '../resource-editor/BiValidationSummary';
import { AnalyticsEditorShell } from '../workspace/AnalyticsEditorShell';
import type { BiLifecyclePermissions } from '../resource-editor/biLifecycleModel';
import { normalizeBiLifecycleError } from '../resource-editor/biLifecycleModel';
import {
  buildCreateDatasetPayload,
  buildPreviewValues,
  datasetColumnsFromOutputSchema,
  datasetParametersFromSchema,
  datasetLimitRules,
  type DatasetDraftFormValues,
  queryCatalogOption
} from './datasetFormModel';

type DatasetEditorProps = {
  versionId?: string;
  permissions?: BiLifecyclePermissions;
  embedded?: boolean;
  onSaved?: (version: BiDatasetVersion) => void;
  onPublished?: (version: BiDatasetVersion) => void;
};

const defaultPermissions: BiLifecyclePermissions = {
  canRead: true,
  canWrite: true,
  canPublish: true
};

export function DatasetEditor({
  versionId,
  permissions = defaultPermissions,
  embedded = false,
  onSaved,
  onPublished
}: DatasetEditorProps) {
  const { message } = useFeedback();
  const [catalog, setCatalog] = useState<BiPublishedQuery[]>([]);
  const [selectedQueryVersionId, setSelectedQueryVersionId] = useState('');
  const changes = useBiDraftChanges();
  const metadata = useBiMetadataSave(getDataset, updateDatasetMetadata);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [advanced, setAdvanced] = useState<string[]>([]);
  const [limits, setLimits] = useState<Pick<DatasetDraftFormValues, 'maxRows' | 'queryTimeoutSeconds' | 'cacheTtlSeconds'>>({
    maxRows: 500, queryTimeoutSeconds: 15, cacheTtlSeconds: 60
  });
  const [bindingTypes, setBindingTypes] = useState<Record<string, DatasetParameterBinding['type']>>({});
  const [viewerFilterKeys, setViewerFilterKeys] = useState<Record<string, string>>({});
  const [fixedValues, setFixedValues] = useState<Record<string, BiScalar>>({});
  const [previewValues, setPreviewValues] = useState<Record<string, BiScalar>>({});
  const [version, setVersion] = useState<BiDatasetVersion>();
  const [validation, setValidation] = useState<BiValidationResult>();
  const [preview, setPreview] = useState<BiDatasetQueryResult>();
  const [previewError, setPreviewError] = useState<string>();
  useEffect(() => {
    setPreview(undefined);
    setPreviewError(undefined);
  }, [versionId, changes.definitionDirty, previewValues]);
  const [datasetVersionNo, setDatasetVersionNo] = useState<BiVersionNo>();
  const [error, setError] = useState<string>();
  const operation = useBiEditorAction(versionId, setError);
  const fields = useBiFieldFeedback(versionId, operation.pending);
  const [loading, setLoading] = useState(false);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [publishLoading, setPublishLoading] = useState(false);

  const selectedQuery = useMemo(
    () => catalog.find((item) => item.queryVersionId === selectedQueryVersionId),
    [catalog, selectedQueryVersionId]
  );
  const pinnedVersion = version?.queryVersionId === selectedQueryVersionId ? version : undefined;
  const displayedQueryVersionId = selectedQuery?.queryVersionId ?? pinnedVersion?.queryVersionId;
  const parameters = useMemo(
    () => datasetParametersFromSchema(selectedQuery?.parameterSchemaSnapshot ?? version?.parameterSchemaSnapshot),
    [selectedQuery?.parameterSchemaSnapshot, version?.parameterSchemaSnapshot]
  );
  const columns = useMemo(
    () => datasetColumnsFromOutputSchema(selectedQuery?.outputSchemaSnapshot ?? pinnedVersion?.outputSchemaSnapshot),
    [selectedQuery?.outputSchemaSnapshot, pinnedVersion?.outputSchemaSnapshot]
  );

  const loadInitial = useCallback(async (isActive: () => boolean) => {
    setError(undefined);
    const [queries, initial] = await Promise.all([
      listPublishedQueryCatalog(),
      versionId ? getDatasetVersion(versionId).then(async loadedVersion => ({
        loadedVersion, loadedDataset: await getDataset(loadedVersion.datasetId)
      })) : undefined
    ]);
    const loadedVersion = initial?.loadedVersion;
    const loadedDataset = initial?.loadedDataset;
    if (!isActive()) {
      return false;
    }
    setCatalog(queries);
    if (loadedVersion) {
      setVersion(loadedVersion);
      if (loadedDataset) {
        metadata.initialize(loadedVersion.datasetId, loadedDataset);
        setCode(loadedDataset.code);
        setName(loadedDataset.name);
        setDescription(loadedDataset.description ?? '');
        setDatasetVersionNo(loadedDataset.versionNo);
      }
      setSelectedQueryVersionId(loadedVersion.queryVersionId);
      setLimits({ maxRows: loadedVersion.maxRows, queryTimeoutSeconds: loadedVersion.queryTimeoutSeconds, cacheTtlSeconds: loadedVersion.cacheTtlSeconds });
      setValidation(loadedVersion.validation);
      const loadedBindings = loadedVersion.bindings ?? [];
      setBindingTypes(Object.fromEntries(loadedBindings.map((binding) => [binding.name, binding.type])));
      setViewerFilterKeys(Object.fromEntries(loadedBindings
        .filter((binding) => binding.type === 'VIEWER_FILTER')
        .map((binding) => [binding.name, binding.viewerFilterKey ?? binding.name])));
      setFixedValues(Object.fromEntries(loadedBindings
        .filter((binding) => binding.type === 'FIXED')
        .map((binding) => [binding.name, binding.value])));
      setPreviewValues(Object.fromEntries(loadedBindings
        .filter((binding) => binding.type === 'VIEWER_FILTER' && binding.value !== null)
        .map((binding) => [binding.name, binding.value])));
    } else if (queries[0]) {
      setSelectedQueryVersionId(queries[0].queryVersionId);
      setLimits({ maxRows: Math.min(500, queries[0].maxRows), queryTimeoutSeconds: Math.min(15, queries[0].queryTimeoutSeconds), cacheTtlSeconds: 60 });
    }
    return true;
  }, [versionId, metadata]);
  const { initialReady, loaded, notice } = useBiEditorLoad(versionId, '数据集', loadInitial);

  useEffect(() => {
    setBindingTypes((current) => {
      const next = { ...current };
      parameters.forEach((parameter) => {
        next[parameter.name] ??= parameter.required ? 'FIXED' : 'VIEWER_FILTER';
      });
      return next;
    });
    setViewerFilterKeys((current) => {
      const next: Record<string, string> = {};
      parameters.forEach((parameter) => {
        next[parameter.name] = current[parameter.name] ?? parameter.name;
      });
      return next;
    });
  }, [parameters]);

  const immutableDefinition = Boolean(version && version.status !== 'DRAFT');
  const metadataReadonly = !initialReady || !permissions.canWrite || operation.pending;
  const readonly = metadataReadonly || immutableDefinition;

  const bindings = useCallback((forPreview: boolean): DatasetParameterBinding[] => parameters.map((parameter) => {
    const type = bindingTypes[parameter.name] ?? 'VIEWER_FILTER';
    const saved = version?.queryVersionId === selectedQueryVersionId ? version.bindings?.find(binding => binding.name === parameter.name) : undefined;
    return {
      required: saved?.required ?? parameter.required,
      name: parameter.name,
      type,
      viewerFilterKey: type === 'VIEWER_FILTER'
        ? viewerFilterKeys[parameter.name] ?? parameter.name
        : undefined,
      value: type === 'FIXED'
        ? Object.prototype.hasOwnProperty.call(fixedValues, parameter.name) ? fixedValues[parameter.name] : ''
        : forPreview ? previewValues[parameter.name] ?? saved?.value ?? '' : saved?.value ?? null
    };
  }), [bindingTypes, fixedValues, parameters, previewValues, viewerFilterKeys, version, selectedQueryVersionId]);

  async function saveDraft() {
    if (!initialReady || !permissions.canWrite) return;
    if (immutableDefinition && changes.definitionDirty) { setError('版本定义只读，请在资源列表创建草稿后修改定义。'); return; }
    const submittedRevision = changes.revision();
    const submittedDefinitionRevision = changes.definitionRevision();
    return operation.run('保存', async (isCurrent) => {
      fields.clear();
      try {
        validateBiMetadata({ code: version ? undefined : code, name, description });
        let next = version;
        if (!version || changes.definitionDirty) {
          if (!selectedQuery && !pinnedVersion) throw new BiFieldError('queryVersionId', '请选择已发布查询');
          const payload = buildCreateDatasetPayload({
            code, name, description, queryVersionId: selectedQueryVersionId,
            ...limits, bindings: bindings(false), parameters
          }, selectedQuery);
          setLoading(true);
          next = version
            ? await updateDatasetDraft(version.versionId, {
                expectedVersionNo: version.versionNo,
                queryVersionId: payload.queryVersionId,
                bindings: payload.bindings,
                maxRows: payload.maxRows,
                queryTimeoutSeconds: payload.queryTimeoutSeconds,
                cacheTtlSeconds: payload.cacheTtlSeconds
              })
            : await createDataset(payload);
          if (!isCurrent()) return;
          setVersion(next);
          changes.markDraftSaved(submittedDefinitionRevision);
          setValidation(next.validation);
        }
        if (!next || !isCurrent()) return;
        const rootVersionNo = await metadata.save(next.datasetId, { name: name.trim(), description: description.trim() || undefined }, isCurrent);
        if (!isCurrent()) return;
        setDatasetVersionNo(rootVersionNo);
        changes.markSaved(submittedRevision);
        onSaved?.(next);
        message.success(immutableDefinition ? '信息已保存' : '草稿已保存');
      } catch (caught) {
        if (!isCurrent()) return;
        if (caught instanceof BiFieldError) {
          if (caught.field in limits) setAdvanced(['advanced']);
          fields.report(caught);
        } else {
          setError(caught instanceof Error ? caught.message : '保存草稿失败');
        }
      } finally {
        if (isCurrent()) setLoading(false);
      }
    });
  }

  async function validateDraft() {
    if (!initialReady || immutableDefinition || !permissions.canWrite) return;
    return operation.run('校验', async (isCurrent) => {
    setError(undefined);
    if (!version) {
      setError('请先保存草稿');
      return;
    }
    try {
      await validateDatasetVersion(version.versionId, version.versionNo);
      const refreshedVersion = await getDatasetVersion(version.versionId);
      if (!isCurrent()) return;
      setVersion(refreshedVersion);
      setValidation(refreshedVersion.validation);
    } catch (caught) {
      if (isCurrent()) setError(normalizeBiLifecycleError(caught));
    }

    });
  }

  async function previewDraft() {
    if (!initialReady || !permissions.canWrite || (version && !['DRAFT', 'PUBLISHED', 'ARCHIVED'].includes(version.status))) return;
    return operation.run('预览', async (isCurrent) => {
    setError(undefined);
    if (!version) {
      setError('请先保存草稿');
      return;
    }
    setPreview(undefined);
    setPreviewError(undefined);
    setPreviewLoading(true);
    try {
      const previewVersion = version.status === 'DRAFT' ? previewDatasetVersion : previewPublishedDatasetVersion;
      const result = await previewVersion(version.versionId, {
        viewerFilterValues: buildPreviewValues(bindings(true), parameters)
      });
      if (!isCurrent()) return;
      setPreview(result);
    } catch (caught) {
      if (!isCurrent()) return;
      setPreviewError(caught instanceof ApiError && caught.code === 'BI_RESULT_TOO_LARGE'
        ? '查询结果超过最大行数或大小限制，请缩小筛选范围或调整数据集上限。'
        : caught instanceof Error && caught.message.trim() ? caught.message : '预览失败');
    } finally {
      if (isCurrent()) setPreviewLoading(false);
    }

    });
  }

  async function publishDraft() {
    if (!initialReady || immutableDefinition || !permissions.canPublish || changes.dirty || validation?.valid !== true) return;
    return operation.run('发布', async (isCurrent) => {
    setError(undefined);
    if (!version) {
      setError('请先保存草稿');
      return;
    }
    if (!datasetVersionNo) {
      setError('数据集版本信息缺失，请重新打开草稿后再发布');
      return;
    }
    setPublishLoading(true);
    try {
      const next = await publishDatasetVersion(version.versionId, {
        expectedVersionNo: version.versionNo,
        expectedDatasetVersionNo: datasetVersionNo
      });
      if (!isCurrent()) return;
      setVersion(next);
      setDatasetVersionNo(metadata.advance(next.datasetId));
      onPublished?.(next);
    } catch (caught) {
      if (isCurrent()) setError(normalizeBiLifecycleError(caught));
    } finally {
      if (isCurrent()) setPublishLoading(false);
    }

    });
  }

  const previewColumns: ColumnsType<Record<string, BiScalar>> = (preview?.columns ?? []).map((column) => ({
    title: column,
    dataIndex: column
  }));
  const previewRows = (preview?.rows ?? []).map((row, index) => ({
    ...Object.fromEntries(Object.entries(row.values).map(([key, value]) => [key, value.value])),
    __rowKey: String(index)
  }));

  function limitControl(field: keyof typeof limits) {
    const { label, min, max } = datasetLimitRules(selectedQuery)[field];
    return <Form.Item layout="vertical" label={label} required {...fields.feedback(field)} style={{ marginBottom: 0 }}>
      <InputNumber<number> aria-label={label} {...fields.control(field)} value={limits[field]} disabled={readonly}
        placeholder={`${min}–${max}`} aria-valuemin={min} aria-valuemax={max}
        onChange={value => {
          fields.clear(field);
          changes.markDirty();
          setLimits(current => ({ ...current, [field]: value }));
        }} />
    </Form.Item>;
  }

  const editorContent = (
    <AnalyticsEditorShell dirty={changes.dirty} busy={operation.pending} showHeading={!embedded} title="数据集编辑"
      actions={<Space wrap>
        <Button aria-label={immutableDefinition ? '保存信息' : '保存草稿'} onClick={saveDraft} disabled={!initialReady || operation.pending || !permissions.canWrite || (!version && catalog.length === 0)} loading={loading}>
          {immutableDefinition ? '保存信息' : '保存草稿'}
        </Button>
        <Button aria-label="校验" onClick={validateDraft} disabled={!initialReady || immutableDefinition || changes.dirty || operation.pending || !permissions.canWrite || !version}>
          校验
        </Button>
        <Button aria-label="预览" onClick={previewDraft}
          disabled={!initialReady || changes.dirty || operation.pending || !permissions.canWrite || !version || !['DRAFT', 'PUBLISHED', 'ARCHIVED'].includes(version.status) || previewLoading} loading={previewLoading}>
          预览
        </Button>
        <Button aria-label="发布" type="primary" onClick={publishDraft}
          disabled={!initialReady || immutableDefinition || changes.dirty || operation.pending || !permissions.canPublish || !version || validation?.valid !== true} loading={publishLoading}>
          发布
        </Button>
      </Space>}
    >
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {notice}
      {(error || previewError) && <Alert type="error" showIcon message={error ?? previewError} />}
        {immutableDefinition && <Alert type="info" showIcon message="版本定义只读" description={permissions.canWrite ? '名称和描述可通过“保存信息”维护。修改定义请在资源列表创建草稿。' : '修改定义请在资源列表创建草稿。'} />}
      {displayedQueryVersionId ? <Typography.Text type="secondary">
        当前查询版本 <CopyableText label="当前查询版本" value={displayedQueryVersionId} />
      </Typography.Text> : null}
      <div>
      <Form scrollToFirstError={{ focus: true }} layout="vertical">
        <Form.Item label="编码" required {...fields.feedback('code')}>
          <Input aria-label="编码" {...fields.control('code')} value={code} disabled={readonly || Boolean(version)} onChange={(event) => { fields.clear('code'); setError(undefined); changes.markMetadataDirty(); return setCode(event.target.value); }} />
        </Form.Item>
        <Form.Item label="名称" required {...fields.feedback('name')}>
          <Input aria-label="名称" {...fields.control('name')} value={name} disabled={metadataReadonly} onChange={(event) => { fields.clear('name'); setError(undefined); changes.markMetadataDirty(); return setName(event.target.value); }} />
        </Form.Item>
        <Form.Item label="描述" {...fields.feedback('description')}>
          <Input.TextArea aria-label="描述" {...fields.control('description')} value={description} disabled={metadataReadonly} onChange={(event) => { fields.clear('description'); setError(undefined); changes.markMetadataDirty(); return setDescription(event.target.value); }} />
        </Form.Item>
        <Form.Item label="已发布查询" required {...fields.feedback('queryVersionId')}>
          <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择已发布查询"} notFoundContent="暂无可用选项"
            aria-label="已发布查询" {...fields.control('queryVersionId')}
            value={selectedQueryVersionId || undefined}
            disabled={readonly || catalog.length === 0}
            allowClear onChange={(value: string | undefined) => { fields.clear(); changes.markDirty(); return setSelectedQueryVersionId(value ?? ''); }}
          >
            {catalog.map((query) => {
              const option = queryCatalogOption(query);
              return <Select.Option label={option.label} key={option.value} value={option.value}>{option.label}</Select.Option>;
            })}
          </Select>
        </Form.Item>
      </Form>
      {loaded && catalog.length === 0 && !loading && (
        <Alert
          type="info"
          showIcon
          message="还没有可用的已发布查询"
          description={<>请确认 Query 已发布并配置数据集访问控制，且数据源已授权当前租户。</>}
        />
      )}
      {selectedQuery && (
        <Descriptions size="small" bordered column={1}>
          <Descriptions.Item label="查询">{selectedQuery.queryCode}</Descriptions.Item>
          <Descriptions.Item label="治理">{queryCatalogOption(selectedQuery).description}</Descriptions.Item>
          <Descriptions.Item label="Query Version">{selectedQuery.queryVersionId}</Descriptions.Item>
        </Descriptions>
      )}
      </div>
      <div>
      <Space direction="vertical" size={8}>
        <Typography.Text strong>参数绑定</Typography.Text>
        {parameters.map((parameter) => {
          const type = bindingTypes[parameter.name] ?? 'VIEWER_FILTER';
          return (
            <Space key={parameter.name} wrap>
              <Typography.Text>{parameter.name}</Typography.Text>
              <Typography.Text type="secondary">{parameter.type}{parameter.format ? `/${parameter.format}` : ''}</Typography.Text>
              <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={`${parameter.name} 绑定类型`} notFoundContent="暂无可用选项"
                aria-label={`${parameter.name} 绑定类型`}
                value={type}
                disabled={readonly}
                onChange={(value: string) => { changes.markDirty(); return setBindingTypes((current) => ({
                  ...current,
                  [parameter.name]: value as DatasetParameterBinding['type']
                })); }}
              >
                <Select.Option label={"FIXED"} value="FIXED">FIXED</Select.Option>
                <Select.Option label={"VIEWER_FILTER"} value="VIEWER_FILTER">VIEWER_FILTER</Select.Option>
              </Select>
              {type === 'FIXED' ? (
                <Input
                  aria-label={`${parameter.name} 固定值`}
                  value={String(fixedValues[parameter.name] ?? '')}
                  disabled={readonly}
                  onChange={(event) => { changes.markDirty(); return setFixedValues((current) => ({
                    ...current,
                    [parameter.name]: event.target.value
                  })); }}
                />
              ) : (
                <Input
                  aria-label={`${parameter.name} 预览值`}
                  value={String(previewValues[parameter.name] ?? '')}
                  disabled={metadataReadonly}
                  onChange={(event) => setPreviewValues((current) => ({
                    ...current,
                    [parameter.name]: event.target.value
                  }))}
                />
              )}
            </Space>
          );
        })}
      </Space>
      <Space direction="vertical" size={8}>
        <Typography.Text strong>输出 Schema</Typography.Text>
        <Space wrap>
          {columns.map((column) => (
            <Typography.Text key={column.name}>{column.name}</Typography.Text>
          ))}
        </Space>
      </Space>
      <Collapse ghost activeKey={advanced} onChange={setAdvanced} items={[{
        key: 'advanced', label: '高级设置', children: <div className="analytics-editor-shell__limits">
          {limitControl('maxRows')}
          {limitControl('queryTimeoutSeconds')}
          {limitControl('cacheTtlSeconds')}
        </div>
      }]} />
      </div>
      {initialReady && <BiValidationSummary modified={changes.definitionDirty} validation={validation} />}
    </Space>
    </AnalyticsEditorShell>
  );

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {embedded ? editorContent : (
        <Card title="Dataset 编辑器" loading={loading && catalog.length === 0}>
          {editorContent}
        </Card>
      )}
      {preview && (
        <Card
          title="预览结果"
          extra={<Typography.Text type="secondary">预览成功，返回 {previewRows.length} 行</Typography.Text>}
        >
          {previewRows.length === 0 ? (
            <Empty description="预览成功，没有返回数据" />
          ) : (
            <ResponsiveTable
              rowKey="__rowKey"
              columns={previewColumns}
              dataSource={previewRows}
              pagination={false}
              size="small"
              scroll={{ x: 'max-content' }}
            />
          )}
        </Card>
      )}
    </Space>
  );
}
