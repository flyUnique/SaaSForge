import { Alert, Button, Input, Select, Space, Switch, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type {
  FileParseFlowBinding,
  FileParseFlowConstant,
  FileParseFlowReference
} from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseExpressionProvider } from '../../../shared/api/fileParsingToolFlowApi';
import { FileParseFlowReferencePicker } from './FileParseFlowReferencePicker';
import { JsonSchemaValueEditor } from '../../../shared/ui/JsonEditor/JsonSchemaValueEditor';
import {
  schemaProperties,
  schemaRequired,
  type JsonSchema
} from '../../../shared/ui/JsonEditor/jsonSchemaEditorModel';
import { JsonValueEditor } from '../../../shared/ui/JsonEditor/JsonValueEditor';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { FileParseEvalEditor } from './FileParseEvalEditor';
import {
  useFlowJsonDraft,
  useFlowBindingDraftChange,
  useFlowTextDrafts
} from './fileParseFlowEditorDrafts';
import { defaultFlowCondition } from './fileParseToolFlowModel';
type Props = {
  label: string;
  title?: string;
  value: FileParseFlowBinding;
  onChange: (value: FileParseFlowBinding) => void;
  providers?: FileParseExpressionProvider[];
  disabled?: boolean;
  primitiveOnly?: boolean;
  schema?: JsonSchema;
  onValidityChange?: (valid: boolean) => void;
};
export function FileParseFlowBindingEditor(props: Props) {
  return <BindingEditor key={props.value.type} {...props} />;
}
function BindingEditor({
  label,
  title,
  value,
  onChange,
  providers = [],
  disabled,
  primitiveOnly,
  schema,
  onValidityChange
}: Props) {
  const [referenceValid, setReferenceValid] = useState(true),
    [contentValid, setContentValid] = useState(true);
  const notify = useRef(onValidityChange);
  notify.current = onValidityChange;
  const bindingValid = referenceValid && contentValid;
  useEffect(() => notify.current?.(bindingValid), [bindingValid]);
  const discardDraft = useFlowBindingDraftChange();
  const jsonDraft = useFlowJsonDraft(`${label}:value`),
    defaultDraft = useFlowJsonDraft(`${label}:default`);
  return (
    <Space
      className="file-parse-flow-binding"
      direction="vertical"
      size={10}
      style={{ width: '100%' }}
    >
      <Typography.Text className="file-parse-flow-field__label">
        {title ?? label}
      </Typography.Text>
      <Select
        aria-label={`${label} 绑定类型`}
        value={value.type}
        disabled={disabled}
        style={{ width: '100%' }}
        options={(primitiveOnly
          ? ['REFERENCE', 'CONSTANT']
          : ['REFERENCE', 'CONSTANT', 'EVAL']
        ).map((type) => ({
          value: type,
          label: { REFERENCE: '引用数据', CONSTANT: '固定值', EVAL: '表达式' }[
            type
          ]
        }))}
        onChange={(type) => {
          discardDraft(label);
          onChange(
            type === 'REFERENCE'
              ? { type, from: 'STAGE_INPUT', pointer: '' }
              : type === 'CONSTANT'
                ? { type, value: parseJsonSource('null') }
                : defaultFlowCondition()
          );
        }}
      />
      {value.type === 'EVAL' ? (
        <FileParseEvalEditor
          label={label}
          value={value}
          onChange={onChange}
          providers={providers}
          disabled={disabled}
          onValidityChange={setContentValid}
        />
      ) : value.type === 'CONSTANT' ? (
        schema ? (
          <JsonSchemaValueEditor
            layout="stacked"
            schema={schema}
            label={`${label} 常量`}
            {...jsonDraft}
            value={value.value.literal}
            onChange={(source) =>
              onChange({ ...value, value: parseJsonSource(source) })
            }
            disabled={disabled}
            onValidityChange={setContentValid}
          />
        ) : (
          <JsonValueEditor
            mode="source"
            layout="stacked"
            label={`${label} 常量`}
            {...jsonDraft}
            value={value.value.literal}
            onChange={(source) =>
              onChange({ ...value, value: parseJsonSource(source) })
            }
            disabled={disabled}
            onValidityChange={setContentValid}
          />
        )
      ) : (
        <Space direction="vertical" style={{ width: '100%' }}>
          <FileParseFlowReferencePicker
            label={label}
            value={value}
            disabled={disabled}
            onChange={onChange}
            onValidityChange={setReferenceValid}
          />
          <Space wrap>
            <Typography.Text>允许缺失（必须提供默认值）</Typography.Text>
            <Switch
              aria-label={`${label} 允许缺失`}
              checked={value.optional === true}
              disabled={disabled}
              onChange={(optional) => {
                setContentValid(true);
                defaultDraft.onDraftChange(undefined);
                const rest = { ...value };
                delete rest.default;
                delete rest.optional;
                onChange(
                  optional
                    ? {
                        ...rest,
                        optional: true,
                        default: parseJsonSource('null')
                      }
                    : rest
                );
              }}
            />
          </Space>
          {value.optional ? (
            <JsonValueEditor
              mode="source"
              layout="stacked"
              label={`${label} 默认值`}
              {...defaultDraft}
              value={value.default?.literal ?? 'null'}
              disabled={disabled}
              onChange={(source) =>
                onChange({ ...value, default: parseJsonSource(source) })
              }
              onValidityChange={setContentValid}
            />
          ) : null}
        </Space>
      )}
    </Space>
  );
}
export function FileParseNamedBindings({
  label,
  value,
  onChange,
  providers,
  disabled,
  primitiveOnly,
  schema,
  onValidityChange
}: {
  label: string;
  value: Record<string, FileParseFlowBinding>;
  onChange: (value: Record<string, FileParseFlowBinding>) => void;
  providers?: FileParseExpressionProvider[];
  disabled?: boolean;
  primitiveOnly?: boolean;
  schema?: JsonSchema;
  onValidityChange?: (valid: boolean) => void;
}) {
  const names = useFlowTextDrafts(label);
  const changeDraft = useFlowBindingDraftChange();
  const [invalid, setInvalid] = useState<Record<string, boolean>>({});
  const notify = useRef(onValidityChange);
  notify.current = onValidityChange;
  const declared = schema ? schemaProperties(schema) : undefined;
  const missing = schema
    ? schemaRequired(schema).filter(
        (name) => !Object.prototype.hasOwnProperty.call(value, name)
      )
    : [];
  const unknown = declared
    ? Object.keys(value).filter(
        (name) => !Object.prototype.hasOwnProperty.call(declared, name)
      )
    : [];
  const validity =
    !missing.length &&
    !unknown.length &&
    Object.entries(value).every(
      ([name]) =>
        !invalid[name] &&
        (names.get(name) === undefined || names.get(name) === name)
    );
  useEffect(() => notify.current?.(validity), [validity]);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {Object.entries(value).map(([name, binding]) => (
        <section
          key={name}
          style={{
            border: '1px solid var(--ant-color-border-secondary)',
            padding: 8
          }}
        >
          <Space wrap>
            {declared && names.get(name) === undefined ? (
              <Typography.Text>
                {name}
                {schemaRequired(schema!).includes(name) ? ' · 必填' : ' · 可选'}
              </Typography.Text>
            ) : (
              <Input
                aria-label={`${label} ${name} 名称`}
                value={names.get(name) ?? name}
                aria-invalid={
                  names.get(name) !== undefined && names.get(name) !== name
                }
                disabled={disabled}
                onChange={(event) => {
                  const next = event.target.value;
                  names.set(name, next);
                  const valid =
                    /^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(next) &&
                    (!Object.prototype.hasOwnProperty.call(value, next) ||
                      next === name);
                  setInvalid((current) => ({ ...current, [name]: !valid }));
                  if (valid) {
                    const updated = { ...value };
                    delete updated[name];
                    updated[next] = binding;
                    if (next !== name)
                      changeDraft(`${label} ${name}`, `${label} ${next}`);
                    names.set(name, undefined);
                    setInvalid((current) => {
                      const next = { ...current };
                      delete next[name];
                      return next;
                    });
                    onChange(updated);
                  }
                }}
              />
            )}
            <Button
              disabled={disabled}
              onClick={() => {
                const next = { ...value };
                delete next[name];
                names.set(name, undefined);
                changeDraft(`${label} ${name}`);
                setInvalid((current) => {
                  const next = { ...current };
                  delete next[name];
                  return next;
                });
                onChange(next);
              }}
            >
              删除输入 {name}
            </Button>
          </Space>
          {names.get(name) !== undefined && names.get(name) !== name ? (
            <Alert type="error" message="输入名称不能为空或重复" />
          ) : null}
          <FileParseFlowBindingEditor
            label={`${label} ${name}`}
            value={binding}
            providers={providers}
            disabled={disabled}
            primitiveOnly={primitiveOnly}
            schema={declared?.[name]}
            onValidityChange={(valid) =>
              setInvalid((current) =>
                current[name] === !valid
                  ? current
                  : { ...current, [name]: !valid }
              )
            }
            onChange={(next) => onChange({ ...value, [name]: next })}
          />
        </section>
      ))}
      {missing.length || unknown.length ? (
        <Alert
          type="error"
          message={[
            ...missing.map((name) => `缺少必填输入 ${name}`),
            ...unknown.map((name) => `未声明输入 ${name}，原值已保留`)
          ].join('；')}
        />
      ) : null}
      {declared ? (
        Object.keys(declared)
          .filter((name) => !Object.prototype.hasOwnProperty.call(value, name))
          .map((name) => (
            <Button
              key={name}
              disabled={disabled}
              onClick={() =>
                onChange({
                  ...value,
                  [name]: {
                    type: 'REFERENCE',
                    from: 'STAGE_INPUT',
                    pointer: ''
                  }
                })
              }
            >
              添加 {label} {name}
            </Button>
          ))
      ) : (
        <Button
          disabled={disabled}
          onClick={() => {
            let index = 1;
            while (
              Object.prototype.hasOwnProperty.call(value, `input_${index}`)
            )
              index++;
            onChange({
              ...value,
              [`input_${index}`]: {
                type: 'REFERENCE',
                from: 'STAGE_INPUT',
                pointer: ''
              }
            });
          }}
        >
          新增{label}
        </Button>
      )}
    </Space>
  );
}
export type FileParseEvalInput = FileParseFlowReference | FileParseFlowConstant;
