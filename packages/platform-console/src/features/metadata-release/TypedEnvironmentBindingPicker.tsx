import { Alert, Button, Input, List, Radio, Space, Typography } from 'antd';
import { useCallback, useLayoutEffect, useRef, useState } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { listEnvironmentBindingCandidates, type EnvironmentBindingCandidate } from '../../shared/api/metadataReleaseApi';
import type { EnvironmentBindingValue } from '../../shared/api/metadataBindingContract';

type CandidateFocus = { trigger: HTMLElement; firstAdded?: number };

export function TypedEnvironmentBindingPicker({ id, installationId, logicalKey, kind, value, disabled, onChange, onUnavailableChange }: {
  id?: string; installationId: string; logicalKey: string; kind: string; value?: EnvironmentBindingValue; disabled?: boolean;
  onChange?: (value: EnvironmentBindingValue) => void;
  onUnavailableChange?: (unavailable: boolean) => void;
}) {
  const [items, setItems] = useState<EnvironmentBindingCandidate[]>([]);
  const [nextOffset, setNextOffset] = useState<number | null>(null);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [applied, setApplied] = useState('');
  const requests = useRequestEpoch();
  const group = useRef<HTMLDivElement>(null);
  const refresh = useRef<HTMLButtonElement>(null);
  const [focus, setFocus] = useState<CandidateFocus>();
  useLayoutEffect(() => {
    if (!focus) return;
    const added = focus.firstAdded === undefined ? null
      : group.current?.querySelectorAll<HTMLInputElement>('input[type="radio"]')[focus.firstAdded];
    focusDrawerResult(added ?? (focus.trigger.isConnected ? focus.trigger : refresh.current), focus.trigger);
  }, [focus]);
  const load = useCallback(async (offset: number, query: string, returnTo?: CandidateFocus) => {
    const isCurrent = requests.begin('candidates');
    setLoading(true); setError(undefined);
    if (offset === 0) {
      setApplied(query);
      setItems([]); setNextOffset(null);
    }
    try {
      const page = await listEnvironmentBindingCandidates(installationId, logicalKey, offset, 20, query);
      if (!isCurrent()) return;
      if (page.items.some((item) => item.value.kind !== kind)) throw new Error('候选资源类型与依赖要求不一致');
      setItems((previous) => {
        const result = offset === 0 ? page.items : [...previous, ...page.items];
        return [...new Map(result.map((item) => [JSON.stringify(item.value), item])).values()];
      });
      setNextOffset(page.nextOffset);
    } catch (caught) {
      if (isCurrent()) setError(caught instanceof Error ? caught.message : '候选加载失败，请重试');
    } finally {
      if (isCurrent()) {
        setLoading(false);
        setFocus(returnTo);
      }
    }
  }, [installationId, logicalKey, kind, requests]);
  useLayoutEffect(() => {
    setSearch('');
    void load(0, '');
  }, [load]);
  const selected = value ? JSON.stringify(value) : undefined;
  // A persisted binding can disappear after a permission change, search or refresh.
  // Leave an untouched required field to the form's existing validation and focus handling.
  const unavailable = Boolean(selected && !items.some(item => JSON.stringify(item.value) === selected));
  useLayoutEffect(() => {
    onUnavailableChange?.(unavailable);
    return () => onUnavailableChange?.(false);
  }, [onUnavailableChange, unavailable]);
  return <Space direction="vertical" size="small" style={{ width: '100%' }}>
    <Input.Search id={id} aria-label="搜索目标候选" value={search} maxLength={256} allowClear disabled={disabled}
      placeholder="搜索目标资源" onChange={(event) => setSearch(event.target.value)} onSearch={(query, event) => { event?.preventDefault(); void load(0, query); }} enterButton="搜索" />
    {error && <Alert type="error" showIcon message={error} />}
    <Radio.Group ref={group} value={selected} disabled={disabled || loading} style={{ width: '100%' }} onChange={(event) => {
      const candidate = items.find((item) => JSON.stringify(item.value) === event.target.value);
      if (candidate) onChange?.(candidate.value);
    }}>
      <List size="small" loading={loading} dataSource={items} rowKey={(item) => JSON.stringify(item.value)}
        locale={{ emptyText: loading ? '正在加载候选' : error ? null : '未找到符合要求的目标资源，请维护目标配置后刷新候选。' }}
        renderItem={(item) => <List.Item><Radio value={JSON.stringify(item.value)} aria-label={item.label}>{item.label}</Radio></List.Item>} />
    </Radio.Group>
    <Space wrap>
      <Button ref={refresh} disabled={disabled || loading}
        onClick={(event) => void load(0, search, { trigger: event.currentTarget })}>刷新候选</Button>
      {nextOffset != null && <Button disabled={disabled || loading}
        onClick={(event) => void load(nextOffset, applied, { trigger: event.currentTarget, firstAdded: items.length })}>加载更多候选</Button>}
    </Space>
    {!loading && unavailable && <Typography.Text type="warning" role="status">当前候选中没有已选资源，请调整筛选、加载更多或重新选择。</Typography.Text>}
    {value && !unavailable && <Typography.Text type="secondary">已选择目标资源，保存时将再次校验权限和配置修订。</Typography.Text>}
  </Space>;
}
