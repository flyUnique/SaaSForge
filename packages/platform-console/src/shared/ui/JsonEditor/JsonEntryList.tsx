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
  /** Object editors place the message beside the offending field, even in a nested list. */
  errorId?: string;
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

function invalidField(error: JsonEntryError | undefined, type: JsonEntryType) {
  // Nulls and containers have a type selector but no editable scalar value.
  if (error?.field === 'value' && (type === 'NULL' || childListKind(type))) return 'type';
  return error?.field;
}

export function JsonEntryList({
  entries,
  error,
  errorId,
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
  const sharedType = kind === 'array' && !individualArrayTypes && arrayItemType !== undefined;
  const invalidElementType = sharedType && invalidField(error, resolvedArrayItemType) === 'type'
    && entries.some((_, index) => error?.row === `${labelPrefix}${index + 1}`);
  const missing = error?.field === 'add' && error.row === (scopeLabel ?? '');
  function feedback(invalid: boolean) {
    if (!errorId) return null;
    return <span className="json-entry-list__error" id={invalid ? errorId : undefined}
      aria-live={invalid ? 'polite' : undefined} aria-atomic="true">{invalid && error?.message}</span>;
  }
  const rows = useRef<Array<HTMLDivElement | null>>([]);
  const addButton = useRef<HTMLButtonElement>(null);
  const nextFocus = useRef<number | undefined>(undefined);

  useLayoutEffect(() => {
    const index = nextFocus.current;
    if (index === undefined) return;
    nextFocus.current = undefined;
    const row = rows.current[index];
    const field = row?.querySelector<HTMLElement>('input:not(:disabled):not([role="combobox"]):not([type="hidden"])')
      ?? row?.querySelector<HTMLElement>('input[role="combobox"]:not(:disabled), .json-entry-list__add:not(:disabled)');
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
      className={stacked ? 'json-entry-list json-entry-list--stacked' : 'json-entry-list'}
      direction="vertical"
      size={stacked && !sharedType ? 12 : 8}
      style={{ width: '100%' }}
    >
      {entries.length === 0 && (
        <Typography.Text type="secondary">{emptyText}</Typography.Text>
      )}
      {sharedType && (
        <div className="json-entry-list__array-type">
          <Typography.Text type="secondary">元素类型</Typography.Text>
          <Select
            aria-label={`数组元素类型 ${scopeLabel}`}
            aria-invalid={invalidElementType || undefined}
            aria-describedby={invalidElementType ? errorId : undefined}
            options={jsonTypeOptions}
            value={resolvedArrayItemType}
            disabled={disabled}
            onChange={onArrayItemTypeChange}
          />
          {feedback(invalidElementType)}
        </div>
      )}
      {entries.map((entry, index) => {
        const rowLabel = `${labelPrefix}${index + 1}`;
        const type = sharedType ? resolvedArrayItemType : (entry.type ?? 'STRING');
        const childKind = childListKind(type);
        const compact = sharedType && !childKind;
        const issue = error?.row === rowLabel ? invalidField(error, type) : undefined;
        const invalidKey = issue === 'key';
        const invalidValue = issue === 'value';
        const invalidType = issue === 'type';
        return (
          <div
            key={rowLabel}
            ref={(node) => { rows.current[index] = node; }}
            className={
              compact ? 'json-entry-list__array-item' :
                stacked && !fixedItems ? 'json-entry-list__card' : undefined
            }
            style={{
              borderLeft:
                stacked || compact || depth === 0 ? undefined : '1px solid #d9d9d9',
              paddingLeft: stacked || compact || depth === 0 ? undefined : 12,
              width: '100%'
            }}
          >
            <Row style={{ gap: 8 }} align={sharedType ? 'middle' : 'top'}>
              {kind === 'object' ? (
                <Col flex={stacked ? '1 1 100%' : '1 1 180px'}>
                  <Form.Item
                    label={stacked || index === 0 ? '字段名' : undefined}
                    style={{ marginBottom: 0 }}
                  >
                    <Input
                      aria-label={`${ariaLabelPrefix}键 ${rowLabel}`}
                      aria-invalid={invalidKey || undefined}
                      aria-describedby={invalidKey ? errorId : undefined}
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
                  {feedback(invalidKey)}
                </Col>
              ) : !(stacked && fixedItems) ? (
                <Col flex={sharedType ? '0 0 32px' : '0 0 56px'}>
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
              {!sharedType && (
                <Col flex={stacked ? '1 1 100%' : '0 0 132px'}>
                  <Form.Item
                    label={stacked || index === 0 ? '数据类型' : undefined}
                    style={{ marginBottom: 0 }}
                  >
                    <Select
                      aria-label={`${ariaLabelPrefix}类型 ${rowLabel}`}
                      aria-invalid={invalidType || undefined}
                      aria-describedby={invalidType ? errorId : undefined}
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
                  {feedback(invalidType)}
                </Col>
              )}
              {!(childKind && stacked && !sharedType) && (
                <Col
                  flex={sharedType ? '1 1 0px' : stacked ? '1 1 100%' : '1 1 240px'}
                  className={compact ? 'json-entry-list__array-value' : undefined}
                >
                  {renderJsonValueField({
                    entry,
                    label: !sharedType && (stacked || index === 0) ? '值' : undefined,
                    onChange: (nextEntry) => updateEntry(index, nextEntry),
                    rowLabel,
                    type,
                    ariaLabelPrefix,
                    invalid: invalidValue,
                    errorId,
                    disabled
                  })}
                  {feedback(invalidValue)}
                </Col>
              )}
              {!fixedItems && (
                <Col
                  flex={sharedType ? '0 0 auto' : stacked ? '1 1 100%' : '0 0 40px'}
                  className={stacked || sharedType ? 'json-entry-list__remove' : undefined}
                >
                  <Form.Item
                    label={!sharedType && !stacked && index === 0 ? ' ' : undefined}
                    colon={false}
                    style={{ marginBottom: 0 }}
                  >
                    <Button
                      aria-label={`删除${ariaLabelPrefix} ${rowLabel}`}
                      icon={<DeleteOutlined aria-hidden="true" />}
                      size={stacked && !sharedType ? 'small' : 'middle'}
                      type={stacked || sharedType ? 'text' : 'default'}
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
                  errorId={errorId}
                  depth={depth + 1}
                  ariaLabelPrefix={ariaLabelPrefix}
                  scopeLabel={rowLabel}
                  arrayItemType={entry.arrayItemType}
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
          data-missing-entry={missing || undefined}
          aria-describedby={missing ? errorId : undefined}
          className="json-entry-list__add"
          icon={<PlusOutlined aria-hidden="true" />}
          disabled={disabled}
          onClick={addEntry}
        >
          {addButtonLabel}
        </Button>
      )}
      {!fixedItems && missing && feedback(true)}
    </Space>
  );
}

type JsonValueFieldProps = {
  invalid?: boolean;
  errorId?: string;
  entry: JsonEntry;
  label?: string;
  onChange: (entry: JsonEntry) => void;
  rowLabel: string;
  type: JsonEntryType;
  ariaLabelPrefix: string;
  disabled?: boolean;
};

function renderJsonValueField({
  invalid,
  errorId,
  entry,
  label,
  onChange,
  rowLabel,
  type,
  ariaLabelPrefix,
  disabled
}: JsonValueFieldProps) {
  const ariaLabel = `${ariaLabelPrefix}值 ${rowLabel}`;
  if (type === 'BOOLEAN') {
    return (
      <Form.Item label={label} style={{ marginBottom: 0 }}>
        <Select
          aria-label={ariaLabel}
          aria-invalid={invalid || undefined}
          aria-describedby={invalid ? errorId : undefined}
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
          {entry.children?.length ?? 0} {type === 'OBJECT' ? '个字段' : '个元素'}
        </Typography.Text>
      </Form.Item>
    );
  }
  return (
    <Form.Item label={label} style={{ marginBottom: 0 }}>
      <Input
        aria-label={ariaLabel}
        aria-invalid={invalid || undefined}
        aria-describedby={invalid ? errorId : undefined}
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
