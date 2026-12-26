import { useState } from 'react';
import { Radio, Space } from 'antd';
import { JsonSchemaValueEditor } from '../../../shared/ui/JsonEditor/JsonSchemaValueEditor';
import { JsonValueEditor } from '../../../shared/ui/JsonEditor/JsonValueEditor';
import { hasSourceDraft } from '../../../shared/ui/JsonEditor/jsonSourceEditorModel';
import type { JsonEntry } from '../../../shared/ui/JsonEditor/jsonObjectEditorModel';

type Props = {
  label: string;
  schema?: Record<string, unknown>;
  value: string;
  disabled?: boolean;
  onChange: (value: string) => void;
  onValidityChange: (valid: boolean) => void;
  onDirty: () => void;
};

export function ToolDebugSourceEditor({ label, schema, value, disabled, onChange, onValidityChange, onDirty }: Props) {
  const [mode, setMode] = useState('json');
  const [draft, setDraft] = useState<JsonEntry>();
  const invalidSource = hasSourceDraft(draft);
  const props = {
    label, value, disabled, draft, layout: 'stacked' as const,
    onChange: (next: string) => { onDirty(); onChange(next); },
    onDraftChange: (next: JsonEntry | undefined, error?: string) => {
      onDirty();
      setDraft(next);
      if (error) onValidityChange(false);
    },
    onValidityChange
  };
  return <Space direction="vertical" style={{ width: '100%', minWidth: 0 }}>
    {schema && <Radio.Group
      aria-label={`${label}编辑方式`}
      value={mode}
      disabled={disabled || invalidSource}
      onChange={event => setMode(event.target.value)}
      options={[
        { label: '结构化 JSON', value: 'json' },
        { label: 'Schema 表单', value: 'schema' }
      ]}
    />}
    {mode === 'schema' && schema
      ? <JsonSchemaValueEditor schema={schema} {...props} />
      : <JsonValueEditor mode="source" {...props} />}
  </Space>;
}
