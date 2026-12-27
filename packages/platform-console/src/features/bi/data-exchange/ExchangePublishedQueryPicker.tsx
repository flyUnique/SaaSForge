import { Alert, Select, Space } from 'antd';
import { useMemo, useState } from 'react';
import { getExchangePublishedQuerySelection, listExchangeQueries, type ExchangeQuery } from '../../../shared/api/dataExchangeApi';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { optionId, usePagedOptions } from '../../../shared/hooks/usePagedOptions';
import { resourceSelectMenu } from '../../../shared/ui/resourceSelectMenu';
import { usePermission } from '../../permissions/usePermission';

type Props = Pick<React.AriaAttributes, 'aria-invalid' | 'aria-describedby'> & {
  id?: string;
  value?: string;
  disabled?: boolean;
  metadataScope?: 'APP' | 'TENANT';
  onChange?: (id?: string) => void;
};

export function ExchangePublishedQueryPicker({ value, disabled, onChange, metadataScope, ...field }: Props) {
  const canRead = usePermission(['data-exchange:query:read']);
  const [keyword, setKeyword] = useState('');
  const [unavailableCount, setUnavailableCount] = useState(0);
  const loader = useMemo(() => !canRead ? undefined : async (pageNo: number, signal: AbortSignal) => {
    if (pageNo === 1) setUnavailableCount(0);
    const result = await listExchangeQueries({ pageNo, pageSize: DEFAULT_PAGE_SIZE, keyword, enabled: true });
    signal.throwIfAborted();
    const candidates = result.items.filter(item => item.enabled && item.currentPublishedVersionId
      && (metadataScope !== 'APP' || item.metadataScope === 'APP'));
    const selections = await Promise.allSettled(candidates.map(async item => ({ item,
      selection: await getExchangePublishedQuerySelection(item.currentPublishedVersionId!) })));
    signal.throwIfAborted();
    const items = selections.flatMap(result => result.status === 'fulfilled'
      && result.value.selection.dataScope === 'TENANT'
      && result.value.selection.versionId === result.value.item.currentPublishedVersionId
      && result.value.selection.queryId === result.value.item.id
      && result.value.selection.metadataScope === result.value.item.metadataScope ? [result.value.item] : []);
    const unavailable = selections.filter(result => result.status === 'rejected').length;
    setUnavailableCount(previous => previous + unavailable);
    return { items, hasNext: result.hasNext };
  }, [canRead, keyword, metadataScope]);
  const { items, loading, retry, loadMore } = usePagedOptions<ExchangeQuery>(loader, optionId);
  if (!canRead) return <Alert type="warning" message="选择查询版本需要查询读取权限。" />;
  return <Space direction="vertical" style={{ width: '100%' }}>
    {unavailableCount > 0 && <Alert type="warning" message="部分查询当前不可用，已从选择目录排除。" />}
    <Select {...field} aria-label="已发布查询" style={{ width: '100%' }} value={value} disabled={disabled}
      showSearch filterOption={false} allowClear placeholder="搜索并选择已发布查询"
      onSearch={setKeyword} onOpenChange={open => { if (!open) setKeyword(''); }} onChange={onChange}
      options={items.map(item => ({ value: item.currentPublishedVersionId!, label: `${item.queryCode} · ${item.currentPublishedVersionId}` }))}
      {...resourceSelectMenu({ resourceName: '查询目录', hasSelectable: items.length > 0, loading, retry, loadMore,
        emptyText: '暂无已发布查询', loadMoreLabel: '加载更多查询' })} />
  </Space>;
}
