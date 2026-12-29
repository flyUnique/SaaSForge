import { Alert, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useContext, useEffect, useId, useRef } from 'react';
import { useFlowTextDrafts } from './fileParseFlowEditorDrafts';
import type { FileParseFlowReference } from '../../../entities/file-parsing/toolFlowTypes';
import { FlowBindingSchemaContext } from './fileParseFlowSchemaContext';
import {
  escapePointerToken,
  schemaAtPointer,
  schemaPointerChoices
} from './fileParseFlowSchemas';
import {
  schemaObject,
  schemaType
} from '../../../shared/ui/JsonEditor/jsonSchemaEditorModel';

type Props = {
  label: string;
  value: FileParseFlowReference;
  disabled?: boolean;
  onChange: (value: FileParseFlowReference) => void;
  onValidityChange: (valid: boolean) => void;
};
export function FileParseFlowReferencePicker({
  label,
  value,
  disabled,
  onChange,
  onValidityChange
}: Props) {
  const context = useContext(FlowBindingSchemaContext);
  const source =
    value.from === 'NODE_OUTPUT'
      ? context?.nodes.find((node) => node.id === value.node)
      : value.from === 'ITEM'
        ? value.loop
          ? context?.loops.find((loop) => loop.id === value.loop)
          : context?.loops.at(-1)
        : undefined;
  const schema =
    value.from === 'STAGE_INPUT' ? context?.stageInput : source?.schema;
  const validOwner =
    value.from === 'STAGE_INPUT' || !context || Boolean(source);
  const valid =
    validOwner &&
    (schema
      ? Boolean(schemaAtPointer(schema, value.pointer))
      : /^(?:\/(?:[^~]|~[01])*)*$/.test(value.pointer));
  const notify = useRef(onValidityChange);
  notify.current = onValidityChange;
  const positions = useFlowTextDrafts(`${label} 数组位置`);
  const errorId = useId();
  const choices = schema ? schemaPointerChoices(schema) : [];
  const tokens = value.pointer
    ? value.pointer
        .slice(1)
        .split('/')
        .map((token) => token.replace(/~1/g, '/').replace(/~0/g, '~'))
    : [];
  const choice = choices.find(
    (item) =>
      item.tokens.length === tokens.length &&
      item.tokens.every((token, index) =>
        token === null
          ? /^(0|[1-9][0-9]{0,4})$/.test(tokens[index])
          : token === tokens[index]
      )
  );
  const complete =
    valid &&
    !choice?.tokens.some(
      (token, index) =>
        token === null && positions.get(String(index)) !== undefined
    );
  useEffect(() => notify.current(complete), [complete]);
  function changeReference(next: FileParseFlowReference) {
    positions.clear();
    onChange(next);
  }
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Select
        aria-label={`${label} 引用来源`}
        value={value.from}
        disabled={disabled}
        style={{ width: '100%' }}
        options={[
          { value: 'STAGE_INPUT', label: '阶段输入 STAGE_INPUT' },
          {
            value: 'NODE_OUTPUT',
            label: '已完成节点 NODE_OUTPUT',
            disabled: Boolean(context && !context.nodes.length)
          },
          {
            value: 'ITEM',
            label: '祖先循环项 ITEM',
            disabled: Boolean(context && !context.loops.length)
          }
        ]}
        onChange={(from) => {
          const next = { ...value, from, pointer: '' };
          delete next.node;
          delete next.loop;
          if (from === 'NODE_OUTPUT') next.node = context?.nodes[0]?.id;
          changeReference(next);
        }}
      />
      {value.from === 'NODE_OUTPUT' ? (
        context ? (
          <Select
            aria-label={`${label} 来源节点`}
            value={value.node}
            disabled={disabled}
            showSearch
            optionFilterProp="label"
            style={{ width: '100%' }}
            options={context.nodes.map((node) => ({
              value: node.id,
              label: node.id
            }))}
            onChange={(node) =>
              changeReference({ ...value, node, pointer: '' })
            }
          />
        ) : (
          <Input
            aria-label={`${label} 来源节点`}
            value={value.node}
            disabled={disabled}
            onChange={(event) =>
              changeReference({ ...value, node: event.target.value })
            }
          />
        )
      ) : null}
      {value.from === 'ITEM' ? (
        context ? (
          <Select
            aria-label={`${label} 循环节点`}
            value={value.loop ?? ''}
            disabled={disabled}
            style={{ width: '100%' }}
            options={[
              { value: '', label: '当前祖先循环' },
              ...context.loops.map((loop) => ({
                value: loop.id,
                label: loop.id
              }))
            ]}
            onChange={(loop) => {
              const next = { ...value, pointer: '' };
              delete next.loop;
              if (loop) next.loop = loop;
              changeReference(next);
            }}
          />
        ) : (
          <Input
            aria-label={`${label} 循环节点`}
            value={value.loop ?? ''}
            disabled={disabled}
            onChange={(event) => {
              const next = { ...value };
              delete next.loop;
              if (event.target.value) next.loop = event.target.value;
              changeReference(next);
            }}
          />
        )
      ) : null}
      {schema ? (
        <>
          <Select
            aria-label={`${label} Schema 字段`}
            value={choice ? JSON.stringify(choice.tokens) : undefined}
            disabled={disabled}
            showSearch
            optionFilterProp="label"
            style={{ width: '100%' }}
            placeholder="选择声明的字段"
            options={choices.map((item) => ({
              value: JSON.stringify(item.tokens),
              label: `${item.pointer || '整体值'} · ${schemaType(item.schema) ?? 'JSON'}${item.optional ? ' · 可能缺失' : ''}${item.schema['x-flow-port'] ? ` · ${item.schema['x-flow-port']}` : ''}`
            }))}
            onChange={(key) => {
              const chosen = choices.find(
                (item) => JSON.stringify(item.tokens) === key
              );
              if (chosen)
                changeReference({
                  ...value,
                  pointer: chosen.tokens.length
                    ? '/' +
                      chosen.tokens
                        .map((token) =>
                          token === null ? '0' : escapePointerToken(token)
                        )
                        .join('/')
                    : ''
                });
            }}
          />
          {choice?.tokens.map((token, index) => {
            if (token !== null) return null;
            let arraySchema = schema;
            for (const prefix of tokens.slice(0, index))
              arraySchema =
                schemaType(arraySchema) === 'array'
                  ? schemaObject(arraySchema.items)
                  : schemaObject(schemaObject(arraySchema.properties)[prefix]);
            const maximum =
              typeof arraySchema.maxItems === 'number'
                ? Math.min(99999, arraySchema.maxItems - 1)
                : 99999;
            const key = String(index);
            const pending = positions.get(key);
            const error =
              pending === undefined ? undefined : `${errorId}-${key}`;
            return (
              <Space key={index} wrap>
                <Typography.Text>
                  数组位置 {index + 1}（从 0 开始）
                </Typography.Text>
                <InputNumber
                  aria-label={`${label} 数组位置 ${index + 1}`}
                  inputMode="numeric"
                  aria-valuemin={0}
                  aria-valuemax={maximum}
                  aria-invalid={pending !== undefined}
                  aria-describedby={error}
                  status={error ? 'error' : undefined}
                  disabled={disabled}
                  value={
                    pending === '' ? null : Number(pending ?? tokens[index])
                  }
                  onChange={(position) => {
                    if (
                      position === null ||
                      !Number.isInteger(position) ||
                      position < 0 ||
                      position > maximum
                    ) {
                      positions.set(
                        key,
                        position === null ? '' : String(position)
                      );
                      return;
                    }
                    if (pending !== undefined) positions.set(key, undefined);
                    onChange({
                      ...value,
                      pointer:
                        '/' +
                        tokens
                          .map((token, at) =>
                            escapePointerToken(
                              at === index ? String(position) : token
                            )
                          )
                          .join('/')
                    });
                  }}
                />
                {error ? (
                  <Typography.Text id={error} role="alert" type="danger">
                    请输入 0 至 {maximum} 的整数
                  </Typography.Text>
                ) : null}
              </Space>
            );
          })}
          <Typography.Text type="secondary">
            JSON Pointer: {value.pointer || '整体值'}
          </Typography.Text>
        </>
      ) : (
        <>
          <Typography.Text type="secondary">
            此来源 Schema 尚不可用，保留当前引用；字段路径由服务端编译校验。
          </Typography.Text>
          <Input
            aria-label={`${label} JSON Pointer`}
            value={value.pointer}
            disabled={disabled}
            placeholder="/field"
            onChange={(event) =>
              changeReference({ ...value, pointer: event.target.value })
            }
          />
        </>
      )}
      {!valid ? (
        <Alert
          type="error"
          message="引用不可见或路径不在声明 Schema 内；原值已保留，请重新选择。"
        />
      ) : null}
    </Space>
  );
}
