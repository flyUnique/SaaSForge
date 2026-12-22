import { Alert, Button, Select, Space } from 'antd';
import { useEffect, useState } from 'react';
import { listExchangeTemplates } from '../../../shared/api/exchangeTemplateApi';
import type { ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePermission } from '../../permissions/usePermission';

export function ExchangeTemplatePicker({ direction, value, disabled, onChange }: { direction: 'IMPORT' | 'EXPORT'; value?: string; disabled?: boolean; onChange: (item?: ExchangeTemplate) => void }) {
  const canRead = usePermission(['data-exchange:template:read']);
  const requests = useRequestEpoch();
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(1);
  const [items, setItems] = useState<ExchangeTemplate[]>([]);
  const [more, setMore] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => {
    if (!canRead) return;
    const current = requests.begin('templates'); setLoading(true); setError(undefined);
    void listExchangeTemplates({ pageNo: page, pageSize: 20, keyword: search, enabled: true }).then(result => {
      if (!current()) return;
      setItems(previous => page === 1 ? result.items : [...previous, ...result.items]); setMore(result.hasNext);
    }).catch(caught => { if (current()) setError(caught instanceof Error ? caught.message : '模板目录加载失败'); })
      .finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('templates');
  }, [requests, canRead, search, page, direction]);
  if (!canRead) return <Alert type="warning" message="选择模板需要模板读取权限。" />;
  return <Space direction="vertical" style={{ width: '100%' }}>
    {error && <Alert type="error" message={error} />}
    <Select aria-label="已发布模板" style={{ width: '100%' }} value={value} disabled={disabled} loading={loading} showSearch filterOption={false}
      placeholder="搜索已发布模板" notFoundContent={loading ? '加载中' : '本页暂无可用模板，可搜索或加载更多'} allowClear
      options={items.filter(item => item.direction === direction && item.enabled && item.currentPublishedVersionId).map(item => ({ value: item.id, label: item.templateCode }))}
      onChange={id => onChange(items.find(item => item.id === id))} onSearch={text => { requests.invalidate('templates'); setItems([]); setSearch(text); setPage(1); }}
      popupRender={menu => <>{menu}{more && <Button block disabled={loading} onMouseDown={event => event.preventDefault()}
        onClick={() => setPage(current => current + 1)}>加载更多模板</Button>}</>} />
  </Space>;
}
