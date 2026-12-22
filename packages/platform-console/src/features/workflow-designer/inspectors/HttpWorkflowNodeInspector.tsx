import { Button } from 'antd';
import { HttpProfileSelect } from '../../http-profiles/HttpProfileSelect';
import { HTTP_PROFILE_REQUIREMENT, useHttpProfileAccess } from '../../http-profiles/useHttpProfileAccess';
import type { WorkflowNodeInspectorProps } from '../workflowNodeInspectorModel';
import {
  InspectorSection,
  JsonObjectField,
  JsonValueField,
  PositiveIntegerField,
  recordValue,
  SelectField,
  TextField,
  textValue
} from './WorkflowInspectorFields';

export const HTTP_METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];

export function HttpWorkflowNodeInspector({ node, editable, onChange, contract }: WorkflowNodeInspectorProps) {
  const { canSelectInWorkflow: canSelect } = useHttpProfileAccess();
  const http = recordValue(node.config.http);
  const profileId = textValue(http.profileId);
  const mappedPath = 'pathInput' in http;
  const mappedBody = 'bodyInput' in http;
  const get = http.method === 'GET';
  const disabled = !editable || !canSelect;
  const inputs = contract?.availableInputs.filter(input => input.available && input.referenceKey) ?? [];

  function patch(values: Record<string, unknown>) {
    const next = { ...http, ...values };
    Object.keys(next).forEach(key => { if (next[key] === undefined) delete next[key]; });
    onChange({ config: { http: next } });
  }

  return (
    <>
      <InspectorSection title="HTTP 请求" description="使用当前租户启用的 HTTP Profile。认证材料由 Profile 提供。">
        <div className="workflow-inspector-field" data-workflow-field="http.profileId">
          <span className="workflow-inspector-field__label">HTTP Profile</span>
          <HttpProfileSelect {...(canSelect && profileId ? { value: profileId } : {})} disabled={disabled}
            onChange={value => patch(value ? { profileId: value } : { profileId: undefined, headers: undefined })} />
          {!canSelect ? <small role="status">{HTTP_PROFILE_REQUIREMENT}</small> : null}
        </div>
        <SelectField label="请求方法" value={textValue(http.method) ?? ''} disabled={disabled}
          options={HTTP_METHODS.map(method => ({ value: method, label: method }))}
          onChange={method => patch(method === 'GET' ? { method, body: undefined, bodyInput: undefined } : { method })} />
        <SelectField label="路径来源" value={mappedPath ? 'input' : 'literal'} disabled={disabled}
          options={[{ value: 'literal', label: '固定相对路径' }, { value: 'input', label: '节点输入' }]}
          onChange={mode => patch(mode === 'input' ? { path: undefined, pathInput: '' } : { path: '/', pathInput: undefined })} />
        {mappedPath ? <TextField label="路径输入字段" value={textValue(http.pathInput) ?? ''} disabled={disabled}
          list={inputs.filter(input => input.type === 'STRING').map(input => input.referenceKey ?? input.path)}
          description="填写通过入边映射提供的节点输入字段名。"
          onChange={pathInput => patch({ pathInput })} />
          : <TextField label="相对路径" value={textValue(http.path) ?? ''} disabled={disabled}
            placeholder="/callbacks/run" onChange={path => patch({ path })} />}
        <PositiveIntegerField label="执行期限（秒）" fieldPath="http.timeoutSeconds"
          value={typeof http.timeoutSeconds === 'number' ? http.timeoutSeconds : undefined}
          disabled={disabled} description="1 至 300 秒，且受 Profile 的请求预算限制。"
          onChange={timeoutSeconds => patch({ timeoutSeconds })} />
      </InspectorSection>
      <InspectorSection title="请求内容">
        <JsonObjectField label="普通请求头" fieldPath="http.headers" value={recordValue(http.headers)}
          disabled={disabled || !profileId} description="选择 Profile 后填写其允许的普通 Header。"
          onChange={headers => patch({ headers })} />
        {get ? <small>GET 请求不发送请求体。{('body' in http || mappedBody) &&
          <Button size="small" disabled={disabled} onClick={() => patch({ body: undefined, bodyInput: undefined })}>移除请求体</Button>}</small> : <>
        <SelectField label="请求体来源" value={mappedBody ? 'input' : 'literal'} disabled={disabled}
          options={[{ value: 'literal', label: '固定 JSON（可留空）' }, { value: 'input', label: '节点输入' }]}
          onChange={mode => patch(mode === 'input' ? { body: undefined, bodyInput: '' } : { bodyInput: undefined })} />
        {mappedBody ? <TextField label="请求体输入字段" value={textValue(http.bodyInput) ?? ''} disabled={disabled}
          list={inputs.map(input => input.referenceKey ?? input.path)} onChange={bodyInput => patch({ bodyInput })} />
          : <JsonValueField label="JSON 请求体" fieldPath="http.body" value={http.body} disabled={disabled}
            onChange={body => patch({ body })} />}
        </>}
      </InspectorSection>
    </>
  );
}
