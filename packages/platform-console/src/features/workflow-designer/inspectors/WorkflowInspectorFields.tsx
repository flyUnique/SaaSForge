import { AutoComplete, Button, Checkbox, Input, Select } from 'antd';
import { jsonSubmissionError, parseJsonForSubmission } from '../../../shared/utils/jsonSource';
import { useWorkflowFieldDraft } from '../WorkflowFieldDraftContext';
import { useContext, useEffect, useId, useMemo, useState } from 'react';
import { CozeWorkflowFormSection, CozeWorkflowFormSections } from '../CozeWorkflowFormSection';
import { workflowInspectorFieldPaths } from '../workflowDiagnosticFocus';

import type {
  WorkflowDesignerNode,
  WorkflowDesignerPort
} from '../workflowDesignerModel';

type FieldProps<T> = {
  label: string;
  value: T;
  disabled?: boolean;
  description?: string;
  onChange: (value: T) => void;
  fieldPath?: string;
};

export type SelectOption = {
  disabled?: boolean;
  label: string;
  value: string;
};

export type DynamicPortEntry = {
  portKey: string;
  label: string;
};

export function InspectorSection({
  title,
  description,
  fieldPath,
  defaultExpand = true,
  children
}: {
  title: string;
  description?: string;
  fieldPath?: string;
  defaultExpand?: boolean;
  children: React.ReactNode;
}) {
  if (useContext(CozeWorkflowFormSections)) {
    return <CozeWorkflowFormSection title={title} description={description} fieldPath={fieldPath}
      defaultExpand={defaultExpand}>{children}</CozeWorkflowFormSection>;
  }
  return (
    <details className="workflow-inspector-section" data-workflow-field={fieldPath} open={defaultExpand}>
      <summary className="workflow-inspector-section__heading">
        <h4>{title}</h4>
      </summary>
      <div className="workflow-inspector-section__body">
        {description ? <small>{description}</small> : null}
        {children}
      </div>
    </details>
  );
}

export function TextField({
  label,
  value,
  disabled,
  description,
  onChange,
  placeholder,
  list
}: FieldProps<string> & { placeholder?: string; list?: string[] }) {
  const id = useId();
  const listId = list?.length ? `${id}-options` : undefined;
  return (
    <div className="workflow-inspector-field" data-workflow-field={workflowInspectorFieldPaths[label]}>
      <span className="workflow-inspector-field__label">{label}</span>
      {listId ? <AutoComplete id={id} aria-label={label} value={value} disabled={disabled}
        style={{ width: '100%' }} options={list?.map(option => ({ value: option }))}
        placeholder={placeholder ?? `请输入${label}`} onChange={onChange} /> : <Input
        id={id} aria-label={label} value={value} disabled={disabled}
        placeholder={placeholder ?? `请输入${label}`} onChange={event => onChange(event.target.value)} />}
      {description ? <small>{description}</small> : null}
    </div>
  );
}

export function TextAreaField({
  label,
  value,
  disabled,
  description,
  onChange,
  placeholder,
  rows = 3
}: FieldProps<string> & { placeholder?: string; rows?: number }) {
  const id = useId();
  return (
    <div className="workflow-inspector-field" data-workflow-field={workflowInspectorFieldPaths[label]}>
      <span className="workflow-inspector-field__label">{label}</span>
      <Input.TextArea
        id={id}
        aria-label={label}
        value={value}
        disabled={disabled}
        placeholder={placeholder}
        rows={rows}
        onChange={(event) => onChange(event.target.value)}
      />
      {description ? <small>{description}</small> : null}
    </div>
  );
}

export function PositiveIntegerField({ label, value, disabled, description, onChange, fieldPath }: FieldProps<number | undefined>) {
  const id = useId();
  const path = fieldPath ?? workflowInspectorFieldPaths[label] ?? label;
  const pending = useWorkflowFieldDraft(path);
  const [raw, setRaw] = useState(pending.draft?.raw ?? String(value ?? ''));
  useEffect(() => setRaw(pending.draft?.raw ?? String(value ?? '')), [value, pending.draft?.raw]);
  return <div className="workflow-inspector-field" data-workflow-field={path}>
    <span className="workflow-inspector-field__label">{label}</span>
    <Input id={id} aria-label={label} inputMode="numeric" value={raw} disabled={disabled} aria-invalid={Boolean(pending.draft)} onChange={event => {
      const text = event.target.value; setRaw(text);
      if (!text) { pending.setDraft(undefined); onChange(undefined); return; }
      const parsed = Number(text);
      if (!/^[0-9]+$/.test(text) || !Number.isSafeInteger(parsed) || parsed <= 0) {
        pending.setDraft({ raw: text, error: `${label}必须是正整数` }); return;
      }
      pending.setDraft(undefined); onChange(parsed);
    }} />
    {pending.draft?.error ? <small role="alert">{pending.draft.error}</small> : description ? <small>{description}</small> : null}
  </div>;
}

export function SelectField({
  label,
  value,
  options,
  disabled,
  description,
  onChange
}: FieldProps<string> & { options: SelectOption[] }) {
  const id = useId();
  return (
    <div className="workflow-inspector-field" data-workflow-field={workflowInspectorFieldPaths[label]}>
      <span className="workflow-inspector-field__label">{label}</span>
      <Select id={id} aria-label={label} value={value || undefined} disabled={disabled}
        style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder={`请选择${label}`}
        notFoundContent="暂无可选项" options={options} onChange={onChange} />
      {description ? <small>{description}</small> : null}
    </div>
  );
}

export function BooleanField({
  label,
  value,
  disabled,
  description,
  onChange
}: FieldProps<boolean>) {
  const id = useId();
  return (
    <div className="workflow-inspector-field" data-workflow-field={workflowInspectorFieldPaths[label]}>
      <Checkbox id={id} aria-label={label} checked={value} disabled={disabled}
        onChange={event => onChange(event.target.checked)}>{label}</Checkbox>
      {description ? <small>{description}</small> : null}
    </div>
  );
}

export function JsonObjectField({
  label, value, disabled, description, onChange, rows = 5, fieldPath
}: FieldProps<Record<string, unknown>> & { rows?: number }) {
  const path = fieldPath ?? workflowInspectorFieldPaths[label] ?? label;
  const pending = useWorkflowFieldDraft(path);
  const serialized = useMemo(() => JSON.stringify(value, null, 2), [value]);
  const [draft, setDraft] = useState(pending.draft?.raw ?? serialized);
  const [error, setError] = useState<string | undefined>(pending.draft?.error);
  const id = useId();
  useEffect(() => {
    setDraft(pending.draft?.raw ?? serialized);
    setError(pending.draft?.error);
  }, [serialized, pending.draft?.raw, pending.draft?.error]);

  function edit(raw: string) {
    setDraft(raw);
    try {
      const parsed = parseJsonForSubmission(raw);
      if (!isRecord(parsed)) throw new Error('请输入 JSON 对象');
      setError(undefined);
      pending.setDraft(undefined);
      onChange(parsed);
    } catch (error) {
      const message = jsonSubmissionError(error, '请输入格式正确的 JSON 对象');
      setError(message);
      pending.setDraft({ raw, error: message });
    }
  }
  return <div className="workflow-inspector-field" data-workflow-field={path}>
    <span className="workflow-inspector-field__label">{label}</span>
    <Input.TextArea id={id} aria-label={label} className="workflow-inspector-json" value={draft} disabled={disabled} rows={rows}
      spellCheck={false} aria-invalid={Boolean(error)} onChange={event => edit(event.target.value)} />
    {error ? <small role="alert" className="workflow-inspector-field__error">{error}</small> : null}
    {!error && description ? <small>{description}</small> : null}
  </div>;
}

export function JsonValueField({ label, value, disabled, onChange, fieldPath }: FieldProps<unknown>) {
  const path = fieldPath ?? label;
  const pending = useWorkflowFieldDraft(path);
  const serialized = value === undefined ? '' : JSON.stringify(value, null, 2);
  const [raw, setRaw] = useState(pending.draft?.raw ?? serialized);
  useEffect(() => setRaw(pending.draft?.raw ?? serialized), [serialized, pending.draft?.raw]);
  return <div className="workflow-inspector-field" data-workflow-field={path}>
    <span className="workflow-inspector-field__label">{label}</span>
    <Input.TextArea aria-label={label} value={raw} disabled={disabled} rows={4} spellCheck={false}
      aria-invalid={Boolean(pending.draft)} onChange={event => {
        const text = event.target.value;
        setRaw(text);
        try {
          if (new TextEncoder().encode(text).length > 2 * 1024 * 1024) throw new Error();
          const parsed = text.trim() ? parseJsonForSubmission(text) : undefined;
          pending.setDraft(undefined);
          onChange(parsed);
        } catch (error) {
          pending.setDraft({ raw: text, error: jsonSubmissionError(error, '请输入不超过 2 MiB 的有效 JSON') });
        }
      }} />
    {pending.draft?.error ? <small role="alert">{pending.draft.error}</small> : null}
  </div>;
}

export function DynamicPortList({
  label,
  entries,
  editable,
  addLabel,
  onAdd,
  onRename,
  onRemove
}: {
  label: string;
  entries: DynamicPortEntry[];
  editable: boolean;
  addLabel: string;
  onAdd: () => void;
  onRename: (portKey: string, label: string) => void;
  onRemove: (portKey: string) => void;
}) {
  return (
    <div className="workflow-inspector-field workflow-inspector-ports">
      <div className="workflow-inspector-ports__heading">
        <span className="workflow-inspector-field__label">{label}</span>
        <Button disabled={!editable} onClick={onAdd}>+ {addLabel}</Button>
      </div>
      {entries.map((entry) => (
        <div className="workflow-inspector-port" key={entry.portKey}>
          <span className="workflow-inspector-port__key">{entry.portKey}</span>
          <Input
            aria-label={`${entry.portKey} 名称`}
            value={entry.label}
            disabled={!editable}
            onChange={(event) => onRename(entry.portKey, event.target.value)}
          />
          <Button
            className="workflow-inspector-port__remove"
            aria-label={`删除分支 ${entry.label}`}
            disabled={!editable}
            onClick={() => onRemove(entry.portKey)}
          >
            删除
          </Button>
        </div>
      ))}
    </div>
  );
}

export function updateConfigField(
  node: WorkflowDesignerNode,
  key: string,
  value: unknown
): Partial<WorkflowDesignerNode> {
  const config = { ...node.config };
  if (value === undefined || value === '') {
    delete config[key];
  } else {
    config[key] = value;
  }
  return { config };
}

export function updateNestedConfigField(
  node: WorkflowDesignerNode,
  parentKey: string,
  key: string,
  value: unknown
): Partial<WorkflowDesignerNode> {
  const currentValue = node.config[parentKey];
  const current = isRecord(currentValue) ? currentValue : {};
  const nested = { ...current };
  if (value === undefined || value === '') {
    delete nested[key];
  } else {
    nested[key] = value;
  }
  return { config: { ...node.config, [parentKey]: nested } };
}

export function replaceDynamicOutputPorts(
  node: WorkflowDesignerNode,
  entries: DynamicPortEntry[],
  configPatch: Record<string, unknown>
): Partial<WorkflowDesignerNode> {
  const inputPorts = node.ports.filter((port) => port.direction === 'input');
  const ports: WorkflowDesignerPort[] = [
    ...inputPorts.map((port) => ({ ...port })),
    ...entries.map((entry) => ({ ...entry, direction: 'output' as const }))
  ];
  return {
    config: { ...node.config, ...configPatch },
    ports,
    extension: { ...node.extension, ports: ports.map((port) => ({ ...port })) }
  };
}

export function textValue(value: unknown): string {
  if (typeof value === 'string') {
    return value;
  }
  return typeof value === 'number' && Number.isFinite(value) ? String(value) : '';
}

export function numberValue(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0
    ? value
    : undefined;
}

export function booleanValue(value: unknown, defaultValue = false): boolean {
  return typeof value === 'boolean' ? value : defaultValue;
}

export function recordValue(value: unknown): Record<string, unknown> {
  return isRecord(value) ? value : {};
}

export function stringArrayValue(value: unknown): string[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.filter((item): item is string => typeof item === 'string' && Boolean(item.trim()));
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}
