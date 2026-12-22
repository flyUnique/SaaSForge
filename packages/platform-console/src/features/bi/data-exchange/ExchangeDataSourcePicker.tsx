import { Alert, Button, Select, Space } from 'antd';
import { useEffect, useState } from 'react';
import { listExchangeDataSources } from '../../../shared/api/dataExchangeApi';
import type { ExchangeDataSource } from '../../../shared/api/dataExchangeApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePermission } from '../../permissions/usePermission';

export function ExchangeDataSourcePicker({ value, disabled, onChange, initialItems }: { value?: string; disabled?: boolean; onChange: (source?: ExchangeDataSource) => void; initialItems: ExchangeDataSource[] }) {
  const canRead = usePermission(['data-exchange:data-source:read']);
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const [items, setItems] = useState<ExchangeDataSource[]>(initialItems);
  const [more, setMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const requests = useRequestEpoch();
  useEffect(() => {
    if (!canRead) return;
    const current = requests.begin('catalog');
    setLoading(true); setError(undefined);
    void listExchangeDataSources({ pageNo: page, pageSize: 20, keyword, enabled: true }).then(result => {
      if (!current()) return;
      setItems(previous => page === 1 ? result.items : [...previous, ...result.items]); setMore(result.hasNext);
    }).catch(caught => { if (current()) setError(caught instanceof Error ? caught.message : '数据源目录加载失败'); })
      .finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('catalog');
  }, [canRead, keyword, page, requests]);
  if (!canRead) return <Alert type="warning" message="选择数据源需要数据源读取权限。" />;
  return <Space direction="vertical" style={{ width: '100%' }}>
    {error && <Alert type="error" message={error} />}
    <Select aria-label="Data Source" style={{ width: '100%' }} value={value} disabled={disabled} loading={loading}
      showSearch filterOption={false} allowClear placeholder="请选择Data Source" notFoundContent={loading ? '加载中' : '暂无可用数据源'}
      onSearch={text => { requests.invalidate('catalog'); setItems([]); setKeyword(text); setPage(1); }} onChange={id => onChange([...items, ...initialItems].find(item => item.id === id))}
      options={[...new Map([...initialItems, ...items].map(item => [item.id, item])).values()].filter(item => item.id === value || (item.enabled && item.currentPublishedVersionId)).map(item => ({
        value: item.id, label: `${item.dataSourceCode} / ${item.currentPublishedVersionId ? `Published ${item.currentPublishedVersionId}` : '未发布'}` }))}
      popupRender={menu => <>{menu}{more && <Button block disabled={loading} onMouseDown={event => event.preventDefault()}
        onClick={() => setPage(current => current + 1)}>加载更多数据源</Button>}</>} />
  </Space>;
}
