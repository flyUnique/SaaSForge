import { Alert, Select } from 'antd';
import { useMemo, useState, type AriaAttributes } from 'react';
import { listExchangeDataSources, type ExchangeDataSource } from '../../../shared/api/dataExchangeApi';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { optionId, usePagedOptions } from '../../../shared/hooks/usePagedOptions';
import { resourceSelectMenu } from '../../../shared/ui/resourceSelectMenu';
import { usePermission } from '../../permissions/usePermission';

type Props = Pick<AriaAttributes, 'aria-invalid' | 'aria-describedby'> & {
  id?: string;
  value?: string;
  disabled?: boolean;
  appOnly: boolean;
  onChange: (source?: ExchangeDataSource) => void;
  initialItems: ExchangeDataSource[];
};

export function ExchangeDataSourcePicker({ value, disabled, appOnly, onChange, initialItems, ...field }: Props) {
  const canRead = usePermission(['data-exchange:data-source:read']);
  const [keyword, setKeyword] = useState('');
  const loader = useMemo(() => !canRead ? undefined : (pageNo: number) =>
    listExchangeDataSources({ pageNo, pageSize: DEFAULT_PAGE_SIZE, keyword, enabled: true }), [canRead, keyword]);
  const { items, loading, retry, loadMore } = usePagedOptions<ExchangeDataSource>(loader, optionId);
  if (!canRead) return <Alert type="warning" message="选择数据源需要数据源读取权限。" />;

  const catalog = keyword.trim() ? items : [...initialItems, ...items];
  const choices = Array.from(new Map(catalog.map(item => [item.id, item])).values())
    .filter(item => item.id === value || ((!appOnly || item.metadataScope === 'APP') && item.enabled && item.currentPublishedVersionId));
  return <Select {...field} aria-label="Data Source" style={{ width: '100%' }} value={value} disabled={disabled}
    showSearch filterOption={false} allowClear placeholder="请选择Data Source"
    onSearch={setKeyword} onOpenChange={open => { if (!open) setKeyword(''); }}
    onChange={id => onChange(choices.find(item => item.id === id))}
    options={choices.map(item => ({
      value: item.id, label: `${item.dataSourceCode} / ${item.currentPublishedVersionId ? `Published ${item.currentPublishedVersionId}` : '未发布'}` }))}
    {...resourceSelectMenu({ resourceName: '数据源目录', hasSelectable: choices.length > 0, loading, retry, loadMore,
      emptyText: '暂无可用数据源', loadMoreLabel: '加载更多数据源' })} />;
}
