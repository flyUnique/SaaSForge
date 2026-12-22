import { Input, Select } from 'antd';
import { useEffect, useId, useState } from 'react';
import { JsonValueEditor } from '../../shared/ui/JsonEditor/JsonValueEditor';
import { useWorkflowFieldDraft } from './WorkflowFieldDraftContext';

export function WorkflowTypedValueField({ label, type, value, fieldPath, disabled, onChange }: {
  label: string; type: string; value: unknown; fieldPath: string; disabled?: boolean; onChange: (value: unknown) => void;
}) {
  const pending = useWorkflowFieldDraft(fieldPath);
  const id = useId();
  const serialized = value === undefined ? '' : String(value);
  const [raw, setRaw] = useState(pending.draft?.raw ?? serialized);
  useEffect(() => setRaw(pending.draft?.raw ?? serialized), [pending.draft?.raw, serialized]);
  if (type === 'OBJECT' || type === 'LIST') return <div data-workflow-field={fieldPath}>
    <JsonValueEditor label={label} kind={type === 'OBJECT' ? 'object' : 'array'} value={value} disabled={disabled}
      draft={pending.draft?.jsonDraft} onChange={onChange}
      onDraftChange={(jsonDraft, error) => pending.setDraft(jsonDraft ? { raw: '', jsonDraft, error: error ?? '请完成固定值输入' } : undefined)} />
  </div>;
  return <div className="workflow-inspector-field" data-workflow-field={fieldPath}>
    <span className="workflow-inspector-field__label">{label}</span>
    {type === 'BOOLEAN' ? <Select id={id} aria-label={label} disabled={disabled} value={String(value ?? false)} style={{ width: '100%' }}
      placeholder="请选择布尔值" notFoundContent="暂无可选项" options={[{ value: 'true', label: '是 / true' }, { value: 'false', label: '否 / false' }]} onChange={next => onChange(next === 'true')} /> : <Input id={id} aria-label={label} disabled={disabled} value={raw} inputMode={type === 'NUMBER' ? 'decimal' : 'text'}
      aria-invalid={Boolean(pending.draft)} onChange={event => {
        const text = event.target.value; setRaw(text);
        if (type === 'NUMBER' && (!text.trim() || !Number.isFinite(Number(text)))) {
          pending.setDraft({ raw: text, error: `${label}必须是有限数字` }); return;
        }
        pending.setDraft(undefined); onChange(type === 'NUMBER' ? Number(text) : text);
      }} />}
    {pending.draft?.error ? <small role="alert">{pending.draft.error}</small> : null}
  </div>;
}

export function defaultWorkflowValue(type: string): unknown {
  return ({ STRING: '', NUMBER: 0, BOOLEAN: false, OBJECT: {}, LIST: [] } as Record<string, unknown>)[type];
}
