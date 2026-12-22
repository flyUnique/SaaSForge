import { Space, Typography } from 'antd';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useState
} from 'react';

import { useNarrowContainer } from '../../hooks/useNarrowContainer';
import { JsonEntryList } from './JsonEntryList';
import {
  buildJsonObject,
  jsonObjectToEntries,
  type JsonEntry
} from './jsonObjectEditorModel';

export type JsonObjectEditorHandle = {
  validate: () => Record<string, unknown>;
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
    const { ref: container, narrow } = useNarrowContainer(628);
    const [entries, setEntries] = useState<JsonEntry[]>(() => jsonObjectToEntries(value));
    const [error, setError] = useState<string>();

    useEffect(() => {
      setEntries(jsonObjectToEntries(value));
      setError(undefined);
    }, [value]);

    useImperativeHandle(ref, () => ({
      validate() {
        try {
          const jsonObject = buildJsonObject(entries);
          setError(undefined);
          onChange?.(jsonObject);
          return jsonObject;
        } catch (caught) {
          const message = caught instanceof Error ? caught.message : 'JSON 配置无效';
          setError(message);
          throw new Error(message);
        }
      }
    }), [entries, onChange]);

    function updateEntries(nextEntries: JsonEntry[]) {
      setEntries(nextEntries);
      setError(undefined);
      onEdit?.();
      if (onDraftChange) {
        let draft: Record<string, unknown> | undefined;
        try { draft = buildJsonObject(nextEntries); } catch { /* Unfinished rows have no valid projection. */ }
        onDraftChange(draft);
      }
    }

    return (
      <Space ref={container} direction="vertical" size={8} style={{ width: '100%' }}>
        <JsonEntryList
          layout={narrow ? 'stacked' : 'rows'}
          entries={entries}
          onChange={updateEntries}
          kind="object"
          addButtonLabel={addButtonLabel}
          emptyText={emptyText}
          labelPrefix=""
          depth={0}
          ariaLabelPrefix={ariaLabelPrefix}
          disabled={disabled}
        />
        <Typography.Text aria-live="polite" aria-atomic="true" type="danger">{error}</Typography.Text>
      </Space>
    );
  }
);
