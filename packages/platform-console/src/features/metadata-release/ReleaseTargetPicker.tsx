import { Select, Typography } from 'antd';
import { resourceSelectMenu } from '../../shared/ui/resourceSelectMenu';
import type { useReleaseTargetPages } from './useReleaseTargetPages';

type Props = {
  pages: ReturnType<typeof useReleaseTargetPages>;
  disabled?: boolean;
};

export function ReleaseTargetPicker({ pages, disabled }: Props) {
  const { targets, selected, select, loading, loadMore, retry } = pages;
  return <>
    <Select aria-label="已登记目标" style={{ width: '100%' }} value={selected} disabled={disabled}
      placeholder={retry ? '目标环境加载失败，展开后可重试' : '选择目标环境'}
      showSearch optionFilterProp="label" onChange={value => { if (!disabled) select(value); }}
      {...resourceSelectMenu({
        resourceName: '目标环境', emptyText: '没有匹配的目标环境', hasSelectable: targets.length > 0,
        loading, retry, loadMore, loadMoreLabel: '加载更多目标'
      })}
      options={targets.map(target => ({ value: target.targetId, label: `${target.targetCode} · ${target.targetAppCode}` }))} />
    {!targets.length && !loading && !retry && !loadMore &&
      <Typography.Text type="secondary">当前 App 尚未登记可用目标环境。</Typography.Text>}
  </>;
}
