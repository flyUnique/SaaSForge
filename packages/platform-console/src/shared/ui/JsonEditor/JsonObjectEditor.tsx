import { ConfigProvider, Space, Typography } from 'antd';
import {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useState
} from 'react';

import { useNarrowContainer } from '../../hooks/useNarrowContainer';
import { JsonEntryList } from './JsonEntryList';
import {
  buildJsonObject,
  JsonEntryError,
  jsonObjectToEntries,
  type JsonEntry
} from './jsonObjectEditorModel';

export type JsonObjectIssue = {
  path: (string | number)[];
  field: 'key' | 'value';
  message: string;
};

function locateIssue(entries: JsonEntry[], issue: JsonObjectIssue) {
  const row: number[] = [];
  for (const key of issue.path) {
    const index = typeof key === 'number' ? key : entries.findIndex(entry => entry.key?.trim() === key);
    if (!entries[index]) return new Error(issue.message);
    row.push(index + 1);
    entries = entries[index].children ?? [];
  }
  return new JsonEntryError(issue.message, row.join('.'), issue.field);
}

export type JsonObjectEditorHandle = {
  validate: (check?: (value: Record<string, unknown>) => JsonObjectIssue | undefined) => Record<string, unknown>;
  appendMissing: (fields: Record<string, unknown>) => void;
};

export type JsonObjectEditorProps = {
  value?: Record<string, unknown>;
  onChange?: (value: Record<string, unknown>) => void;
  onEdit?: () => void;
  onDraftChange?: (value: Record<string, unknown> | undefined) => void;
  addButtonLabel?: string;
  emptyText?: string;
  ariaLabelPrefix?: string;
  disabled?: boolean;
};

export const JsonObjectEditor = forwardRef<JsonObjectEditorHandle, JsonObjectEditorProps>(
  function JsonObjectEditor({
    value,
    onChange,
    onEdit,
    onDraftChange,
    addButtonLabel = '新增参数',
    emptyText = '暂无配置参数',
    ariaLabelPrefix = '配置',
    disabled
  }: JsonObjectEditorProps, ref) {
    const { ref: container, narrow, element } = useNarrowContainer(628);
    const { componentDisabled } = ConfigProvider.useConfig();
    const [entries, setEntries] = useState<JsonEntry[]>(() => jsonObjectToEntries(value));
    const [error, setError] = useState<Error>();

    useEffect(() => {
      if (!error || disabled || componentDisabled) return;
      element?.querySelector<HTMLInputElement>('input[aria-invalid="true"]:not(:disabled)')?.focus();
    }, [element, error, disabled, componentDisabled]);

    useEffect(() => {
      setEntries(jsonObjectToEntries(value));
      setError(undefined);
    }, [value]);

    const notifyDraft = useCallback((next: JsonEntry[]) => {
      if (!onDraftChange) return;
      let draft: Record<string, unknown> | undefined;
      try { draft = buildJsonObject(next); } catch { /* Unfinished rows have no valid projection. */ }
      onDraftChange(draft);
    }, [onDraftChange]);

    useImperativeHandle(ref, () => ({
      appendMissing(fields) {
        const keys = new Set(entries.map(entry => entry.key?.trim()));
        const additions = jsonObjectToEntries(fields).filter(entry => !keys.has(entry.key));
        if (!additions.length) return;
        const next = [...entries, ...additions];
        setEntries(next);
        notifyDraft(next);
      },
      validate(check) {
        try {
          const jsonObject = buildJsonObject(entries);
          const issue = check?.(jsonObject);
          if (issue) throw locateIssue(entries, issue);
          setError(undefined);
          onChange?.(jsonObject);
          return jsonObject;
        } catch (caught) {
          const failure = caught instanceof Error ? caught : new Error('JSON 配置无效');
          setError(failure);
          throw failure;
        }
      }
    }), [entries, onChange, notifyDraft]);

    function updateEntries(nextEntries: JsonEntry[]) {
      setEntries(nextEntries);
      setError(undefined);
      onEdit?.();
      notifyDraft(nextEntries);
    }

    return (
      <Space ref={container} direction="vertical" size={8} style={{ width: '100%' }}>
        <JsonEntryList
          layout={narrow ? 'stacked' : 'rows'}
          entries={entries}
          error={error instanceof JsonEntryError ? error : undefined}
          onChange={updateEntries}
          kind="object"
          addButtonLabel={addButtonLabel}
          emptyText={emptyText}
          labelPrefix=""
          depth={0}
          ariaLabelPrefix={ariaLabelPrefix}
          disabled={disabled}
        />
        <Typography.Text aria-live="polite" aria-atomic="true" type="danger">{error?.message}</Typography.Text>
      </Space>
    );
  }
);
