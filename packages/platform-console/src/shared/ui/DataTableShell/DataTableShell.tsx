import { Alert, Button, Card, Space } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useRef, type ReactNode, type RefObject } from 'react';
import type { RecordPresentation } from './RecordLayout';
import { ResponsiveTable } from './ResponsiveTable';

export type DataTablePagination = {
  pageNo: number;
  pageSize: number;
  total: number;
  onChange: (pageNo: number, pageSize: number) => void;
};

export type DataTableShellProps<T extends object> = {
  title?: ReactNode;
  recordLayout?: RecordPresentation<T>;
  toolbar?: ReactNode;
  columns: ColumnsType<T>;
  dataSource: T[];
  emptyText?: ReactNode;
  hasActiveFilters?: boolean;
  onClearFilters?: () => void;
  loading?: boolean;
  error?: ReactNode;
  onRetry?: () => void;
  ariaLabel?: string;
  regionRef?: RefObject<HTMLDivElement>;
  pagination?: DataTablePagination;
  scrollX?: number | string | true;
  scrollY?: number | string;
};

export function DataTableShell<T extends object>({
  title,
  recordLayout,
  toolbar,
  columns,
  dataSource,
  emptyText,
  hasActiveFilters = false,
  onClearFilters,
  loading = false,
  error,
  onRetry,
  ariaLabel,
  regionRef,
  pagination,
  scrollX = 'max-content',
  scrollY
}: DataTableShellProps<T>) {
  const internalRegion = useRef<HTMLDivElement>(null);
  const region = regionRef ?? internalRegion;
  const hasTitle = title !== undefined && title !== null && title !== false && title !== '';
  const hasHeader = hasTitle || Boolean(toolbar);
  const scroll = scrollX || scrollY
    ? {
        ...(scrollX ? { x: scrollX } : {}),
        ...(scrollY ? { y: scrollY } : {})
      }
    : undefined;

  // The empty/error action disappears when loading starts. Never move focus on completion.
  function reloadResults(action: () => void) {
    region.current?.focus({ preventScroll: true });
    action();
  }

  const emptyContent = hasActiveFilters ? (
    <Space direction="vertical" align="center">
      <span>没有符合筛选条件的记录</span>
      {onClearFilters && <Button onClick={() => reloadResults(onClearFilters)}>清除筛选</Button>}
    </Space>
  ) : (emptyText ?? '暂无数据');

  return (
    <Card ref={region} className="data-table-shell" role="region" tabIndex={-1} aria-label={ariaLabel ?? (typeof title === 'string' ? title : '数据列表')} aria-busy={loading}>
      {hasHeader ? (
        <div className="data-table-shell__header">
          {hasTitle ? <div className="data-table-shell__title">{title}</div> : null}
          {toolbar ? <div className="data-table-shell__toolbar">{toolbar}</div> : null}
        </div>
      ) : null}
      <div className="data-table-shell__table">
        {error ? <Alert type="error" showIcon message={error} action={onRetry ? <Button onClick={() => reloadResults(onRetry)} loading={loading}>重试</Button> : undefined} /> : <ResponsiveTable
          recordLayout={recordLayout}
          rowKey="id"
          columns={columns}
          dataSource={dataSource}
          loading={loading}
          locale={{ emptyText: loading ? <span role="status">正在加载…</span> : emptyContent }}
          pagination={
            pagination
              ? {
                  current: pagination.pageNo,
                  pageSize: pagination.pageSize,
                  total: pagination.total,
                  showSizeChanger: true,
                  pageSizeOptions: [10, 20, 50, 100],
                  responsive: true,
                  showTotal: (total) => `共 ${total} 条`,
                  onChange: (page, size) => pagination.onChange(size !== pagination.pageSize ? 1 : page, Math.min(size, 100))
                }
              : false
          }
          scroll={scroll}
          size="small"
        />}
      </div>
    </Card>
  );
}
