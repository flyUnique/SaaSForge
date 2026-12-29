import { Select } from 'antd';
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { DEFAULT_PAGE_SIZE, type PageQuery, type PageResult } from '../api/pageTypes';
import { optionId, usePagedOptions } from '../hooks/usePagedOptions';
import { resourceSelectMenu } from './resourceSelectMenu';
import type { ResourceFieldProps } from './ResourceSelectField';

export type ResourceOptionQuery = PageQuery & { keyword?: string };

type Props<T> = ResourceFieldProps & {
  resourceName: string;
  placeholder: string;
  list: (query: ResourceOptionQuery, signal: AbortSignal) => Promise<PageResult<T>>;
  detail: (id: string, signal: AbortSignal) => Promise<T>;
  label: (item: T) => string;
  disabledOption: (item: T) => boolean;
  include?: (item: T) => boolean;
  renderOption?: (item: T) => ReactNode;
  renderSummary?: (item?: T) => ReactNode;
  onItemChange?: (item?: T) => void;
};

/** Callers key the picker by access and parent resource. A closed search has no active query. */
export function PagedResourceSelect<T extends { id: string }>({
  value, onChange, resourceName, list, detail, label, disabledOption, include, renderOption, renderSummary,
  allowClear = true, onItemChange, ...field
}: Props<T>) {
  const [selected, setSelected] = useState<T>();
  const [query, setQuery] = useState<string | undefined>('');
  const loader = useMemo(() => query === undefined ? undefined : (pageNo: number, signal: AbortSignal) =>
    list({ pageNo, pageSize: DEFAULT_PAGE_SIZE, keyword: query || undefined }, signal), [list, query]);
  const { items, loading, retry, loadMore } = usePagedOptions<T>(loader, optionId, query ? 240 : 0);

  useEffect(() => {
    setSelected(undefined);
    if (!value) return;
    const controller = new AbortController();
    void detail(value, controller.signal).then(item => {
      if (!controller.signal.aborted && item.id === value) setSelected(item);
    }).catch(() => { /* Retain the selected ID if its label is temporarily unavailable. */ });
    return () => controller.abort();
  }, [detail, value]);

  const current = items.find(item => item.id === value) ?? (selected?.id === value ? selected : undefined);
  // Keep an out-of-page selection available for inspection, never as an unrelated search result.
  const visible = current && !query && !items.includes(current) ? [current, ...items] : items;
  const options = visible.filter(item => !include || include(item) || (!query && item.id === value))
    .map(item => {
      const disabled = disabledOption(item);
      return { value: item.id, disabled, 'aria-disabled': disabled, label: label(item), item };
    });
  return <>
    <Select {...field} value={value} allowClear={allowClear} showSearch filterOption={false}
      onChange={onItemChange ? next => {
        onItemChange(options.find(option => option.value === next)?.item);
        onChange?.(next);
      } : onChange}
      labelRender={({ label: found }) => found ?? (current && label(current))}
      onOpenChange={open => setQuery(previous => open ? previous ?? '' : previous ? undefined : previous)}
      onSearch={text => setQuery(previous => !text && previous === undefined ? previous : text.trim())}
      {...resourceSelectMenu({
        resourceName, loading, emptyText: `没有匹配的${resourceName}`,
        hasSelectable: options.some(option => !option.disabled),
        retry, loadMore
      })}
      style={{ width: '100%' }} options={options}
      optionRender={renderOption ? ({ data }) => renderOption(data.item) : undefined} />
    {renderSummary?.(current)}
  </>;
}
