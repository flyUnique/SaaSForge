import { Alert, Button, Input, List, Radio, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { listEnvironmentBindingCandidates, type EnvironmentBindingCandidate } from '../../shared/api/metadataReleaseApi';
import type { EnvironmentBindingValue } from '../../shared/api/metadataBindingContract';

export function TypedEnvironmentBindingPicker({ installationId, logicalKey, kind, value, disabled, onChange }: {
  installationId: string; logicalKey: string; kind: string; value?: EnvironmentBindingValue; disabled?: boolean;
  onChange?: (value: EnvironmentBindingValue) => void;
}) {
  const [items, setItems] = useState<EnvironmentBindingCandidate[]>([]);
  const [nextOffset, setNextOffset] = useState<number | null>(null);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const generation = useRef(0);
  const busy = useRef(false);
  const mounted = useRef(true);
  const load = useCallback(async (offset: number, query: string) => {
    if (busy.current) return;
    busy.current = true; setLoading(true); setError(undefined);
    const current = generation.current;
    try {
      const page = await listEnvironmentBindingCandidates(installationId, logicalKey, offset, 20, query);
      if (!mounted.current || current !== generation.current) return;
      if (page.items.some((item) => item.value.kind !== kind)) throw new Error('候选资源类型与依赖要求不一致');
      setItems((previous) => {
        const result = offset === 0 ? page.items : [...previous, ...page.items];
        return [...new Map(result.map((item) => [JSON.stringify(item.value), item])).values()];
      });
      setNextOffset(page.nextOffset);
    } catch (caught) {
      if (mounted.current && current === generation.current) setError(caught instanceof Error ? caught.message : '候选加载失败，请重试');
    } finally {
      if (mounted.current && current === generation.current) { busy.current = false; setLoading(false); }
    }
  }, [installationId, logicalKey, kind]);
  useEffect(() => {
    mounted.current = true; generation.current += 1; busy.current = false;
    setItems([]); setNextOffset(null); setSearch(''); setError(undefined);
    void load(0, '');
    return () => { mounted.current = false; generation.current += 1; };
  }, [load]);
  const selected = value ? JSON.stringify(value) : undefined;
  return <Space direction="vertical" size="small" style={{ width: '100%' }}>
    <Input.Search aria-label="搜索目标候选" value={search} maxLength={256} disabled={disabled || loading}
      placeholder="搜索目标资源" onChange={(event) => setSearch(event.target.value)} onSearch={() => void load(0, search)} enterButton="搜索" />
    {error && <Alert type="error" showIcon message={error} />}
    <Radio.Group value={selected} disabled={disabled || loading} style={{ width: '100%' }} onChange={(event) => {
      const candidate = items.find((item) => JSON.stringify(item.value) === event.target.value);
      if (candidate) onChange?.(candidate.value);
    }}>
      <List size="small" loading={loading} dataSource={items} rowKey={(item) => JSON.stringify(item.value)}
        locale={{ emptyText: loading ? '正在加载候选' : '未找到符合要求的目标资源，请维护目标配置后刷新候选。' }}
        renderItem={(item) => <List.Item><Radio value={JSON.stringify(item.value)} aria-label={item.label}>{item.label}</Radio></List.Item>} />
    </Radio.Group>
    <Space wrap>
      <Button disabled={disabled || loading} onClick={() => void load(0, search)}>刷新候选</Button>
      {nextOffset != null && <Button disabled={disabled || loading} onClick={() => void load(nextOffset, search)}>加载更多候选</Button>}
    </Space>
    {value && <Typography.Text type="secondary">已选择目标资源，保存时将再次校验权限和配置修订。</Typography.Text>}
  </Space>;
}
