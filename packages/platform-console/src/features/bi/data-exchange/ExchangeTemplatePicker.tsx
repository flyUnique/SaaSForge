import { Alert, Select, type RefSelectProps } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import { getExchangeTemplate, listExchangeTemplates, type ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { optionId, usePagedOptions } from '../../../shared/hooks/usePagedOptions';
import { resourceSelectMenu } from '../../../shared/ui/resourceSelectMenu';
import { usePermission } from '../../permissions/usePermission';

export function ExchangeTemplatePicker({ direction, value, disabled, invalid, onChange }: { direction: 'IMPORT' | 'EXPORT'; value?: string; disabled?: boolean; invalid?: boolean; onChange: (item?: ExchangeTemplate) => void }) {
  const canRead = usePermission(['data-exchange:template:read']);
  const picker = useRef<RefSelectProps>(null);
  useEffect(() => {
    if (invalid && !disabled) picker.current?.focus();
  }, [invalid, disabled]);
  const [keyword, setKeyword] = useState('');
  const [selected, setSelected] = useState<ExchangeTemplate>();
  const loader = useMemo(() => !canRead ? undefined : (pageNo: number) =>
    listExchangeTemplates({ pageNo, pageSize: DEFAULT_PAGE_SIZE, keyword, enabled: true }), [canRead, keyword]);
  const { items, loading, retry, loadMore } = usePagedOptions<ExchangeTemplate>(loader, optionId);
  const choices = items.filter(item => item.direction === direction && item.enabled && item.currentPublishedVersionId);

  // A restored request can reference a template beyond the first catalog page.
  const missing = canRead && value && selected?.id !== value && !loading && !items.some(item => item.id === value);
  useEffect(() => {
    if (!missing || !value) return;
    let current = true;
    void getExchangeTemplate(value).then(item => {
      if (current && item.id === value && item.direction === direction) setSelected(item);
    }).catch(() => { /* Keep the original request ID if the template is no longer readable. */ });
    return () => { current = false; };
  }, [direction, missing, value]);

  if (!canRead) return <Alert type="warning" message="选择模板需要模板读取权限。" />;
  return <Select ref={picker} aria-invalid={invalid || undefined} aria-label="已发布模板" style={{ width: '100%' }} value={value} disabled={disabled}
    showSearch filterOption={false} placeholder="搜索已发布模板" allowClear
    options={choices.map(item => ({ value: item.id, label: item.templateCode }))}
    labelRender={({ label }) => label ?? (selected?.id === value ? selected?.templateCode : value)}
    onChange={id => {
      const item = choices.find(entry => entry.id === id);
      setSelected(item);
      onChange(item);
    }}
    onSearch={setKeyword} onOpenChange={open => { if (!open) setKeyword(''); }}
    {...resourceSelectMenu({ resourceName: '模板目录', hasSelectable: choices.length > 0, loading, retry, loadMore,
      emptyText: '本页暂无可用模板，可搜索或加载更多', loadMoreLabel: '加载更多模板' })} />;
}
