import { formGroupLabel } from '../../design/formGroupLabel';
import { ConfigProvider, Space, Typography } from 'antd';
import {
  forwardRef,
  useCallback,
  useEffect,
  useId,
  useImperativeHandle,
  useMemo,
  useState
} from 'react';

import { restoreOverlayFocus } from '../../utils/overlayFocus';
import { useNarrowContainer } from '../../hooks/useNarrowContainer';
import { JsonEntryList } from './JsonEntryList';
import {
  buildJsonObject,
  JsonEntryError,
  jsonObjectToEntries,
  type JsonEntry,
  type JsonObjectIssue
} from './jsonObjectEditorModel';

export type { JsonObjectIssue } from './jsonObjectEditorModel';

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

export const jsonObjectLabel = formGroupLabel(field => {
  const list = field.querySelector('.json-entry-list');
  return list?.querySelector<HTMLInputElement>('input[aria-invalid="true"]:enabled')
    ?? list?.querySelector<HTMLInputElement>('input:enabled:not([type="hidden"])')
    ?? list?.querySelector<HTMLButtonElement>('.json-entry-list__add:enabled');
});

/** The read-only variant renders a native text area with its own id. */
export function jsonObjectField(label: string, readOnlyId?: string) {
  if (readOnlyId) return { label, htmlFor: readOnlyId };
  return { label, role: 'group', 'aria-label': label, ...jsonObjectLabel };
}

export type JsonObjectEditorHandle = {
  validate: (check?: (value: Record<string, unknown>) => JsonObjectIssue | undefined) => Record<string, unknown>;
  appendMissing: (fields: Record<string, unknown>) => void;
};

export type JsonObjectEditorProps = {
  issue?: JsonObjectIssue;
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
    issue,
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
    const [localError, setError] = useState<Error>();
    const error = useMemo(() => localError ?? (issue && locateIssue(entries, issue)), [entries, issue, localError]);
    const errorId = useId();
    const fieldError = error instanceof JsonEntryError && (error.row || error.field === 'add') ? error : undefined;

    useEffect(() => {
      if (!error || disabled || componentDisabled) return;
      const field = element?.querySelector<HTMLElement>(
        'input[aria-invalid="true"]:not(:disabled), button[data-missing-entry]:not(:disabled)'
      );
      if (!field) return;
      restoreOverlayFocus(() => field);
      // A hidden panel reports two zero heights and cannot accept focus yet.
      // Retry after expansion only if the user has not moved elsewhere.
      const panel = field.closest('.ant-collapse-content');
      if (!panel || typeof ResizeObserver === 'undefined') return;
      const expanded = () => panel.clientHeight > 0 && panel.clientHeight >= panel.scrollHeight;
      if (expanded()) return;
      const active = field.ownerDocument.activeElement;
      const observer = new ResizeObserver(() => {
        if (!expanded()) return;
        observer.disconnect();
        if (field.ownerDocument.activeElement === active) restoreOverlayFocus(() => field);
      });
      observer.observe(panel);
      return () => observer.disconnect();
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
          error={fieldError}
          errorId={errorId}
          onChange={updateEntries}
          kind="object"
          addButtonLabel={addButtonLabel}
          emptyText={emptyText}
          labelPrefix=""
          depth={0}
          ariaLabelPrefix={ariaLabelPrefix}
          disabled={disabled}
        />
        <Typography.Text aria-live="polite" aria-atomic="true" type="danger">{!fieldError && error?.message}</Typography.Text>
      </Space>
    );
  }
);
