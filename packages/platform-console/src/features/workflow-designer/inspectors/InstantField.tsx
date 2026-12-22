import { DatePicker } from 'antd';
import dayjs from 'dayjs';
import { useEffect, useId, useState } from 'react';
import { useWorkflowFieldDraft } from '../WorkflowFieldDraftContext';
import type { WorkflowFieldDraft } from '../WorkflowParameterEditor';

/** Edit in the browser's named timezone, persist one unambiguous UTC instant. */
export function InstantField({ label, value, fieldPath, disabled, onChange }: {
  label: string; value: string; fieldPath: string; disabled?: boolean; onChange: (value: string) => void;
}) {
  const id = useId();
  const pending = useWorkflowFieldDraft(fieldPath);
  const parsed = dayjs(value);
  const [localDraft, setLocalDraft] = useState<WorkflowFieldDraft | undefined>(pending.draft);
  const unfinished = Boolean(localDraft);
  useEffect(() => setLocalDraft(pending.draft), [value, pending.draft]);
  return <div className="workflow-inspector-field" data-workflow-field={fieldPath}>
    <label className="workflow-inspector-field__label" htmlFor={id}>{label}</label>
    <DatePicker id={id} aria-label={label} showTime format="YYYY-MM-DD HH:mm:ss" style={{ width: '100%' }}
      preserveInvalidOnBlur placeholder={`请选择${label}`} value={localDraft?.raw !== '' && parsed.isValid() ? parsed : null} disabled={disabled}
      onBlur={event => {
        if (!(event.target instanceof HTMLInputElement) || event.target.id !== id) return;
        const raw = event.target.value;
        const entered = dayjs(raw);
        if (!raw || !entered.isValid() || entered.format('YYYY-MM-DD HH:mm:ss') !== raw) {
          const draft = { raw, error: `请选择完整的${label}` };
          setLocalDraft(draft); pending.setDraft(draft);
        }
      }}
      status={unfinished ? 'error' : undefined} onChange={date => {
        if (!date || !date.isValid()) {
          const draft = { raw: '', error: `请选择完整的${label}` };
          setLocalDraft(draft); pending.setDraft(draft); return;
        }
        setLocalDraft(undefined);
        pending.setDraft(undefined); onChange(date.toISOString());
      }} />
    <small>时区：{Intl.DateTimeFormat().resolvedOptions().timeZone}</small>
    {unfinished ? <small role="alert">{localDraft?.error ?? `请选择完整的${label}`}；原时间配置已保留。</small> : null}
    {localDraft?.raw ? <small>未完成输入：{localDraft.raw}</small> : null}
  </div>;
}
