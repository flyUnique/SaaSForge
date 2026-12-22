import { Input, Select } from 'antd';
import { useWorkflowFieldDraft } from '../WorkflowFieldDraftContext';
import { useEffect, useId, useState } from 'react';
import { workflowInspectorFieldPaths } from '../workflowDiagnosticFocus';
import { parseWorkflowDurationSeconds } from '../workflowDuration';

const units = [{ seconds: 1, label: '秒' }, { seconds: 60, label: '分钟' }, { seconds: 3600, label: '小时' }, { seconds: 86400, label: '天' }];

export function DurationField({ label, value, disabled, onChange, fieldPath }: {
  label: string;
  fieldPath?: string;
  value?: number;
  disabled?: boolean;
  onChange: (seconds: number | undefined) => void;
}) {
  const id = useId();
  const path = fieldPath ?? workflowInspectorFieldPaths[label] ?? label;
  const pending = useWorkflowFieldDraft(path);
  const [unit, setUnit] = useState(() => pending.draft?.durationUnit ?? [...units].reverse().find(item => value && value % item.seconds === 0)?.seconds ?? 60);
  const [draft, setDraft] = useState(pending.draft?.raw ?? (value === undefined ? '' : String(value / unit)));
  const [invalid, setInvalid] = useState(Boolean(pending.draft));
  useEffect(() => { setDraft(pending.draft?.raw ?? (value === undefined ? '' : String(value / unit))); setInvalid(Boolean(pending.draft)); }, [value, unit, pending.draft]);
  return <div className="workflow-inspector-field" data-workflow-field={path}>
    <label className="workflow-inspector-field__label" htmlFor={id}>{label}</label>
    <div className="workflow-inspector-duration">
      <Input id={id} aria-label={label} inputMode="decimal" placeholder="请输入等待时长" disabled={disabled} aria-invalid={invalid}
        value={draft} onChange={event => {
          const text = event.target.value;
          setDraft(text);
          const seconds = parseWorkflowDurationSeconds(text, unit);
          setInvalid(Boolean(text) && seconds === undefined);
          if (!text || seconds !== undefined) { pending.setDraft(undefined); onChange(seconds); }
          else pending.setDraft({ raw: text, durationUnit: unit, error: `${label}必须是可换算为整数秒的正数` });
        }} />
      <Select aria-label={`${label}单位`} value={unit} style={{ width: '100%' }} placeholder="单位"
        disabled={disabled || invalid} notFoundContent="暂无单位"
        options={units.map(item => ({ value: item.seconds, label: item.label }))} onChange={setUnit} />
    </div>
    {invalid ? <small role="alert" className="workflow-inspector-field__error">请输入可换算为整数秒的正数；原时长配置已保留。</small> : null}
  </div>;
}
