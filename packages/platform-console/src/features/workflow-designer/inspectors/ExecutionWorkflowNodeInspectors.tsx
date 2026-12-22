import { workflowDesignerReason } from '../workflowDesignerReason';
import { WorkflowParameterEditor } from '../WorkflowParameterEditor';
import { argumentFields } from '../workflowDataBinding';
import { availableWorkflowToolCapabilities } from '../workflowToolCapabilities';
import type { WorkflowDesignerCatalogReference } from '../../../entities/workflow/designerCatalogTypes';
import type { WorkflowNodeInspectorProps } from '../workflowNodeInspectorModel';
import {
  BooleanField,
  DynamicPortList,
  type DynamicPortEntry,
  InspectorSection,
  JsonObjectField,
  numberValue,
  PositiveIntegerField,
  recordValue,
  replaceDynamicOutputPorts,
  SelectField,
  TextAreaField,
  TextField,
  textValue,
  updateConfigField
} from './WorkflowInspectorFields';

export function ToolWorkflowNodeInspector(props: WorkflowNodeInspectorProps) {
  const { node, editable, catalog, onChange, contract } = props;
  const schemaFields = argumentFields(contract?.argumentsSchema ?? {});
  const fields = schemaFields.length ? schemaFields : contract?.argumentFields ?? [];
  const agentCapabilities = availableWorkflowToolCapabilities(catalog?.agentCapabilities ?? []);
  const capabilities = catalog?.toolCapabilities?.length ? catalog.toolCapabilities.map((capability) => ({
    ...capability,
    metadataScope: agentCapabilities.find((item) => item.capabilityCode === capability.capabilityCode
      && item.capabilityVersion === capability.capabilityVersion)?.metadataScope
  })) : agentCapabilities.map((capability) => ({ ...capability,
    available: capability.minimumApprovalMode === 'NONE',
    unavailableReason: capability.minimumApprovalMode === 'NONE' ? null : 'WORKFLOW_TOOL_APPROVAL_UNAVAILABLE'
  }));
  const selectedCapability = capabilities.find((item) => (
    item.capabilityCode === textValue(node.config.capabilityCode)
      && item.capabilityVersion === numberValue(node.config.capabilityVersion)
  ));
  return (
    <>
      <InspectorSection title="工具能力" description="按当前租户展示可用能力，同名同版本优先使用租户配置；执行身份由流程运行上下文恢复。">
        {capabilities.length ? (
          <SelectField
            label="工具能力"
            value={selectedCapability ? capabilityKey(selectedCapability) : ''}
            disabled={!editable}
            options={[
              { value: '', label: '请选择已发布能力' },
              ...capabilities.map((item) => ({
                value: capabilityKey(item),
                label: `${item.capabilityCode} · v${item.capabilityVersion}${item.metadataScope ? ` · ${item.metadataScope}` : ''}${item.available ? '' : ` · ${workflowDesignerReason(item.unavailableReason) ?? '暂不可用'}`}`,
                disabled: !item.available
              }))
            ]}
            onChange={(key) => {
              const capability = capabilities.find((item) => capabilityKey(item) === key);
              if (capability && !capability.available) return;
              onChange(updateConfigFields(node, capability ? {
                capabilityCode: capability.capabilityCode,
                capabilityVersion: capability.capabilityVersion
              } : {
                capabilityCode: undefined,
                capabilityVersion: undefined
              }));
            }}
          />
        ) : (
          <div className="workflow-inspector-grid">
            <TextField
              label="能力编码"
              value={textValue(node.config.capabilityCode)}
              disabled={!editable}
              placeholder="例如：customer.lookup"
              onChange={(value) => onChange(updateConfigField(node, 'capabilityCode', value))}
            />
            <PositiveIntegerField
              label="能力版本"
              value={numberValue(node.config.capabilityVersion)}
              disabled={!editable}
              onChange={(value) => onChange(updateConfigField(node, 'capabilityVersion', value))}
            />
          </div>
        )}
        {fields.length > 0 ? (
          <WorkflowParameterEditor
            fields={fields} inputs={contract?.availableInputs ?? []} config={node.config} editable={editable}
            nodeNames={props.nodeNames} onFocusNode={props.onFocusNode} drafts={props.fieldDrafts}
            onDraftChange={props.onFieldDraftChange} onChange={(config) => onChange({ config })}
          />
        ) : contract?.unavailableReason ? <p className="workflow-data-editor__notice">{workflowDesignerReason(contract.unavailableReason)}</p> : null}
        <details open={fields.length === 0}>
          <summary>高级参数</summary>
        <JsonObjectField
          label="固定参数"
          value={recordValue(node.config.arguments)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'arguments', value))}
        />
        <JsonObjectField
          label="输入引用映射"
          value={recordValue(node.config.argumentRefs)}
          disabled={!editable}
          description="键为工具参数，值为流程输入引用名。"
          onChange={(value) => onChange(updateConfigField(node, 'argumentRefs', value))}
        />
        </details>

      </InspectorSection>
      <SuccessfulOutputs {...props} />
    </>
  );
}

export function AgentWorkflowNodeInspector({
  node,
  editable,
  catalog,
  onChange
}: WorkflowNodeInspectorProps) {
  const definitions = catalog?.agentDefinitions?.filter((item) => item.status === 'ACTIVE') ?? [];
  const definitionId = textValue(node.config.agentDefinitionId);
  const releases = (catalog?.agentReleasesByDefinitionId?.[definitionId] ?? [])
    .filter((item) => item.status === 'ACTIVE');
  const threadStrategy = textValue(node.config.threadStrategy)
    || (textValue(node.config.threadId) ? 'EXISTING' : 'NEW');
  return (
    <InspectorSection title="Agent 配置" description="选择已发布版本；权限和会话信息不会保存在节点配置中。">
      {definitions.length ? (
        <SelectField
          label="Agent 定义"
          value={definitions.some((item) => item.definitionId === definitionId) ? definitionId : ''}
          disabled={!editable}
          options={[
            { value: '', label: '请选择 Agent' },
            ...definitions.map((item) => ({
              value: item.definitionId,
              label: `${item.name} · ${item.code} · ${item.metadataScope}`
            }))
          ]}
          onChange={(value) => onChange(updateConfigFields(node, {
            agentDefinitionId: value || undefined,
            agentReleaseId: undefined
          }))}
        />
      ) : (
        <TextField
          label="Agent 定义"
          value={definitionId}
          disabled={!editable}
          placeholder="定义 ID"
          onChange={(value) => onChange(updateConfigField(node, 'agentDefinitionId', value))}
        />
      )}
      {releases.length ? (
        <SelectField
          label="Agent 发布版本"
          value={textValue(node.config.agentReleaseId)}
          disabled={!editable}
          options={[
            { value: '', label: '请选择已发布版本' },
            ...releases.map((item) => ({
              value: item.releaseId,
              label: `Release ${item.releaseNo} · ${item.releaseId}`
            }))
          ]}
          onChange={(value) => onChange(updateConfigField(node, 'agentReleaseId', value))}
        />
      ) : (
        <TextField
          label="Agent 发布版本"
          value={textValue(node.config.agentReleaseId)}
          disabled={!editable}
          placeholder="发布 ID"
          onChange={(value) => onChange(updateConfigField(node, 'agentReleaseId', value))}
        />
      )}
      <SelectField
        label="会话策略"
        value={threadStrategy}
        disabled={!editable}
        options={[
          { value: 'NEW', label: '每次运行创建新会话' },
          { value: 'EXISTING', label: '继续指定的 Agent 会话' }
        ]}
        onChange={(value) => {
          if (value === 'NEW') {
            onChange(updateConfigFields(node, { threadStrategy: 'NEW', threadId: undefined }));
          } else {
            onChange(updateConfigField(node, 'threadStrategy', 'EXISTING'));
          }
        }}
      />
      {threadStrategy === 'EXISTING' ? (
        <TextField
          label="连续会话 ID"
          value={textValue(node.config.threadId)}
          disabled={!editable}
          placeholder="请输入已有会话 ID"
          onChange={(value) => onChange(updateConfigField(node, 'threadId', value))}
        />
      ) : null}
      <TextAreaField
        label="执行指令"
        value={textValue(node.config.instruction)}
        disabled={!editable}
        rows={4}
        onChange={(value) => onChange(updateConfigField(node, 'instruction', value))}
      />
      <SelectField
        label="数据分级"
        value={textValue(node.config.dataClassification) || 'INTERNAL'}
        disabled={!editable}
        options={[
          { value: 'PUBLIC', label: '公开' },
          { value: 'INTERNAL', label: '内部' },
          { value: 'CONFIDENTIAL', label: '机密' },
          { value: 'RESTRICTED', label: '受限' }
        ]}
        onChange={(value) => onChange(updateConfigField(node, 'dataClassification', value))}
      />
      <TextField
        label="安全摘要"
        value={textValue(node.config.safeSummary)}
        disabled={!editable}
        description="用于审计展示，不要填写敏感正文。"
        onChange={(value) => onChange(updateConfigField(node, 'safeSummary', value))}
      />
      <div className="workflow-inspector-grid">
        <DurationField
          label="执行期限"
          value={numberValue(node.config.deadlineSeconds)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'deadlineSeconds', value))}
        />
        <DurationField
          label="保留期限"
          value={numberValue(node.config.retentionSeconds)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'retentionSeconds', value))}
        />
      </div>
    </InspectorSection>
  );
}

export function SandboxWorkflowNodeInspector(props: WorkflowNodeInspectorProps) {
  const { node, editable, catalog, onChange } = props;
  const execution = sandboxExecutionConfig(node);
  const template = recordValue(execution.template);
  const profile = recordValue(execution.profile);
  const providerRoute = recordValue(execution.providerRoute);
  return (
    <>
      <InspectorSection title="沙箱资源" description="选择显式 APP 或 GLOBAL 元数据引用，不接受隐式默认 App。">
        <ReferenceFields
          label="沙箱模板"
          value={template}
          options={catalog?.sandboxTemplates}
          editable={editable}
          onChange={(value) => onChange(updateSandboxReference(node, 'template', value))}
        />
        <ReferenceFields
          label="资源规格"
          value={profile}
          options={catalog?.sandboxProfiles}
          editable={editable}
          onChange={(value) => onChange(updateSandboxReference(node, 'profile', value))}
        />
        <ReferenceFields
          label="提供方路由"
          value={providerRoute}
          options={catalog?.sandboxProviderRoutes}
          editable={editable}
          onChange={(value) => onChange(updateSandboxReference(node, 'providerRoute', value))}
        />
      </InspectorSection>
      <InspectorSection title="进程与恢复" description="进程在受控工作区执行，密钥只能填写服务端引用编码。">
        <JsonObjectField
          label="进程规格"
          value={recordValue(execution.process)}
          disabled={!editable}
          rows={8}
          onChange={(value) => onChange(updateSandboxExecutionField(node, 'process', value))}
        />
        <JsonObjectField
          label="请求文件"
          value={recordValue(execution.request)}
          disabled={!editable}
          onChange={(value) => onChange(updateSandboxExecutionField(node, 'request', value))}
        />
        <PositiveIntegerField
          label="等待超时（毫秒）"
          value={numberValue(execution.waitTimeoutMillis)}
          disabled={!editable}
          onChange={(value) => onChange(updateSandboxExecutionField(node, 'waitTimeoutMillis', value))}
        />
        <TextAreaField
          label="执行指令"
          value={textValue(node.config.instruction)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'instruction', value))}
        />
        <div className="workflow-inspector-grid">
          <BooleanField
            label="超时自动重试"
            value={node.config.retryOnTimeout === true}
            disabled={!editable}
            onChange={(value) => onChange(updateConfigField(node, 'retryOnTimeout', value))}
          />
          <BooleanField
            label="未知状态自动重试"
            value={node.config.retryOnUnknown === true}
            disabled={!editable}
            onChange={(value) => onChange(updateConfigField(node, 'retryOnUnknown', value))}
          />
        </div>
        <PositiveIntegerField
          label="重试间隔（秒）"
          value={numberValue(node.config.retryAfterSeconds)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'retryAfterSeconds', value))}
        />
      </InspectorSection>
      <SuccessfulOutputs {...props} />
    </>
  );
}

export function SubWorkflowNodeInspector({ node }: WorkflowNodeInspectorProps) {
  return (
    <InspectorSection title="子流程">
      <div className="workflow-inspector-unavailable" role="status">
        <strong>运行时暂未支持</strong>
        <p>现有模板数据会原样保留，但在运行时能力完成前不能新增或发布此类节点。</p>
        {textValue(node.config.flowCode) ? <code>{textValue(node.config.flowCode)}</code> : null}
      </div>
    </InspectorSection>
  );
}

function SuccessfulOutputs({ node, editable, onChange, onRemovePort }: WorkflowNodeInspectorProps) {
  const entries = outputEntries(node);
  function update(next: DynamicPortEntry[]) {
    onChange(replaceDynamicOutputPorts(node, next, {
      successPorts: next.map((entry) => entry.portKey)
    }));
  }
  return (
    <InspectorSection title="路由" description="只有成功结果可以从这些端口继续流转。">
      <DynamicPortList
        label="成功输出端口"
        entries={entries}
        editable={editable}
        addLabel="添加输出"
        onAdd={() => {
          const portKey = nextPortKey(entries.map((entry) => entry.portKey), 'success');
          update([...entries, { portKey, label: `成功 ${entries.length + 1}` }]);
        }}
        onRename={(portKey, label) => update(entries.map((entry) => (
          entry.portKey === portKey ? { ...entry, label } : entry
        )))}
        onRemove={(portKey) => {
          if (onRemovePort) {
            onRemovePort(portKey);
            return;
          }
          update(entries.filter((entry) => entry.portKey !== portKey));
        }}
      />
    </InspectorSection>
  );
}

function ReferenceFields({
  label,
  value,
  options,
  editable,
  onChange
}: {
  label: string;
  value: Record<string, unknown>;
  options?: WorkflowDesignerCatalogReference[];
  editable: boolean;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const code = textValue(value.code);
  const version = numberValue(value.version);
  const metadataScope = textValue(value.metadataScope) || 'APP';
  if (options?.length) {
    const selected = options.find((item) => (
      item.code === code && item.version === version && item.metadataScope === metadataScope
    ));
    return (
      <SelectField
        label={label}
        value={selected ? catalogReferenceKey(selected) : ''}
        disabled={!editable}
        options={[
          { value: '', label: `请选择${label}` },
          ...options.map((item) => ({
            value: catalogReferenceKey(item),
            label: item.displayName
          }))
        ]}
        onChange={(key) => {
          const next = options.find((item) => catalogReferenceKey(item) === key);
          onChange(next ? { metadataScope: next.metadataScope, code: next.code, version: next.version } : {});
        }}
      />
    );
  }
  return (
    <div className="workflow-inspector-reference">
      <TextField
        label={label}
        value={code}
        disabled={!editable}
        onChange={(nextCode) => onChange({ ...value, metadataScope, code: nextCode, version })}
      />
      <PositiveIntegerField
        label={`${label}版本`}
        value={version}
        disabled={!editable}
        onChange={(nextVersion) => onChange({ ...value, metadataScope, code, version: nextVersion })}
      />
    </div>
  );
}

function catalogReferenceKey(reference: WorkflowDesignerCatalogReference): string {
  return `${reference.metadataScope}:${reference.code}:${reference.version}`;
}

function capabilityKey(
  capability: { metadataScope?: string; capabilityCode: string; capabilityVersion: number }
) {
  return `${capability.metadataScope ?? "WORKFLOW"}:${capability.capabilityCode}:${capability.capabilityVersion}`;
}

function updateConfigFields(
  node: WorkflowNodeInspectorProps['node'],
  values: Record<string, unknown>
) {
  const config = { ...node.config };
  Object.entries(values).forEach(([key, value]) => {
    if (value === undefined || value === '') {
      delete config[key];
    } else {
      config[key] = value;
    }
  });
  return { config };
}

function outputEntries(node: WorkflowNodeInspectorProps['node']): DynamicPortEntry[] {
  return node.ports
    .filter((port) => port.direction === 'output')
    .map((port) => ({ portKey: port.portKey, label: port.label }));
}

function sandboxExecutionConfig(node: WorkflowNodeInspectorProps['node']): Record<string, unknown> {
  return recordValue(node.config.sandbox);
}

function updateSandboxReference(
  node: WorkflowNodeInspectorProps['node'],
  sectionKey: 'template' | 'profile' | 'providerRoute',
  value: Record<string, unknown>
) {
  return updateSandboxExecutionField(node, sectionKey, value);
}

function updateSandboxExecutionField(
  node: WorkflowNodeInspectorProps['node'],
  key: string,
  value: unknown
) {
  const execution = { ...sandboxExecutionConfig(node) };
  if (value === undefined || value === '') {
    delete execution[key];
  } else {
    execution[key] = value;
  }
  return { config: { ...node.config, sandbox: execution } };
}

function nextPortKey(existing: string[], prefix: string): string {
  const values = new Set(existing);
  let sequence = 1;
  while (values.has(sequence === 1 ? prefix : `${prefix}-${sequence}`)) {
    sequence += 1;
  }
  return sequence === 1 ? prefix : `${prefix}-${sequence}`;
}
import { DurationField } from './DurationField';
