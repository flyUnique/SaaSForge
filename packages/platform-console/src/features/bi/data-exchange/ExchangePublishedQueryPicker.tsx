import { Alert, Button, Select, Space } from 'antd';
import { useEffect, useState } from 'react';
import { getExchangePublishedQuerySelection, listExchangeQueries } from '../../../shared/api/dataExchangeApi';
import type { ExchangeQuery } from '../../../shared/api/dataExchangeApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePermission } from '../../permissions/usePermission';

export function ExchangePublishedQueryPicker({ value, disabled, onChange, metadataScope }: { value?: string; disabled?: boolean; metadataScope?: 'APP' | 'TENANT'; onChange: (id?: string) => void }) {
  const canRead = usePermission(['data-exchange:query:read']);
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const [items, setItems] = useState<ExchangeQuery[]>([]);
  const [more, setMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [unavailableCount, setUnavailableCount] = useState(0);
  const requests = useRequestEpoch();
  useEffect(() => {
    if (!canRead) return;
    const current = requests.begin('catalog');
    setLoading(true); setError(undefined); setUnavailableCount(0);
    void listExchangeQueries({ pageNo: page, pageSize: 20, keyword, enabled: true }).then(async result => {
      const candidates = result.items.filter(item => item.enabled && item.currentPublishedVersionId
        && (metadataScope !== 'APP' || item.metadataScope === 'APP'));
      const selections = await Promise.allSettled(candidates.map(async item => ({ item,
        selection: await getExchangePublishedQuerySelection(item.currentPublishedVersionId!) })));
      if (!current()) return;
      const eligible = selections.flatMap(result => result.status === 'fulfilled'
        && result.value.selection.dataScope === 'TENANT'
        && result.value.selection.queryId === result.value.item.id
        && result.value.selection.metadataScope === result.value.item.metadataScope ? [result.value.item] : []);
      setUnavailableCount(selections.filter(result => result.status === 'rejected').length);
      setItems(previous => page === 1 ? eligible : [...previous, ...eligible]); setMore(result.hasNext);
    }).catch(caught => { if (current()) setError(caught instanceof Error ? caught.message : '查询目录加载失败'); })
      .finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('catalog');
  }, [canRead, keyword, page, metadataScope, requests]);
  if (!canRead) return <Alert type="warning" message="选择查询版本需要查询读取权限。" />;
  return <Space direction="vertical" style={{ width: '100%' }}>
    {error && <Alert type="error" message={error} />}
    {unavailableCount > 0 && <Alert type="warning" message="部分查询当前不可用，已从选择目录排除。" />}
    <Select aria-label="已发布查询" style={{ width: '100%' }} value={value} disabled={disabled} loading={loading}
      showSearch filterOption={false} allowClear placeholder="搜索并选择已发布查询" notFoundContent={loading ? '加载中' : '暂无已发布查询'}
      onSearch={text => { requests.invalidate('catalog'); setItems([]); setKeyword(text); setPage(1); }} onChange={onChange}
      options={items.filter(item => item.enabled && item.currentPublishedVersionId && (metadataScope !== 'APP' || item.metadataScope === 'APP')).map(item => ({
        value: item.currentPublishedVersionId!, label: `${item.queryCode} · ${item.currentPublishedVersionId}` }))}
      popupRender={menu => <>{menu}{more && <Button block disabled={loading} onMouseDown={event => event.preventDefault()}
        onClick={() => setPage(current => current + 1)}>加载更多查询</Button>}</>} />
  </Space>;
}
