import { useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Input, Space } from 'antd';

import { JsonEntryList } from './JsonEntryList';
import { jsonEntryToSource, sourceEditorEntry } from './jsonSourceEditorModel';
import {
  hasMixedJsonArray,
  JsonEntryError,
  jsonValueToEntry,
  normalizeEntriesForType,
  parseJsonEntryValue,
  type JsonEntry
} from './jsonObjectEditorModel';

type ValueEditorProps = {
  mode?: 'value';
  label: string;
  value: unknown;
  kind: 'object' | 'array';
  disabled?: boolean;
  layout?: 'rows' | 'stacked';
  onChange: (value: unknown) => void;
  draft?: JsonEntry;
  onDraftChange?: (draft: JsonEntry | undefined, error?: string) => void;
  onValidityChange?: (valid: boolean, error?: string) => void;
};

export type JsonSourceValueEditorProps = {
  mode: 'source';
  label: string;
  /** Valid JSON text. No arbitrary numeric value may pass through JSON.parse/stringify. */
  value: string;
  sourceSummary?: string;
  disabled?: boolean;
  layout?: 'rows' | 'stacked';
  onChange: (source: string) => void;
  draft?: JsonEntry;
  onDraftChange?: (draft: JsonEntry | undefined, error?: string) => void;
  onValidityChange?: (valid: boolean, error?: string) => void;
};
export type JsonValueEditorProps = ValueEditorProps | JsonSourceValueEditorProps;

export function JsonValueEditor(props: JsonValueEditorProps) {
  return props.mode === 'source' ? <SourceValueEditor {...props} /> : <ValueEditor {...props} />;
}

type EditorState = { entry: JsonEntry; compatibilityReason?: string; compatibleRoot: boolean };

/** Immediately emits valid values; incomplete rows remain in a separately restorable draft. */
function ValueEditor({ label, value, kind, disabled, layout, onChange, draft, onDraftChange, onValidityChange }: ValueEditorProps) {
  const valueText = JSON.stringify(value);
  const draftText = JSON.stringify(draft);
  const incoming = useMemo(() => {
    const source: unknown = valueText === undefined ? undefined : JSON.parse(valueText);
    const restored = draftText === undefined ? undefined : JSON.parse(draftText) as JsonEntry;
    return initialState(source, kind, restored);
  }, [valueText, draftText, kind]);
  const [state, setState] = useState(incoming);
  useEffect(() => setState(incoming), [incoming]);
  const validity = useMemo<{ valid: boolean; error?: string; issue?: JsonEntryError }>(() => {
    if (state.compatibilityReason) return { valid: state.compatibleRoot, error: state.compatibleRoot ? undefined : state.compatibilityReason };
    try { parseRoot(state.entry, kind); return { valid: true, error: undefined }; }
    catch (error) { return { valid: false, ...entryFailure(error) }; }
  }, [state, kind]);
  const validityCallback = useRef(onValidityChange);
  validityCallback.current = onValidityChange;
  useEffect(() => validityCallback.current?.(validity.valid, validity.error), [validity.valid, validity.error]);

  function updateEntry(entry: JsonEntry) {
    if (disabled) return;
    setState({ entry, compatibleRoot: true });
    let next: unknown;
    try { next = parseRoot(entry, kind); }
    catch (error) { onDraftChange?.(entry, errorMessage(error)); return; }
    onChange(next);
    onDraftChange?.(undefined, undefined);
  }

  return <section aria-label={label}>
    {state.compatibilityReason ? <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Alert type="info" message={`${state.compatibilityReason}，原值已保留。`} />
      <details><summary>查看原始 {label}</summary><pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(value, null, 2)}</pre></details>
      {!disabled ? <Button disabled={disabled} aria-label={`清空并重新定义 ${label}`} onClick={() => updateEntry(emptyRoot(kind))}>清空并重新定义 {label}</Button> : null}
    </Space> : <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <JsonEntryList
        layout={layout}
        entries={state.entry.children ?? []}
        error={validity.issue}
        onChange={(children) => updateEntry({ ...state.entry, children })}
        kind={kind}
        addButtonLabel={kind === 'object' ? `新增${label}字段` : `新增${label}项`}
        emptyText={kind === 'object' ? '暂无字段' : '暂无数组项'}
        labelPrefix=""
        depth={0}
        ariaLabelPrefix={label}
        scopeLabel={label}
        arrayItemType={state.entry.arrayItemType ?? 'STRING'}
        onArrayItemTypeChange={(arrayItemType) => updateEntry({ ...state.entry, arrayItemType, children: normalizeEntriesForType(state.entry.children, arrayItemType) })}
        disabled={disabled}
      />
      {validity.error ? <Alert type="error" message={validity.error} /> : null}
    </Space>}
  </section>;
}

function initialState(value: unknown, kind: ValueEditorProps['kind'], draft?: JsonEntry): EditorState {
  if (draft) return { entry: draft, compatibleRoot: true };
  if (value === undefined) return { entry: emptyRoot(kind), compatibleRoot: true };
  const compatibleRoot = kind === 'array' ? Array.isArray(value) : value !== null && typeof value === 'object' && !Array.isArray(value);
  if (!compatibleRoot) return { entry: emptyRoot(kind), compatibleRoot: false, compatibilityReason: `已有值不是${kind === 'object' ? '对象' : '数组'}` };
  if (hasMixedJsonArray(value)) return { entry: emptyRoot(kind), compatibleRoot: true, compatibilityReason: '已有值包含混合类型数组，暂不能用统一元素类型编辑' };
  return { entry: jsonValueToEntry(undefined, value), compatibleRoot: true };
}

function emptyRoot(kind: ValueEditorProps['kind']): JsonEntry {
  return kind === 'object' ? { type: 'OBJECT', children: [] } : { type: 'ARRAY', arrayItemType: 'STRING', children: [] };
}

function parseRoot(entry: JsonEntry, kind: ValueEditorProps['kind']): unknown {
  if (entry.type !== (kind === 'object' ? 'OBJECT' : 'ARRAY')) throw new Error(`草稿根节点必须是${kind === 'object' ? '对象' : '数组'}`);
  return parseJsonEntryValue(entry);
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : 'JSON 配置无效';
}

function entryFailure(error: unknown) {
  return { error: errorMessage(error), issue: error instanceof JsonEntryError ? error : undefined };
}

type SourceState = { entry?: JsonEntry; source: string; error?: string; issue?: JsonEntryError };

function SourceValueEditor({ label, value, sourceSummary, disabled, layout, onChange, draft, onDraftChange, onValidityChange }: JsonSourceValueEditorProps) {
  const draftText = JSON.stringify(draft);
  const incoming = useMemo<SourceState>(() => {
    try {
      const entry = draftText ? JSON.parse(draftText) as JsonEntry : sourceEditorEntry(value);
      if (entry.sourceDraft) return { entry: undefined, ...entry.sourceDraft };
      try { return { entry, source: draftText ? jsonEntryToSource(entry) : value, error: undefined }; }
      catch (error) { return { entry, source: value, ...entryFailure(error) }; }
    } catch (error) { return { entry: undefined, source: value, error: errorMessage(error) }; }
  }, [value, draftText]);
  const [state, setState] = useState(incoming);
  useEffect(() => setState(incoming), [incoming]);
  const validityCallback = useRef(onValidityChange);
  validityCallback.current = onValidityChange;
  useEffect(() => validityCallback.current?.(!state.error, state.error), [state.error]);

  function updateEntry(entry: JsonEntry) {
    if (disabled) return;
    try {
      const source = jsonEntryToSource(entry);
      setState({ entry, source, error: undefined });
      onChange(source); onDraftChange?.(undefined, undefined);
    } catch (error) {
      const failure = entryFailure(error);
      setState(previous => ({ ...previous, entry, ...failure }));
      onDraftChange?.(entry, failure.error);
    }
  }
  function updateSource(source: string) {
    if (disabled) return;
    try {
      const entry = sourceEditorEntry(source);
      setState({ entry, source, error: undefined });
      onChange(source); onDraftChange?.(undefined, undefined);
    } catch (error) {
      const message = errorMessage(error);
      setState({ entry: undefined, source, error: message });
      onDraftChange?.({ type: state.entry?.type ?? draft?.type, sourceDraft: { source, error: message } }, message);
    }
  }
  return <section aria-label={label}><Space direction="vertical" size={8} style={{ width: '100%' }}>
    {state.entry && <JsonEntryList layout={layout} entries={[state.entry]} kind="array" fixedItems individualArrayTypes
      onChange={entries => updateEntry(entries[0])} addButtonLabel="" emptyText="" labelPrefix="" depth={0}
      ariaLabelPrefix={label} scopeLabel={label} disabled={disabled} error={state.issue} />}
    {state.error && <Alert type="error" showIcon message={state.error} />}
    <details><summary>{sourceSummary ?? (layout === 'stacked' ? 'JSON 源码' : `导入或查看 ${label} JSON 源码（保留数字精度）`)}</summary>
      <Input.TextArea aria-label={`${label} JSON 源码`} value={state.source} disabled={disabled}
        aria-invalid={(!state.entry && Boolean(state.error)) || undefined}
        autoSize={{ minRows: 3, maxRows: 12 }} onChange={event => updateSource(event.target.value)} />
    </details>
  </Space></section>;
}
