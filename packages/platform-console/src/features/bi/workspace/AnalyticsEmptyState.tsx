import { Button, Empty } from 'antd';
import type { ReactNode } from 'react';

export type AnalyticsEmptyStateProps = {
  kind: 'initial' | 'filtered';
  title: string;
  createAction?: ReactNode;
  onClearFilters: () => void;
};

export function AnalyticsEmptyState({
  kind,
  title,
  createAction,
  onClearFilters
}: AnalyticsEmptyStateProps) {
  return (
    <Empty description={kind === 'filtered' ? `没有匹配的${title}` : `暂无${title.endsWith('定义') ? title : `${title}定义`}`}>
      {kind === 'filtered'
        ? <Button aria-label="清除筛选" onClick={onClearFilters}>清除筛选</Button>
        : createAction}
    </Empty>
  );
}
