import { Alert, Button, Input, Select, Space, Switch, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  JsonValueEditor,
  type JsonSourceValueEditorProps
} from './JsonValueEditor';
import { jsonEntryToSource, sourceEditorEntry } from './jsonSourceEditorModel';
import type { JsonEntry } from './jsonObjectEditorModel';
import {
  emptySchemaEntry,
  jsonEntriesEqual,
  schemaLiteralEntries,
  schemaEntryErrors,
  schemaObject,
  schemaProperties,
  schemaRequired,
  schemaType,
  schemaVariants,
  type JsonSchema
} from './jsonSchemaEditorModel';

type Props = Omit<JsonSourceValueEditorProps, 'mode'> & { schema: JsonSchema };
/** Schema-guided controls use the same source tokens and caller-owned incomplete drafts as the JSON editor. */
export function JsonSchemaValueEditor({
  schema,
  label,
  value,
  draft,
  disabled,
  layout,
  onChange,
  onDraftChange,
  onValidityChange
}: Props) {
  const draftKey = JSON.stringify(draft);
  const incoming = useMemo(
    () =>
      draftKey ? (JSON.parse(draftKey) as JsonEntry) : sourceEditorEntry(value),
    [value, draftKey]
  );
  const [entry, setEntry] = useState(incoming);
  useEffect(() => setEntry(incoming), [incoming]);
  const errors = schemaEntryErrors(schema, entry);
  const valid = !errors.length,
    notify = useRef(onValidityChange);
  notify.current = onValidityChange;
  useEffect(() => notify.current?.(valid), [valid]);
  function update(next: JsonEntry) {
    if (disabled) return;
    setEntry(next);
    try {
      const source = jsonEntryToSource(next);
      onChange(source);
      onDraftChange?.(undefined);
    } catch {
      onDraftChange?.(next);
    }
  }
  return (
    <section aria-label={`${label} Schema 表单`}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <SchemaEntry
          key={JSON.stringify(schema)}
          schema={schema}
          entry={entry}
          label={label}
          disabled={disabled}
          layout={layout}
          onChange={update}
        />
        {errors.length ? (
          <Alert type="error" message={errors.join('；')} />
        ) : null}
        <Typography.Text type="secondary">
          基础格式在此校验；完整约束与来源类型请执行服务端编译预览。
        </Typography.Text>
      </Space>
    </section>
  );
}
type EntryProps = {
  schema: JsonSchema;
  entry: JsonEntry;
  label: string;
  disabled?: boolean;
  layout?: JsonSourceValueEditorProps['layout'];
  onChange: (entry: JsonEntry) => void;
};
function SchemaEntry(props: EntryProps) {
  const { schema, entry, label, disabled, layout, onChange } = props;
  const variants = schemaVariants(schema);
  const matching = variants.findIndex(
    (variant) => !schemaEntryErrors(variant, entry).length
  );
  const [choice, setChoice] = useState(matching < 0 ? 0 : matching);
  const nullable = Array.isArray(schema.type) && schema.type.includes('null');
  if (nullable && entry.type === 'NULL')
    return (
      <Space wrap>
        <Typography.Text>{label}: null</Typography.Text>
        <Button
          disabled={disabled}
          onClick={() => onChange(emptySchemaEntry(schema, entry.key))}
        >
          填写 {label}
        </Button>
      </Space>
    );
  if (variants.length)
    return (
      <Space direction="vertical" style={{ width: '100%' }}>
        <Select
          aria-label={`${label} 结构`}
          style={{ width: '100%' }}
          disabled={disabled}
          value={choice}
          options={variants.map((variant, index) => ({
            value: index,
            label:
              typeof variant.title === 'string'
                ? variant.title
                : `结构 ${index + 1} · ${Object.keys(schemaProperties(variant)).join(', ')}`
          }))}
          onChange={setChoice}
        />
        <SchemaEntry {...props} schema={variants[choice] ?? variants[0]} />
        {nullable ? (
          <Button
            disabled={disabled}
            onClick={() => onChange({ key: entry.key, type: 'NULL' })}
          >
            设为 null {label}
          </Button>
        ) : null}
      </Space>
    );
  const expected = schemaType(schema, entry);
  const mismatch =
    expected &&
    entry.type !== (expected === 'integer' ? 'NUMBER' : expected.toUpperCase());
  if (mismatch)
    return (
      <Space direction="vertical">
        <Typography.Text>
          {label} 原值：{entrySource(entry, '未完成')}
        </Typography.Text>
        <Button
          disabled={disabled}
          onClick={() => onChange(emptySchemaEntry(schema, entry.key))}
        >
          按 Schema 重新填写 {label}
        </Button>
      </Space>
    );
  const scalar = () => {
    const options = Array.isArray(schema.enum)
      ? schemaLiteralEntries(schema, 'enum')
      : schema.const !== undefined
        ? schemaLiteralEntries(schema, 'const')
        : undefined;
    if (schema.const !== undefined && options)
      return (
        <Space direction="vertical" style={{ width: '100%' }}>
          <Typography.Text>
            当前值 {entrySource(entry, '未完成')} · 声明值{' '}
            {jsonEntryToSource(options[0])}
          </Typography.Text>
          {!jsonEntriesEqual(entry, options[0]) ? (
            <Button
              disabled={disabled}
              onClick={() => onChange({ ...options[0], key: entry.key })}
            >
              采用声明值 {label}
            </Button>
          ) : null}
        </Space>
      );
    if (options)
      return (
        <Select
          aria-label={label}
          style={{ width: '100%' }}
          disabled={disabled}
          value={entrySource(
            options.find((option) => jsonEntriesEqual(entry, option)) ?? entry,
            ''
          )}
          options={options.map((option) => ({
            value: jsonEntryToSource(option),
            label:
              option.type === 'STRING'
                ? option.value
                : jsonEntryToSource(option)
          }))}
          onChange={(source) =>
            onChange({ ...sourceEditorEntry(source), key: entry.key })
          }
        />
      );
    if (entry.type === 'BOOLEAN')
      return (
        <Switch
          aria-label={label}
          disabled={disabled}
          checked={entry.value === 'true'}
          onChange={(value) => onChange({ ...entry, value: String(value) })}
        />
      );
    if (entry.type === 'NULL') return <Typography.Text>null</Typography.Text>;
    return (
      <Input
        aria-label={label}
        disabled={disabled}
        value={entry.value ?? ''}
        inputMode={entry.type === 'NUMBER' ? 'decimal' : undefined}
        onChange={(event) => onChange({ ...entry, value: event.target.value })}
      />
    );
  };
  const body = () => {
    if (Array.isArray(schema.enum) || schema.const !== undefined)
      return scalar();
    if (entry.type === 'OBJECT' && schema.additionalProperties !== false)
      return (
        <JsonValueEditor
          mode="source"
          layout={layout}
          label={label}
          value={entrySource(entry, '{}')}
          draft={entry}
          disabled={disabled}
          onChange={(source) =>
            onChange({ ...sourceEditorEntry(source), key: entry.key })
          }
          onDraftChange={(draft) => {
            if (draft) onChange({ ...draft, key: entry.key });
          }}
        />
      );
    if (entry.type === 'OBJECT') {
      const children = entry.children ?? [],
        properties = schemaProperties(schema);
      return (
        <Space direction="vertical" style={{ width: '100%' }}>
          {Object.entries(properties).map(([key, childSchema]) => {
            const child = children.find((item) => item.key === key),
              childLabel = `${label}.${key}`,
              required = schemaRequired(schema).includes(key);
            return (
              <section
                key={key}
                style={{
                  paddingLeft: 12,
                  borderLeft: '1px solid var(--ant-color-border-secondary)'
                }}
              >
                <Typography.Text>
                  {typeof childSchema.title === 'string'
                    ? childSchema.title
                    : key}
                  {required ? ' · 必填' : ' · 可选'}
                </Typography.Text>
                {child ? (
                  <>
                    <SchemaEntry
                      layout={layout}
                      schema={childSchema}
                      entry={child}
                      label={childLabel}
                      disabled={disabled}
                      onChange={(next) =>
                        onChange({
                          ...entry,
                          children: children.map((item) =>
                            item.key === key ? next : item
                          )
                        })
                      }
                    />
                    {!required ? (
                      <Button
                        disabled={disabled}
                        onClick={() =>
                          onChange({
                            ...entry,
                            children: children.filter(
                              (item) => item.key !== key
                            )
                          })
                        }
                      >
                        移除 {childLabel}
                      </Button>
                    ) : null}
                  </>
                ) : (
                  <Button
                    disabled={disabled}
                    onClick={() =>
                      onChange({
                        ...entry,
                        children: [
                          ...children,
                          emptySchemaEntry(childSchema, key)
                        ]
                      })
                    }
                  >
                    添加 {childLabel}
                  </Button>
                )}
              </section>
            );
          })}
          {children
            .filter(
              (child) =>
                !Object.prototype.hasOwnProperty.call(
                  properties,
                  child.key ?? ''
                )
            )
            .map((child, index) => (
              <Space key={index} wrap>
                <Typography.Text>
                  未声明字段 {child.key}: {entrySource(child, '未完成')}
                </Typography.Text>
                <Button
                  disabled={disabled}
                  onClick={() =>
                    onChange({
                      ...entry,
                      children: children.filter((item) => item !== child)
                    })
                  }
                >
                  移除 {label}.{child.key}
                </Button>
              </Space>
            ))}
        </Space>
      );
    }
    if (entry.type === 'ARRAY') {
      const children = entry.children ?? [];
      return (
        <Space direction="vertical" style={{ width: '100%' }}>
          {children.map((child, index) => (
            <section key={index}>
              <SchemaEntry
                layout={layout}
                schema={schemaObject(schema.items)}
                entry={child}
                label={`${label}[${index}]`}
                disabled={disabled}
                onChange={(next) =>
                  onChange({
                    ...entry,
                    children: children.map((item, at) =>
                      at === index ? next : item
                    )
                  })
                }
              />
              <Button
                disabled={disabled}
                onClick={() =>
                  onChange({
                    ...entry,
                    children: children.filter((_, at) => at !== index)
                  })
                }
              >
                移除 {label}[{index}]
              </Button>
            </section>
          ))}
          <Button
            disabled={
              disabled ||
              (typeof schema.maxItems === 'number' &&
                children.length >= schema.maxItems)
            }
            onClick={() =>
              onChange({
                ...entry,
                children: [
                  ...children,
                  emptySchemaEntry(schemaObject(schema.items))
                ]
              })
            }
          >
            添加 {label} 项
          </Button>
        </Space>
      );
    }
    return scalar();
  };
  return (
    <Space direction="vertical" size={4} style={{ width: '100%' }}>
      <Typography.Text>
        {label} · {expected ?? 'JSON'}
        {typeof schema.description === 'string'
          ? ` · ${schema.description}`
          : ''}
      </Typography.Text>
      {body()}
      {nullable ? (
        <Button
          disabled={disabled}
          onClick={() => onChange({ key: entry.key, type: 'NULL' })}
        >
          设为 null {label}
        </Button>
      ) : null}
    </Space>
  );
}

function entrySource(entry: JsonEntry, fallback: string) {
  try {
    return jsonEntryToSource(entry);
  } catch {
    return fallback;
  }
}
