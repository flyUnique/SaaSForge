import { Alert, Button, Input, Select, Space, Switch, Typography } from 'antd';
import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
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
  // A name is editable. Remounting its row on each keystroke drops focus and nested drafts.
  const id = useId();
  const [keys, setKeys] = useState(
    () =>
      new Map(Object.keys(value).map((name, index) => [name, `${id}-${index}`]))
  );
  const nextKey = useRef(keys.size);
  const rowKey = (name: string) => keys.get(name) ?? `${id}-field-${name}`;
  const pending = useRef<string>();
  useLayoutEffect(() => {
    const target = pending.current;
    pending.current = undefined;
    if (!target) return;
    restoreOverlayFocus(() => {
      const row = document.getElementById(target);
      return (
        row?.querySelector<HTMLInputElement>('input:not(:disabled)') ?? row
      );
    });
  });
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
  function addInput(name: string) {
    const key = `${id}-${nextKey.current++}`;
    setKeys(new Map(keys).set(name, key));
    pending.current = key;
    onChange({
      ...value,
      [name]: { type: 'REFERENCE', from: 'STAGE_INPUT', pointer: '' }
    });
  }
  const validity =
    !missing.length &&
    !unknown.length &&
    Object.entries(value).every(
      ([name]) =>
        !invalid[rowKey(name)] &&
        (names.get(name) === undefined || names.get(name) === name)
    );
  useEffect(() => notify.current?.(validity), [validity]);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {Object.entries(value).map(([name, binding], index, fields) => {
        const key = rowKey(name);
        const draftName = names.get(name);
        const invalidName = draftName !== undefined && draftName !== name;
        return (
          <section
            key={key}
            id={key}
            style={{
              border: '1px solid var(--ant-color-border-secondary)',
              padding: 8
            }}
          >
            <Space wrap>
              {declared && draftName === undefined ? (
                <Typography.Text>
                  {name}
                  {schemaRequired(schema!).includes(name)
                    ? ' · 必填'
                    : ' · 可选'}
                </Typography.Text>
              ) : (
                <Input
                  aria-label={`${label} ${name} 名称`}
                  value={draftName ?? name}
                  aria-invalid={invalidName}
                  aria-describedby={invalidName ? key + '-error' : undefined}
                  disabled={disabled}
                  onChange={(event) => {
                    const next = event.target.value;
                    const valid =
                      /^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(next) &&
                      (!Object.prototype.hasOwnProperty.call(value, next) ||
                        next === name);
                    names.set(name, valid ? undefined : next);
                    if (!valid || next === name) return;
                    const updatedKeys = new Map(keys);
                    updatedKeys.delete(name);
                    setKeys(updatedKeys.set(next, key));
                    changeDraft(`${label} ${name}`, `${label} ${next}`);
                    onChange(
                      Object.fromEntries(
                        fields.map(([field, entry]) => [
                          field === name ? next : field,
                          entry
                        ])
                      )
                    );
                  }}
                />
              )}
              <Button
                disabled={disabled}
                onClick={() => {
                  const next = { ...value };
                  delete next[name];
                  const updatedKeys = new Map(keys);
                  updatedKeys.delete(name);
                  setKeys(updatedKeys);
                  const neighbour = fields[index + 1] ?? fields[index - 1];
                  pending.current =
                    declared &&
                    Object.prototype.hasOwnProperty.call(declared, name)
                      ? `${id}-add-${name}`
                      : neighbour
                        ? rowKey(neighbour[0])
                        : `${id}-add`;
                  names.set(name, undefined);
                  changeDraft(`${label} ${name}`);
                  setInvalid((current) => {
                    const next = { ...current };
                    delete next[key];
                    return next;
                  });
                  onChange(next);
                }}
              >
                删除输入 {name}
              </Button>
            </Space>
            {invalidName ? (
              <Alert
                id={key + '-error'}
                type="error"
                message={
                  !draftName ||
                  Object.prototype.hasOwnProperty.call(value, draftName)
                    ? '输入名称不能为空或重复'
                    : '请输入 1 至 64 位英文字母、数字或下划线，不能以数字开头'
                }
              />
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
                  current[key] === !valid
                    ? current
                    : { ...current, [key]: !valid }
                )
              }
              onChange={(next) => onChange({ ...value, [name]: next })}
            />
          </section>
        );
      })}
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
              id={`${id}-add-${name}`}
              disabled={disabled}
              onClick={() => addInput(name)}
            >
              添加 {label} {name}
            </Button>
          ))
      ) : (
        <Button
          id={`${id}-add`}
          disabled={disabled}
          onClick={() => {
            let index = 1;
            while (
              Object.prototype.hasOwnProperty.call(value, `input_${index}`)
            )
              index++;
            addInput(`input_${index}`);
          }}
        >
          新增{label}
        </Button>
      )}
    </Space>
  );
}
export type FileParseEvalInput = FileParseFlowReference | FileParseFlowConstant;
