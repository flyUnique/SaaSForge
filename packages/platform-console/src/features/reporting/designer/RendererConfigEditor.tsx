import { Alert, Button, Input, InputNumber, Select, Space, Switch, Typography } from 'antd';
import { forwardRef, useImperativeHandle, useMemo, useRef } from 'react';

import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { parseJsonNumberInput } from '../../../shared/utils/jsonNumber';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../../shared/ui/JsonEditor/JsonObjectEditor';
import {
  deleteRendererConfigValue,
  rendererConfigEditorMode,
  setRendererConfigValue,
  validateRendererConfig,
  type RendererConfigIssue
} from './rendererConfigSchemaModel';

export type RendererConfigEditorHandle = {
  validate: () => boolean;
};

type RendererConfigEditorProps = {
  schema: Record<string, unknown>;
  value: Record<string, unknown> | null;
  onChange: (value: Record<string, unknown>) => void;
  disabled?: boolean;
  onEdit?: () => void;
};

export const RendererConfigEditor = forwardRef<RendererConfigEditorHandle, RendererConfigEditorProps>(function RendererConfigEditor({ schema, value, onChange, disabled = false, onEdit }, ref) {
  const jsonEditorRef = useRef<JsonObjectEditorHandle>(null);
  const config = useMemo(() => value ?? {}, [value]);
  const mode = rendererConfigEditorMode(schema);

  const fields = useRef<HTMLDivElement>(null);
  const issues = useMemo(() => validateRendererConfig(schema, config), [schema, config]);

  useImperativeHandle(ref, () => ({
    validate: () => {
      if (mode === 'JSON') jsonEditorRef.current?.validate();
      if (!issues.length) return true;
      const container = fields.current;
      const target = container?.querySelector<HTMLElement>('[aria-invalid="true"]') ?? container;
      target?.focus({ preventScroll: true });
      target?.scrollIntoView?.({ block: 'nearest' });
      return false;
    }
  }), [issues, mode]);

  if (mode === 'JSON') {
    return <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Typography.Text type="secondary">此字段使用高级配置</Typography.Text>
      <JsonObjectEditor
        ref={jsonEditorRef}
        value={config}
        onChange={onChange}
        onEdit={onEdit}
        addButtonLabel="新增 Renderer 配置"
        emptyText="暂无 Renderer 配置"
        ariaLabelPrefix="Renderer 配置"
        disabled={disabled}
      />
    </Space>;
  }

  return <div ref={fields} tabIndex={-1}><Space direction="vertical" size={8} style={{ width: '100%' }}>
    <StructuredObjectFields
      schema={schema}
      value={config}
      path=""
      issues={issues}
      disabled={disabled}
      onChange={onChange}
    />
    {issues.filter((issue) => !hasSchemaPath(schema, issue.path)).map((issue) => <Issue key={`${issue.path}:${issue.message}`} issue={issue} />)}
  </Space></div>;
});

function StructuredObjectFields({
  schema,
  value,
  path,
  issues,
  disabled,
  onChange
}: {
  schema: Record<string, unknown>;
  value: Record<string, unknown>;
  path: string;
  issues: RendererConfigIssue[];
  disabled: boolean;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const properties = isRecord(schema.properties) ? schema.properties : {};
  const requiredFields = new Set(Array.isArray(schema.required)
    ? schema.required.filter((field): field is string => typeof field === 'string')
    : []);
  return <>{Object.entries(properties).map(([field, propertySchema]) => {
    if (!isRecord(propertySchema)) return null;
    const fieldPath = path === '' ? field : `${path}.${field}`;
    const fieldIssues = issues.filter((issue) => issue.path === fieldPath);
    const fieldValue = value[field];
    if (propertySchema.type === 'object') {
      return <Space key={fieldPath} direction="vertical" size={6} style={{ width: '100%' }}>
        <Typography.Text strong>{fieldPath}</Typography.Text>
        <StructuredObjectFields
          schema={propertySchema}
          value={isRecord(fieldValue) ? fieldValue : {}}
          path={fieldPath}
          issues={issues}
          disabled={disabled}
          onChange={(nested) => onChange(setRendererConfigValue(value, field, nested))}
        />
        {fieldIssues.map((issue) => <Issue key={`${issue.path}:${issue.message}`} issue={issue} />)}
      </Space>;
    }
    const optional = !requiredFields.has(field);
    const hasValue = Object.prototype.hasOwnProperty.call(value, field);
    return <Space key={fieldPath} direction="vertical" size={4} style={{ width: '100%' }}>
      <Typography.Text>{fieldPath}</Typography.Text>
      <Space.Compact style={{ width: '100%' }}>
        <FieldInput
          schema={propertySchema}
          path={fieldPath}
          value={fieldValue}
          disabled={disabled}
          onChange={(next) => onChange(setRendererConfigValue(value, field, next))}
          invalid={fieldIssues.length > 0}
          onClear={() => onChange(deleteRendererConfigValue(value, field))}
        />
        {optional && hasValue && <Button
          aria-label={`清除 Renderer 配置 ${fieldPath}`}
          disabled={disabled}
          onClick={(event) => {
            const controls = event.currentTarget.parentElement;
            restoreOverlayFocus(() => controls?.querySelector<HTMLElement>('input, [role="switch"]'));
            onChange(deleteRendererConfigValue(value, field));
          }}
        >清除</Button>}
      </Space.Compact>
      {fieldIssues.map((issue) => <Issue key={`${issue.path}:${issue.message}`} issue={issue} />)}
    </Space>;
  })}</>;
}

function FieldInput({
  schema,
  path,
  value,
  disabled,
  onChange,
  invalid,
  onClear
}: {
  schema: Record<string, unknown>;
  path: string;
  value: unknown;
  disabled: boolean;
  onChange: (value: unknown) => void;
  invalid: boolean;
  onClear: () => void;
}) {
  const field = { 'aria-label': `Renderer 配置 ${path}`, 'aria-invalid': invalid };
  const numberChange = (text: string) => {
    const next = parseJsonNumberInput(text);
    if (next === undefined) onClear();
    else onChange(next);
  };
  if (Array.isArray(schema.enum)) {
    return <Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择配置值" notFoundContent="暂无可用选项" {...field} value={value} disabled={disabled} options={schema.enum.map((option) => ({ value: option, label: String(option) }))} onChange={onChange} />;
  }
  switch (schema.type) {
    case 'boolean': return <Switch {...field} checked={value === true} disabled={disabled} onChange={onChange} />;
    case 'integer':
    case 'number': return <InputNumber {...field} stringMode changeOnBlur={false} inputMode="decimal"
      value={typeof value === 'number' || typeof value === 'string' ? String(value) : null}
      disabled={disabled} style={{ width: '100%' }} onInput={numberChange} onStep={numberChange} />;
    case 'null': return <Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择配置值" notFoundContent="暂无可用选项" {...field} value="null" disabled={disabled} options={[{ value: 'null', label: 'null' }]} onChange={() => onChange(null)} />;
    default: return <Input {...field} value={typeof value === 'string' ? value : ''} disabled={disabled} onChange={(event) => onChange(event.target.value)} />;
  }
}

function Issue({ issue }: { issue: RendererConfigIssue }) {
  return <Alert type="error" showIcon message={issue.path === '' ? issue.message : `${issue.path}: ${issue.message}`} />;
}

function hasSchemaPath(schema: Record<string, unknown>, path: string): boolean {
  if (path === '') return false;
  let current: Record<string, unknown> | undefined = schema;
  for (const segment of path.split('.')) {
    const properties: Record<string, unknown> | undefined = current === undefined || !isRecord(current.properties) ? undefined : current.properties;
    const next: unknown = properties?.[segment];
    if (!isRecord(next)) return false;
    current = next;
  }
  return true;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
