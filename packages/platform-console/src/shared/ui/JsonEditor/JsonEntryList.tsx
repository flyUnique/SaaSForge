import { useLayoutEffect, useRef } from 'react';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { Button, Col, Form, Input, Row, Select, Space, Typography } from 'antd';
import './JsonEntryList.css';

import {
  normalizeEntriesForType,
  normalizeEntryForType,
  type JsonEntry,
  type JsonEntryError,
  type JsonEntryType
} from './jsonObjectEditorModel';

type JsonListKind = 'object' | 'array';

type JsonEntryListProps = {
  error?: JsonEntryError;
  entries: JsonEntry[];
  onChange: (entries: JsonEntry[]) => void;
  kind: JsonListKind;
  addButtonLabel: string;
  emptyText: string;
  labelPrefix: string;
  depth: number;
  ariaLabelPrefix: string;
  scopeLabel?: string;
  arrayItemType?: JsonEntryType;
  onArrayItemTypeChange?: (type: JsonEntryType) => void;
  disabled?: boolean;
  individualArrayTypes?: boolean;
  fixedItems?: boolean;
  layout?: 'rows' | 'stacked';
};

const jsonTypeOptions: Array<{ value: JsonEntryType; label: string }> = [
  { value: 'STRING', label: '字符串' },
  { value: 'NUMBER', label: '数字' },
  { value: 'BOOLEAN', label: '布尔' },
  { value: 'OBJECT', label: '对象' },
  { value: 'ARRAY', label: '数组' },
  { value: 'NULL', label: '空值' }
];

const booleanValueOptions = [
  { value: 'true', label: 'true' },
  { value: 'false', label: 'false' }
];

export function JsonEntryList({
  entries,
  error,
  onChange,
  kind,
  addButtonLabel,
  emptyText,
  labelPrefix,
  depth,
  ariaLabelPrefix,
  scopeLabel,
  arrayItemType,
  onArrayItemTypeChange,
  disabled,
  individualArrayTypes = false,
  fixedItems = false,
  layout = 'rows'
}: JsonEntryListProps) {
  const resolvedArrayItemType = arrayItemType ?? 'STRING';
  const stacked = layout === 'stacked';
  const rows = useRef<Array<HTMLDivElement | null>>([]);
  const addButton = useRef<HTMLButtonElement>(null);
  const nextFocus = useRef<number | undefined>(undefined);

  useLayoutEffect(() => {
    const index = nextFocus.current;
    if (index === undefined) return;
    nextFocus.current = undefined;
    const row = rows.current[index];
    const field = row?.querySelector<HTMLElement>('input:not(:disabled):not([role="combobox"]):not([type="hidden"])')
      ?? row?.querySelector<HTMLElement>('input[role="combobox"]:not(:disabled),button:not(:disabled)');
    (field ?? addButton.current)?.focus();
  }, [entries.length]);

  function updateEntry(index: number, nextEntry: JsonEntry) {
    onChange(
      entries.map((entry, entryIndex) =>
        entryIndex === index ? nextEntry : entry
      )
    );
  }

  function removeEntry(index: number) {
    nextFocus.current = Math.min(index, entries.length - 2);
    onChange(entries.filter((_, entryIndex) => entryIndex !== index));
  }

  function addEntry() {
    nextFocus.current = entries.length;
    onChange([
      ...entries,
      normalizeEntryForType(
        {},
        kind === 'array' ? resolvedArrayItemType : 'STRING'
      )
    ]);
  }

  return (
    <Space
      className={stacked ? 'json-entry-list--stacked' : undefined}
      direction="vertical"
      size={stacked ? 12 : 8}
      style={{ width: '100%' }}
    >
      {entries.length === 0 && (
        <Typography.Text type="secondary">{emptyText}</Typography.Text>
      )}
      {kind === 'array' && !individualArrayTypes && (
        <Row style={{ gap: 8 }} align="top">
          {!stacked && (
            <Col flex="0 0 56px">
              <Form.Item
                label="元素"
                style={{ marginBottom: 0, minHeight: 32 }}
              >
                <Typography.Text type="secondary">类型</Typography.Text>
              </Form.Item>
            </Col>
          )}
          <Col flex={stacked ? '1 1 100%' : '0 0 132px'}>
            <Form.Item label="元素类型" style={{ marginBottom: 0 }}>
              <Select
                aria-label={`数组元素类型 ${scopeLabel}`}
                options={jsonTypeOptions}
                value={resolvedArrayItemType}
                disabled={disabled}
                onChange={onArrayItemTypeChange}
              />
            </Form.Item>
          </Col>
        </Row>
      )}
      {entries.map((entry, index) => {
        const rowLabel = `${labelPrefix}${index + 1}`;
        const type =
          kind === 'array' && !individualArrayTypes
            ? resolvedArrayItemType
            : (entry.type ?? 'STRING');
        const childKind = childListKind(type);
        return (
          <div
            key={rowLabel}
            ref={(node) => { rows.current[index] = node; }}
            className={
              stacked && !fixedItems ? 'json-entry-list__card' : undefined
            }
            style={{
              borderLeft:
                stacked || depth === 0 ? undefined : '1px solid #d9d9d9',
              paddingLeft: stacked ? undefined : depth === 0 ? 0 : 12,
              width: '100%'
            }}
          >
            <Row style={{ gap: 8 }} align="top">
              {kind === 'object' ? (
                <Col flex={stacked ? '1 1 100%' : '1 1 180px'}>
                  <Form.Item
                    label={stacked ? '字段名' : index === 0 ? 'Key' : undefined}
                    style={{ marginBottom: 0 }}
                  >
                    <Input
                      aria-label={`${ariaLabelPrefix}键 ${rowLabel}`}
                      aria-invalid={error?.row === rowLabel && error.field === 'key' || undefined}
                      placeholder="key"
                      value={entry.key ?? ''}
                      disabled={disabled}
                      onChange={(event) =>
                        updateEntry(index, {
                          ...entry,
                          key: event.target.value
                        })
                      }
                    />
                  </Form.Item>
                </Col>
              ) : !(stacked && fixedItems) ? (
                <Col flex="0 0 56px">
                  <Form.Item
                    label={undefined}
                    style={{ marginBottom: 0, minHeight: 32 }}
                  >
                    <Typography.Text type="secondary">
                      #{index + 1}
                    </Typography.Text>
                  </Form.Item>
                </Col>
              ) : null}
              <Col flex={stacked ? '1 1 100%' : '0 0 132px'}>
                {kind === 'object' || individualArrayTypes ? (
                  <Form.Item
                    label={
                      stacked ? '数据类型' : index === 0 ? '类型' : undefined
                    }
                    style={{ marginBottom: 0 }}
                  >
                    <Select
                      aria-label={`${ariaLabelPrefix}类型 ${rowLabel}`}
                      aria-invalid={type === 'NULL' && error?.row === rowLabel && error.field === 'value' || undefined}
                      options={jsonTypeOptions}
                      value={type}
                      disabled={disabled}
                      onChange={(nextType) =>
                        updateEntry(
                          index,
                          normalizeEntryForType(entry, nextType)
                        )
                      }
                    />
                  </Form.Item>
                ) : (
                  <Form.Item
                    label={undefined}
                    style={{ marginBottom: 0, minHeight: 32 }}
                  >
                    <Typography.Text type="secondary">
                      {jsonTypeLabel(type)}
                    </Typography.Text>
                  </Form.Item>
                )}
              </Col>
              {!(stacked && childKind) && (
                <Col flex={stacked ? '1 1 100%' : '1 1 240px'}>
                  {renderJsonValueField({
                    entry,
                    index,
                    onChange: (nextEntry) => updateEntry(index, nextEntry),
                    rowLabel,
                    type,
                    ariaLabelPrefix,
                    invalid: error?.row === rowLabel && error.field === 'value',
                    disabled,
                    stacked
                  })}
                </Col>
              )}
              {!fixedItems && (
                <Col
                  flex={stacked ? '1 1 100%' : '0 0 40px'}
                  className={stacked ? 'json-entry-list__remove' : undefined}
                >
                  <Form.Item
                    label={!stacked && index === 0 ? ' ' : undefined}
                    colon={false}
                    style={{ marginBottom: 0 }}
                  >
                    <Button
                      aria-label={`删除${ariaLabelPrefix} ${rowLabel}`}
                      icon={<DeleteOutlined aria-hidden="true" />}
                      size={stacked ? 'small' : 'middle'}
                      type={stacked ? 'text' : 'default'}
                      disabled={disabled}
                      onClick={() => removeEntry(index)}
                    />
                  </Form.Item>
                </Col>
              )}
            </Row>
            {childKind && (
              <div style={{ marginTop: 8 }}>
                <JsonEntryList
                  entries={entry.children ?? []}
                  onChange={(children) =>
                    updateEntry(index, { ...entry, children })
                  }
                  kind={childKind}
                  addButtonLabel={
                    childKind === 'array'
                      ? `新增数组项 ${rowLabel}`
                      : `新增子参数 ${rowLabel}`
                  }
                  emptyText={
                    childKind === 'array'
                      ? '暂无数组项'
                      : stacked
                        ? '暂无字段，点击下方添加'
                        : '暂无子参数'
                  }
                  labelPrefix={`${rowLabel}.`}
                  error={error}
                  depth={depth + 1}
                  ariaLabelPrefix={ariaLabelPrefix}
                  scopeLabel={rowLabel}
                  arrayItemType={entry.arrayItemType ?? 'STRING'}
                  disabled={disabled}
                  individualArrayTypes={individualArrayTypes}
                  layout={layout}
                  onArrayItemTypeChange={(nextArrayItemType) => {
                    updateEntry(index, {
                      ...entry,
                      type,
                      arrayItemType: nextArrayItemType,
                      children: normalizeEntriesForType(
                        entry.children,
                        nextArrayItemType
                      )
                    });
                  }}
                />
              </div>
            )}
          </div>
        );
      })}
      {!fixedItems && (
        <Button
          type="dashed"
          key="add"
          ref={addButton}
          className="json-entry-list__add"
          icon={<PlusOutlined aria-hidden="true" />}
          disabled={disabled}
          onClick={addEntry}
        >
          {addButtonLabel}
        </Button>
      )}
    </Space>
  );
}

type JsonValueFieldProps = {
  invalid?: boolean;
  entry: JsonEntry;
  index: number;
  onChange: (entry: JsonEntry) => void;
  rowLabel: string;
  type: JsonEntryType;
  ariaLabelPrefix: string;
  disabled?: boolean;
  stacked?: boolean;
};

function renderJsonValueField({
  invalid,
  entry,
  index,
  onChange,
  rowLabel,
  type,
  ariaLabelPrefix,
  disabled,
  stacked
}: JsonValueFieldProps) {
  const label = stacked || index === 0 ? '值' : undefined;
  const ariaLabel = `${ariaLabelPrefix}值 ${rowLabel}`;
  if (type === 'BOOLEAN') {
    return (
      <Form.Item label={label} style={{ marginBottom: 0 }}>
        <Select
          aria-label={ariaLabel}
          aria-invalid={invalid || undefined}
          options={booleanValueOptions}
          placeholder="选择"
          value={entry.value}
          disabled={disabled}
          onChange={(value) => onChange({ ...entry, value })}
        />
      </Form.Item>
    );
  }
  if (type === 'NULL') {
    return (
      <Form.Item label={label} style={{ marginBottom: 0 }}>
        <Input aria-label={ariaLabel} value="null" disabled />
      </Form.Item>
    );
  }
  if (type === 'OBJECT' || type === 'ARRAY') {
    return (
      <Form.Item label={label} style={{ marginBottom: 0, minHeight: 32 }}>
        <Typography.Text type="secondary">
          {type === 'OBJECT' ? '对象' : '数组'}
        </Typography.Text>
      </Form.Item>
    );
  }
  return (
    <Form.Item label={label} style={{ marginBottom: 0 }}>
      <Input
        aria-label={ariaLabel}
        aria-invalid={invalid || undefined}
        placeholder={type === 'NUMBER' ? '数字' : '值'}
        value={entry.value ?? ''}
        disabled={disabled}
        onChange={(event) => onChange({ ...entry, value: event.target.value })}
      />
    </Form.Item>
  );
}

function childListKind(type: JsonEntryType): JsonListKind | undefined {
  if (type === 'OBJECT') {
    return 'object';
  }
  if (type === 'ARRAY') {
    return 'array';
  }
  return undefined;
}

function jsonTypeLabel(type: JsonEntryType) {
  return jsonTypeOptions.find((option) => option.value === type)?.label ?? type;
}
