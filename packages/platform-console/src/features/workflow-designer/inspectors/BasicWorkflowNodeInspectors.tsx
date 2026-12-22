import { MinusOutlined, PlusOutlined } from '@ant-design/icons';
import { Button, Modal, Space, Typography } from 'antd';
import { useContext, useRef, useState } from 'react';
import { CozeWorkflowFormSections } from '../CozeWorkflowFormSection';
import { useWorkflowDraftActions } from '../WorkflowFieldDraftContext';
import { WorkflowFormPreview } from '../WorkflowFormPreview';
import { WorkflowFormSourcePicker } from '../WorkflowFormSourcePicker';
import { defaultWorkflowValue, WorkflowTypedValueField } from '../WorkflowTypedValueField';
import { WorkflowStartInputEditor } from '../WorkflowStartInputEditor';
import { resolveWorkflowFormSchemaSummary } from '../workflowFormSchemaSummary';
import type { WorkflowNodeInspectorProps } from '../workflowNodeInspectorModel';
import {
  BooleanField,
  InspectorSection,
  SelectField,
  recordValue,
  TextAreaField,
  TextField,
  textValue,
  updateConfigField
} from './WorkflowInspectorFields';

export function StartWorkflowNodeInspector({ node, editable, onChange }: WorkflowNodeInspectorProps) {
  return (
    <InspectorSection title="输入参数" description="声明流程启动时允许接收的输入字段。">
      <WorkflowStartInputEditor key={node.nodeKey} value={node.config.startInput} editable={editable} onChange={(value) => onChange(updateConfigField(node, 'startInput', value))} />
      <TextAreaField
        label="输入说明"
        value={textValue(node.config.inputDescription)}
        disabled={!editable}
        placeholder="例如：客户资料与申请编号"
        onChange={(value) => onChange(updateConfigField(node, 'inputDescription', value))}
      />
    </InspectorSection>
  );
}

export function EndWorkflowNodeInspector({ node, editable, contract, onChange }: WorkflowNodeInspectorProps) {
  const drafts = useWorkflowDraftActions();
  const nativeControls = useContext(CozeWorkflowFormSections);
  const end = recordValue(node.config.end);
  const mode = textValue(end.mode) || 'PASS_THROUGH';
  const fields = Array.isArray(end.fields) ? end.fields.map(recordValue) : [];
  const types = [{ value: 'STRING', label: '文本' }, { value: 'NUMBER', label: '数字' }, { value: 'BOOLEAN', label: '布尔值' }, { value: 'OBJECT', label: '对象' }, { value: 'LIST', label: '列表' }];
  function updateFields(next: Array<Record<string, unknown>>) { onChange(updateConfigField(node, 'end', { mode: 'CUSTOM', fields: next })); }
  function updateField(index: number, next: Record<string, unknown>) { updateFields(fields.map((field, i) => index === i ? next : field)); }
  return <InspectorSection title="输出参数" description="定义当前结束路径的实际输出。多个结束节点分别保留路径结果。">
    <SelectField label="输出方式" value={mode} disabled={!editable} options={[{ value: 'PASS_THROUGH', label: '返回全部节点输入' }, { value: 'CUSTOM', label: '自定义输出字段' }]} onChange={value => { drafts.clear('end'); onChange(updateConfigField(node, 'end', value === 'CUSTOM' ? { mode: value, fields: [] } : { mode: value })); }} />
    {mode === 'CUSTOM' ? <>
      {fields.map((field, index) => <fieldset key={index} disabled={!editable} className="workflow-end-field" data-workflow-field={`end.fields[${index}]`}>
        <legend>输出字段 {index + 1}</legend>
        <TextField disabled={!editable} label={`输出 ${index + 1} 名称`} value={textValue(field.name)} onChange={name => updateField(index, { ...field, name })} />
        <SelectField disabled={!editable} label={`输出 ${index + 1} 类型`} value={textValue(field.type)} options={types} onChange={type => {
          drafts.clear(`end.fields[${index}].value`);
          const next: Record<string, unknown> = { ...field, type }; delete next.elementType;
          updateField(index, { ...next, ...(type === 'LIST' ? { elementType: 'STRING' } : {}), ...(field.source === 'CONSTANT' ? { value: defaultWorkflowValue(type) } : {}) });
        }} />
        {field.type === 'LIST' ? <SelectField disabled={!editable} label={`输出 ${index + 1} 元素类型`} value={textValue(field.elementType)} options={types.filter(type => type.value !== 'LIST')} onChange={elementType => updateField(index, { ...field, elementType })} /> : null}
        <SelectField disabled={!editable} label={`输出 ${index + 1} 来源`} value={textValue(field.source)} options={[{ value: 'INPUT_FIELD', label: '引用节点输入' }, { value: 'CONSTANT', label: '固定值' }]} onChange={source => {
          drafts.clear(`end.fields[${index}].value`);
          const next: Record<string, unknown> = { ...field, source }; delete next.path; delete next.value;
          updateField(index, { ...next, ...(source === 'INPUT_FIELD' ? { path: '' } : { value: defaultWorkflowValue(textValue(field.type)) }) });
        }} />
        {field.source === 'INPUT_FIELD' ? <TextField disabled={!editable} label={`输出 ${index + 1} 输入字段`} value={textValue(field.path)} list={contract?.inputFields.filter(input => input.type === field.type).map(input => input.path)} placeholder="例如 amount" onChange={path => updateField(index, { ...field, path })} />
          : <>
            {field.nullable === true ? <BooleanField disabled={!editable} label={`输出 ${index + 1} 使用空值`} value={field.value === null} onChange={useNull => {
              drafts.clear(`end.fields[${index}].value`);
              updateField(index, { ...field, value: useNull ? null : defaultWorkflowValue(textValue(field.type)) });
            }} /> : null}
            {field.value !== null ? <WorkflowTypedValueField disabled={!editable} label={`输出 ${index + 1} 固定值`} fieldPath={`end.fields[${index}].value`} type={textValue(field.type)} value={field.value} onChange={value => updateField(index, { ...field, value })} /> : <small>输出空值 null</small>}
          </>}
        <div className="workflow-end-field__flags">
          <BooleanField disabled={!editable} label={`输出 ${index + 1} 允许空值`} value={field.nullable === true} onChange={nullable => updateField(index, { ...field, nullable, ...(field.source === 'CONSTANT' && !nullable && field.value === null ? { value: defaultWorkflowValue(textValue(field.type)) } : {}) })} />
          {!nativeControls || editable ? (
            <Button htmlType="button" disabled={!editable} type={nativeControls ? 'text' : 'default'}
              icon={nativeControls ? <MinusOutlined /> : undefined} aria-label={`移除输出 ${index + 1}`} title={`移除输出 ${index + 1}`}
              onClick={() => { drafts.removeArrayItem('end.fields', index); updateFields(fields.filter((_, i) => i !== index)); }}>
              {nativeControls ? null : `移除输出 ${index + 1}`}
            </Button>
          ) : null}
        </div>
      </fieldset>)}
      {!nativeControls || editable ? <Button htmlType="button" type={nativeControls ? 'text' : 'default'} className="workflow-end-field__add"
        icon={nativeControls ? <PlusOutlined aria-hidden="true" /> : undefined} disabled={!editable || fields.length >= 128}
        onClick={() => updateFields([...fields, { name: '', type: 'STRING', source: 'INPUT_FIELD', path: '' }])}>添加输出字段</Button> : null}
      {!fields.length ? <p role="alert">请添加至少一个输出字段。</p> : null}
    </> : null}
  </InspectorSection>;
}

export function FormWorkflowNodeInspector(props: WorkflowNodeInspectorProps) {
  return <FormNodeConfiguration key={props.node.nodeKey} {...props} />;
}

function FormNodeConfiguration({ node, editable, onChange }: WorkflowNodeInspectorProps) {
  const form = resolveWorkflowFormSchemaSummary(node.config);
  const [selecting, setSelecting] = useState(false);
  const [previewing, setPreviewing] = useState(false);
  const modalTrigger = useRef<HTMLElement>();
  const [advanced, setAdvanced] = useState(false);
  const actions = Array.isArray(node.actionSchema.actions) ? node.actionSchema.actions : [];

  function closeDialog(setOpen: (open: boolean) => void) {
    setOpen(false);
    const trigger = modalTrigger.current;
    trigger?.ownerDocument.defaultView?.requestAnimationFrame(() => trigger.focus({ preventScroll: true }));
  }

  return (
    <InspectorSection title="表单配置" description="选择表单并预览需要收集的资料。">
      <Space wrap>
        {editable ? <Button size="small" onClick={event => {
          modalTrigger.current = event.currentTarget;
          setSelecting(true);
        }}>选择已有表单</Button> : null}
        <Button size="small" disabled={!form} onClick={event => {
          modalTrigger.current = event.currentTarget;
          setPreviewing(true);
        }}>预览表单</Button>
      </Space>
      {form ? (
        <div className="workflow-inspector-form-summary">
          <div><strong>已配置表单</strong><span>版本 {form.schemaVersion} · {form.fields.length} 个字段</span></div>
          <ul>{form.fields.slice(0, 5).map(field => <li key={field.key}>
            <span>{field.label}</span><span>{field.required ? '必填' : '选填'}</span>
          </li>)}</ul>
          {form.fields.length > 5 ? <small>预览可查看全部 {form.fields.length} 个字段</small> : null}
        </div>
      ) : <Typography.Text type="secondary">{node.viewCode ? '此节点使用专用业务表单，未提供字段预览。' : '尚未选择表单'}</Typography.Text>}
      <div data-workflow-field="actionSchema.actions">
        <BooleanField label="允许保存草稿" value={actions.includes('SAVE_DRAFT')} disabled={!editable} onChange={enabled => onChange({ actionSchema: { actions: enabled ? [...new Set([...actions, 'SAVE_DRAFT'])] : actions.filter(action => action !== 'SAVE_DRAFT') } })} />
        <BooleanField label="允许提交表单" value={actions.includes('SUBMIT')} disabled={!editable} onChange={enabled => onChange({ actionSchema: { actions: enabled ? [...new Set([...actions, 'SUBMIT'])] : actions.filter(action => action !== 'SUBMIT') } })} />
        <small>实际按钮还会校验用户权限和业务表单处理器授权。</small>
        {!actions.includes('SUBMIT') ? <p role="alert">未启用提交，此节点将无法通过表单提交继续流程。</p> : null}
      </div>
      <Button type="link" size="small" className="workflow-form-advanced-toggle" aria-expanded={advanced} onClick={() => setAdvanced(value => !value)}>
        {advanced ? '收起组件配置' : '高级组件配置'}
      </Button>
      {advanced ? <TextField
        label="视图组件"
        value={node.viewCode}
        disabled={!editable}
        description="专用表单的组件标识由业务端注册；修改前请确认组件已接入。"
        onChange={(viewCode) => onChange({ viewCode })}
      /> : null}
      {selecting && editable ? <WorkflowFormSourcePicker container={modalTrigger.current?.ownerDocument.body} onClose={() => closeDialog(setSelecting)} onSelect={definition => {
        onChange({ viewCode: definition.viewCode, config: { ...node.config, form: definition.form } });
        closeDialog(setSelecting);
      }} /> : null}
      {previewing && form ? <Modal open centered title="表单字段预览" getContainer={modalTrigger.current?.ownerDocument.body} onCancel={() => closeDialog(setPreviewing)} styles={{ body: { maxHeight: '60vh', overflowY: 'auto' } }}
        footer={<Button onClick={() => closeDialog(setPreviewing)}>关闭预览</Button>}>
        <WorkflowFormPreview form={form} />
      </Modal> : null}
    </InspectorSection>
  );
}
