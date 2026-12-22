import { MinusOutlined, PlusOutlined } from '@ant-design/icons';
import { Button, Checkbox, Input, Select } from 'antd';
import { useState } from 'react';

import { startFieldPathError } from '../../shared/utils/workflowStartValidation';
import { useWorkflowFieldDraft } from './WorkflowFieldDraftContext';

type ScalarType = 'STRING' | 'NUMBER' | 'BOOLEAN';
type Field = { path: string; type: ScalarType | 'LIST'; required: boolean; nullable: boolean; elementType?: ScalarType };
type Declaration = { schemaVersion: 1; mode: 'EMPTY' | 'DECLARED'; fields: Field[] };
type WorkflowStartInputEditorProps = { value: unknown; editable: boolean; onChange: (value: Record<string, unknown>) => void };
const scalarTypes: ScalarType[] = ['STRING', 'NUMBER', 'BOOLEAN'];
const typeLabels = { STRING: '文本', NUMBER: '数字', BOOLEAN: '布尔值', LIST: '列表' };

export function WorkflowStartInputEditor(props: WorkflowStartInputEditorProps) {
  return <StartInputForm key={JSON.stringify(props.value)} {...props} />;
}

function StartInputForm({ value, editable, onChange }: WorkflowStartInputEditorProps) {
  const pending = useWorkflowFieldDraft('startInput');
  const initial = parseDeclaration(value);
  const restored = pending.draft ? parseDeclaration(JSON.parse(pending.draft.raw)) : undefined;
  const [mode, setMode] = useState<Declaration['mode'] | ''>(restored?.mode ?? initial?.mode ?? '');
  const [fields, setFields] = useState<Field[]>(restored?.fields ?? initial?.fields ?? []);
  const [applied, setApplied] = useState(false);
  const error = validateDeclaration(mode, fields);
  function edit(nextMode: Declaration['mode'] | '', nextFields: Field[]) {
    setMode(nextMode); setFields(nextFields); setApplied(false);
    pending.setDraft({ raw: JSON.stringify({ schemaVersion: 1, mode: nextMode, fields: nextFields }),
      error: validateDeclaration(nextMode, nextFields) ?? '启动输入声明尚未应用' });
  }
  function updateField(index: number, patch: Partial<Field>) {
    edit(mode, fields.map((field, current) => current === index ? { ...field, ...patch } : field));
  }
  if (value !== undefined && !initial) {
    return <div data-workflow-field="startInput">
      <p role="alert">当前输入声明结构无法使用字段编辑器解析，原始配置已保留。请通过高级配置修正后继续。</p>
      <details><summary>查看原始输入声明</summary><pre>{JSON.stringify(value, null, 2)}</pre></details>
    </div>;
  }
  return <div data-workflow-field="startInput" className="workflow-start-input-editor">
    <div className="workflow-inspector-field">
      <span className="workflow-inspector-field__label">启动输入模式</span>
      <Select aria-label="启动输入模式" disabled={!editable} value={mode || undefined} style={{ width: '100%' }}
        placeholder="请选择输入声明" notFoundContent="暂无可选项" options={[{ value: 'EMPTY', label: '无启动输入' }, { value: 'DECLARED', label: '声明输入字段' }]}
        onChange={next => edit(next, fields)} />
      <small>声明流程启动时允许接收的数据字段，由服务端验证。字段声明不会生成执行权限或数据引用。</small>
    </div>
    {mode === 'DECLARED' ? <div>
      {fields.length ? <div className="workflow-start-input-editor__columns" aria-hidden="true">
        <span>变量名</span><span>变量类型</span>
      </div> : null}
      {fields.map((field, index) => <fieldset key={index} className="workflow-start-input-editor__field" disabled={!editable}>
        <legend>输入字段 {index + 1}</legend>
        <div className="workflow-inspector-field" data-workflow-field={`startInput.fields[${index}].path`}>
          <span className="workflow-inspector-field__label">字段路径</span>
          <Input disabled={!editable} aria-label={`字段 ${index + 1} 路径`} placeholder="例如 customer.name" value={field.path} onChange={(event) => updateField(index, { path: event.target.value })} />
        </div>
        <div className="workflow-inspector-grid workflow-start-input-editor__types">
          <div className="workflow-inspector-field" data-workflow-field={`startInput.fields[${index}].type`}>
            <span className="workflow-inspector-field__label">字段类型</span>
            <Select aria-label={`字段 ${index + 1} 类型`} disabled={!editable} value={field.type} style={{ width: '100%' }}
              placeholder="请选择字段类型" notFoundContent="暂无可选项" options={[...scalarTypes, 'LIST' as const].map(type => ({ value: type, label: typeLabels[type] }))}
              onChange={type => updateField(index, { type, elementType: type === 'LIST' ? field.elementType ?? 'STRING' : undefined })} />
          </div>
          {field.type === 'LIST' ? <div className="workflow-inspector-field" data-workflow-field={`startInput.fields[${index}].elementType`}>
            <span className="workflow-inspector-field__label">列表元素类型</span>
            <Select aria-label={`字段 ${index + 1} 元素类型`} disabled={!editable} value={field.elementType ?? 'STRING'} style={{ width: '100%' }}
              placeholder="请选择元素类型" notFoundContent="暂无可选项" options={scalarTypes.map(type => ({ value: type, label: typeLabels[type] }))}
              onChange={elementType => updateField(index, { elementType })} />
          </div> : null}
        </div>
        <div className="workflow-start-input-editor__flags">
          <Checkbox disabled={!editable} aria-label={`字段 ${index + 1} 必填`} checked={field.required} onChange={(event) => updateField(index, { required: event.target.checked })}>必填</Checkbox>
          <Checkbox disabled={!editable} aria-label={`字段 ${index + 1} 允许空值`} checked={field.nullable} onChange={(event) => updateField(index, { nullable: event.target.checked })}>允许空值</Checkbox>
          {editable ? <Button type="text" icon={<MinusOutlined />} aria-label={`移除字段 ${index + 1}`} onClick={() => edit(mode, fields.filter((_, current) => current !== index))} /> : null}
        </div>
      </fieldset>)}
      {editable ? <Button type="text" icon={<PlusOutlined aria-hidden="true" />} disabled={fields.length >= 64} onClick={() => edit(mode, [...fields, { path: '', type: 'STRING', required: false, nullable: false }])}>添加输入字段</Button> : null}
    </div> : null}
    {mode === 'EMPTY' && fields.length > 0 ? <p>应用“无启动输入”后会移除已有字段声明；应用前可切回继续编辑。</p> : null}
    {error && mode ? <p role="alert">{error}</p> : null}
    {editable ? <Button disabled={!mode || Boolean(error)} onClick={() => { if (!editable || !mode || validateDeclaration(mode, fields)) return; pending.setDraft(undefined); onChange(declarationValue(mode, fields)); setApplied(true); }}>应用输入声明</Button> : null}
    {applied ? <p role="status">输入声明已应用到草稿</p> : null}
  </div>;
}

function parseDeclaration(value: unknown): Declaration | undefined {
  if (!isRecord(value) || !exactKeys(value, ['schemaVersion', 'mode', 'fields']) || value.schemaVersion !== 1 || (value.mode !== 'EMPTY' && value.mode !== 'DECLARED') || !Array.isArray(value.fields)) return undefined;
  const fields: Field[] = [];
  for (const entry of value.fields) {
    if (!isRecord(entry) || !exactKeys(entry, entry.type === 'LIST' ? ['path', 'type', 'required', 'nullable', 'elementType'] : ['path', 'type', 'required', 'nullable']) || typeof entry.path !== 'string' || typeof entry.required !== 'boolean' || typeof entry.nullable !== 'boolean') return undefined;
    if (entry.type === 'LIST') {
      if (!isScalar(entry.elementType)) return undefined;
      fields.push({ path: entry.path, type: 'LIST', required: entry.required, nullable: entry.nullable, elementType: entry.elementType });
    } else {
      if (!isScalar(entry.type)) return undefined;
      fields.push({ path: entry.path, type: entry.type, required: entry.required, nullable: entry.nullable });
    }
  }
  return { schemaVersion: 1, mode: value.mode, fields };
}

function validateDeclaration(mode: Declaration['mode'] | '', fields: Field[]): string | undefined {
  if (mode === 'EMPTY' || !mode) return undefined;
  if (fields.length === 0) return '请至少声明一个输入字段。';
  const issue = startFieldPathError(fields);
  if (issue) return issue;
  if (JSON.stringify(declarationValue(mode, fields)).length > 16384) return '输入声明超过 16 KB，请减少字段或缩短路径。';
  return undefined;
}

function declarationValue(mode: Declaration['mode'], fields: Field[]): Record<string, unknown> {
  return { schemaVersion: 1, mode, fields: mode === 'EMPTY' ? [] : fields.map((field) => ({ path: field.path, type: field.type, required: field.required, nullable: field.nullable, ...(field.type === 'LIST' ? { elementType: field.elementType ?? 'STRING' } : {}) })) };
}
function isRecord(value: unknown): value is Record<string, unknown> { return Boolean(value) && typeof value === 'object' && !Array.isArray(value); }
function exactKeys(value: Record<string, unknown>, keys: string[]) { return Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)); }
function isScalar(value: unknown): value is ScalarType { return typeof value === 'string' && scalarTypes.includes(value as ScalarType); }
