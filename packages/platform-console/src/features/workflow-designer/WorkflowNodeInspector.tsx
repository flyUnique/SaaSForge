import { useEffect, useState } from 'react';
import { workflowDesignerReason } from './workflowDesignerReason';
import { WorkflowFieldDraftContext, useWorkflowFieldDraft } from './WorkflowFieldDraftContext';
import type { WorkflowNodeType } from '../../entities/workflow/types';
import { getWorkflowNodeDescriptor } from './workflowNodeRegistry';
import type { WorkflowNodeInspectorProps } from './workflowNodeInspectorModel';
import {
  InspectorSection,
  JsonObjectField,
  TextField
} from './inspectors/WorkflowInspectorFields';

import './WorkflowNodeInspector.css';

const TRUSTED_EXECUTION_FIELDS = new Set([
  'appId',
  'app_id',
  'sourceAppId',
  'source_app_id',
  'sourceAppCode',
  'source_app_code',
  'sourceAppName',
  'source_app_name',
  'sourceAppVersion',
  'source_app_version',
  'appCode',
  'app_code',
  'appName',
  'app_name',
  'appVersion',
  'app_version',
  'tenantId',
  'tenant_id',
  'principalType',
  'principal_type',
  'principalId',
  'principal_id',
  'principalDisplayName',
  'principal_display_name',
  'authenticationMethod',
  'authentication_method',
  'sessionId',
  'session_id',
  'tenantIds',
  'tenant_ids',
  'roleCodes',
  'role_codes',
  'permissionCodes',
  'permission_codes',
  'dataScopes',
  'data_scopes',
  'roleDigest',
  'role_digest',
  'permissionDigest',
  'permission_digest',
  'dataScopeDigest',
  'data_scope_digest',
  'orgContextDigest',
  'org_context_digest',
  'primaryOrgId',
  'primary_org_id',
  'orgIds',
  'org_ids',
  'positionIds',
  'position_ids',
  'tenantCode',
  'tenant_code',
  'tenantType',
  'tenant_type',
  'tenantName',
  'tenant_name',
  'tenantVersion',
  'tenant_version',
  'traceId',
  'trace_id'
]);
const OWNER_CODE_PATTERN = /^[A-Z][A-Z0-9_]{0,29}$/;
const OWNER_CODE_ERROR = '责任代码须以大写字母开头，仅含大写字母、数字或下划线，长度不超过 30';

export function WorkflowNodeInspector(props: WorkflowNodeInspectorProps & { nativeHeader?: boolean }) {
  const { node, editable, onChange, nativeHeader } = props;
  const descriptor = getWorkflowNodeDescriptor(node.nodeType);
  const TypeInspector = descriptor.Inspector;
  const advancedConfig = hideTrustedExecutionFields(node.nodeType, node.config);
  const emitChange = (patch: Partial<typeof node>) => onChange({
    ...patch,
    ...(patch.config ? { config: hideTrustedExecutionFields(node.nodeType, patch.config) } : {})
  });
  const inspectorProps = { ...props, onChange: emitChange };
  const basicInformation = (
    <InspectorSection title="基础信息" defaultExpand={!nativeHeader}>
      {!nativeHeader && <TextField
        label="节点名称"
        value={node.nodeName}
        disabled={!editable}
        onChange={(nodeName) => emitChange({ nodeName })}
      />}
      <WorkflowOwnerField
        value={node.ownerType}
        disabled={!editable}
        onChange={(ownerType) => emitChange({ ownerType })}
      />
    </InspectorSection>
  );

  return (
    <WorkflowFieldDraftContext.Provider key={node.nodeKey} value={{ drafts: props.fieldDrafts, onChange: props.onFieldDraftChange }}>
    <div className="workflow-node-inspector">
      {!nativeHeader && <header className="workflow-node-inspector__header">
        <span
          className="workflow-node-inspector__icon"
          style={{ color: descriptor.color, background: descriptor.tint }}
        >
          {descriptor.label.slice(0, 1)}
        </span>
        <div>
          <span>{descriptor.label}</span>
          <code>{node.nodeKey}</code>
        </div>
      </header>}
      {props.contract?.runtimeAvailable === false ? <p role="alert" className="workflow-data-editor__notice">{workflowDesignerReason(props.contract.runtimeUnavailableReason) ?? '当前节点暂不可执行，请检查配置或可用资源。'}</p> : null}

      {!nativeHeader ? basicInformation : null}
      <TypeInspector key={node.nodeKey} {...inspectorProps} />
      {nativeHeader ? basicInformation : null}

      <InspectorSection title="高级配置" defaultExpand={false}>
          <p>高级字段与组件配置使用相同的校验规则。未完成的输入会阻止保存。</p>
          {nativeHeader && <TextField
            label="节点名称"
            value={node.nodeName}
            disabled={!editable}
            onChange={(nodeName) => emitChange({ nodeName })}
          />}
          {node.nodeType !== 'HTTP' ? <JsonObjectField
            label="节点配置 JSON"
            value={advancedConfig}
            disabled={!editable}
            rows={8}
            onChange={(config) => emitChange({ config })}
          /> : null}
          <JsonObjectField
            label="动作结构 JSON"
            value={node.actionSchema}
            disabled={!editable}
            onChange={(actionSchema) => emitChange({ actionSchema })}
          />
          <JsonObjectField
            label="扩展数据 JSON"
            value={node.extension}
            disabled={!editable}
            onChange={(extension) => emitChange({ extension })}
          />
      </InspectorSection>
    </div>
    </WorkflowFieldDraftContext.Provider>
  );
}

function WorkflowOwnerField({ value, disabled, onChange }: {
  value: string;
  disabled: boolean;
  onChange: (value: string) => void;
}) {
  const pending = useWorkflowFieldDraft('ownerType');
  const [raw, setRaw] = useState(pending.draft?.raw ?? value);
  useEffect(() => setRaw(pending.draft?.raw ?? value), [value, pending.draft?.raw]);
  const error = OWNER_CODE_PATTERN.test(raw) ? undefined : OWNER_CODE_ERROR;
  return <>
    <TextField label="执行主体" value={raw} disabled={disabled}
      list={['PLATFORM', 'CUSTOMER', 'EXTERNAL']}
      description="责任代码由接入应用解释，可选择通用代码或输入应用定义的代码。"
      onChange={(code) => {
        setRaw(code);
        if (!OWNER_CODE_PATTERN.test(code)) {
          pending.setDraft({ raw: code, error: OWNER_CODE_ERROR });
          return;
        }
        pending.setDraft(undefined);
        onChange(code);
      }} />
    {error ? <p role="alert">{error}</p> : null}
  </>;
}

function hideTrustedExecutionFields(
  nodeType: WorkflowNodeType,
  config: Record<string, unknown>
): Record<string, unknown> {
  if (nodeType !== 'AGENT' && nodeType !== 'TOOL') {
    return config;
  }
  return Object.fromEntries(Object.entries(config).filter(([key]) => !TRUSTED_EXECUTION_FIELDS.has(key)));
}
