import { schemaRequired } from '../../../shared/ui/JsonEditor/jsonSchemaEditorModel';
import { Collapse, Form, Input, InputNumber, Select, Space, Switch, Typography } from 'antd';
import { useId, useMemo } from 'react';
import type { FileParseCapabilityCatalog, FileParseJsonObject, FileParseStageCode } from '../../../entities/file-parsing/types';
import type { FileParseFlowDefinition } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseFlowAuthoringContext } from '../tool-flow/FileParseStageFlowAuthoring';
import type { FileParseToolFlowEditorHandle } from '../tool-flow/FileParseToolFlowEditor';
import { JsonObjectEditor, type JsonObjectEditorHandle, type JsonObjectIssue } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import { FileParseStageFlowModal } from './FileParseStageFlowModal';
import { REQUIRED_STAGES, findProcessorOption, isFlowHost, processorsForStage, processorKey, processorSelectOptions, routePolicySelectOptions, stageLabel } from './fileParseProfileEditorOptions';

export function FileParseProfileStageCard({
  index,
  stageCode,
  catalog,
  disabled,
  enabled,
  initialized,
  weight,
  parameters,
  onParametersChange,
  parametersOpen,
  onParametersOpen,
  onEdit,
  onProcessorChange,
  parameterRef,
  parameterIssue,
  flow, flowRef, onFlowChange, authoringContext, onFlowInvalid
}: {
  index: number;
  stageCode: FileParseStageCode;
  catalog?: FileParseCapabilityCatalog;
  disabled: boolean;
  enabled: boolean;
  initialized: boolean;
  weight: number;
  parameters?: FileParseJsonObject;
  parametersOpen?: boolean;
  onParametersOpen: (expanded: boolean) => void;
  onParametersChange: (value: FileParseJsonObject) => void;
  onEdit?: () => void;
  onProcessorChange: (processorKeyValue: string) => void;
  parameterIssue?: JsonObjectIssue;
  parameterRef: (handle: JsonObjectEditorHandle | null) => void;
  flow?:FileParseFlowDefinition;
  flowRef:(handle:FileParseToolFlowEditorHandle|null)=>void;
  onFlowChange:(value:FileParseFlowDefinition)=>void;
  authoringContext?:FileParseFlowAuthoringContext;
  onFlowInvalid: () => void;
}) {
  const processorId = useId();
  const processorCode = Form.useWatch(['stages', stageCode, 'processorCode']) as string | undefined;
  const processorVersion = Form.useWatch(['stages', stageCode, 'processorVersion']) as string | undefined;
  const routePolicyCode = Form.useWatch(['stages', stageCode, 'routePolicyCode']) as string | undefined;
  const processorOptions = useMemo(
    () => processorSelectOptions(catalog, stageCode, processorCode, processorVersion),
    [catalog, processorCode, processorVersion, stageCode]
  );
  const routeOptions = useMemo(
    () => routePolicySelectOptions(catalog, routePolicyCode),
    [catalog, routePolicyCode]
  );
  const hasProcessors = processorsForStage(catalog, stageCode).length > 0;
  const selectedProcessorKey = processorCode && processorVersion
    ? processorKey(processorCode, processorVersion)
    : undefined;

  const processor = findProcessorOption(catalog, stageCode, processorCode ?? '', processorVersion ?? '');
  const requiredParameters = processor ? schemaRequired(processor.safeParameterSchema)
    .filter(name => name !== 'flow' || !isFlowHost(stageCode, processorCode ?? '', processorVersion ?? '')) : [];

  return (
    <section
      aria-label={`${stageLabel(stageCode)}阶段`}
      style={{
        border: '1px solid var(--ant-color-border-secondary, #f0f0f0)',
        borderRadius: 8,
        padding: 12
      }}
    >
      <Space direction="vertical" size={0} style={{ width: '100%' }}>
        <Space style={{ width: '100%', justifyContent: 'space-between' }} wrap>
          <Typography.Text strong>
            {index + 1}. {stageLabel(stageCode)}
            <Typography.Text type="secondary" style={{ marginLeft: 8, fontWeight: 400 }}>
              {stageCode}
            </Typography.Text>
            <Typography.Text type="secondary" style={{ marginLeft: 12, fontWeight: 400 }}>
              {enabled ? `权重 ${weight}%` : '未启用'}
            </Typography.Text>
          </Typography.Text>
          <Typography.Text type="secondary">{REQUIRED_STAGES.has(stageCode) ? '必选阶段' : !hasProcessors ? '暂无已注册处理器' : enabled ? '已启用' : '已关闭'}</Typography.Text>
        </Space>

        {!enabled && <Typography.Paragraph type="secondary" style={{ marginTop: 16 }}>此阶段未启用，开启后可配置处理器、路由与参数。</Typography.Paragraph>}
        {/* Keep editors mounted so switching off preserves unfinished parameter and Flow drafts. */}
        {initialized && <div style={{ display: enabled ? undefined : 'none' }}>
        <div style={{ display: 'flex', flexWrap: 'wrap', width: '100%', gap: 16 }}>
          <Form.Item
            label="处理器" htmlFor={processorId}
            required
            style={{ minWidth: 0, flex: '1 1 280px' }}
            extra={<span id={processorId + '-hint'}>仅可选择已注册 Processor</span>}
          >
            <Select id={processorId} aria-label="处理器" aria-required="true" aria-describedby={processorId + '-hint'}
              style={{ width: '100%' }} notFoundContent="暂无可选项"
              showSearch
              allowClear={false}
              value={selectedProcessorKey}
              options={processorOptions}
              optionFilterProp="label"
              placeholder="选择处理器"
              disabled={disabled || !enabled}
              onChange={onProcessorChange}
            />
          </Form.Item>
          <Form.Item name={['stages', stageCode, 'stageCode']} hidden><Input /></Form.Item>
          <Form.Item name={['stages', stageCode, 'processorCode']} hidden rules={[{ required: enabled }]}>
            <Input />
          </Form.Item>
          <Form.Item name={['stages', stageCode, 'processorVersion']} hidden rules={[{ required: enabled }]}>
            <Input />
          </Form.Item>
          <Form.Item name={['stages', stageCode, 'weight']} hidden>
            <InputNumber />
          </Form.Item>
          <Form.Item name={['stages', stageCode, 'skipped']} hidden valuePropName="checked"><Switch /></Form.Item>
          <Form.Item
            name={['stages', stageCode, 'routePolicyCode']}
            label="路由策略"
            rules={[{ required: enabled, message: '请选择路由策略' }]}
            style={{ minWidth: 0, flex: '1 1 240px' }}
            extra="仅可选择已注册路由策略"
          >
            <Select style={{ width: '100%' }} notFoundContent="暂无可选项"
              showSearch
              allowClear={false}
              options={routeOptions}
              optionFilterProp="label"
              placeholder="选择路由策略"
              disabled={disabled || !enabled}
            />
          </Form.Item>
        </div>

        {isFlowHost(stageCode,processorCode??'',processorVersion??'')?<FileParseStageFlowModal key={`${processorCode}:${processorVersion}`} ref={flowRef} stageCode={stageCode} value={flow} onChange={onFlowChange} onEdit={onEdit} disabled={disabled||!enabled} context={authoringContext} onInvalid={onFlowInvalid}/>:null}
        {requiredParameters.length > 0 && <Typography.Paragraph style={{ marginTop: 12 }}>
          必填参数：{requiredParameters.join('、')}。请在下方填写；基础格式在此校验，完整约束以服务端校验为准。
        </Typography.Paragraph>}
        <Collapse
          activeKey={(parametersOpen ?? (requiredParameters.length > 0)) ? ['params'] : []}
          onChange={keys => onParametersOpen(keys.includes('params'))}
          ghost
          size="small"
          items={[{
            key: 'params',
            label: '安全参数',
            children: (
              <JsonObjectEditor
                ref={parameterRef}
                issue={parameterIssue}
                value={parameters}
                onEdit={onEdit}
                onChange={onParametersChange}
                disabled={disabled || !enabled}
                addButtonLabel="新增参数"
                emptyText="暂无安全参数"
                ariaLabelPrefix={`${stageCode} 参数`}
              />
            )
          }]}
        />
        </div>}
      </Space>
    </section>
  );
}
