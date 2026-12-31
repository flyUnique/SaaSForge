import { ColumnWidthOutlined, TableOutlined, UnorderedListOutlined } from '@ant-design/icons';
import { Button, Table, type TableProps } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useState } from 'react';
import { RowDrawerContext } from '../../hooks/useRowDrawer';
import { fitColumns, groupedColumns, recordColumn, type RecordPresentation } from './RecordLayout';
import { TableLoadingStatus } from './TableLoadingStatus';
import { useTablePaging } from './useTablePaging';
import { useTableViewport } from './useTableViewport';
import './ResponsiveTable.css';

function unfix<T extends object>(columns: ColumnsType<T>): ColumnsType<T> {
  return columns.map(column => ({
    ...column, fixed: undefined,
    ...('children' in column ? { children: unfix(column.children) } : {})
  }));
}

type ResponsiveTableProps<T extends object> = TableProps<T> & {
  recordLayout?: RecordPresentation<T>;
  showViewCount?: boolean;
  loadingText?: string;
};

/** Keep Ant's data, pagination and row identity in one table across both presentations. */
export function ResponsiveTable<T extends object>({ recordLayout, showViewCount = true, loadingText, ...props }: ResponsiveTableProps<T>) {
  const [preferTable, setPreferTable] = useState(false);
  const [showAllColumns, setShowAllColumns] = useState(false);
  const { columns = [], dataSource, loading, scroll } = props;
  const card = recordLayout && !props.expandable && !props.children
    ? recordColumn(columns, recordLayout) : undefined;
  const groups = card && typeof recordLayout !== 'function' && recordLayout?.groups
    ? groupedColumns(columns, recordLayout.groups) : undefined;
  const fullWidth = card && !scroll?.y ? Math.max(
    columns.reduce((total, column) => total + (column.hidden ? 0 : typeof column.width === 'number' ? column.width : 160), 0),
    typeof scroll?.x === 'number' ? scroll.x : 0
  ) : 0;
  const { narrow, constrained, setRowDrawers, viewportProps } = useTableViewport({
    loading: Boolean(loading), scrollX: scroll?.x, scrollY: scroll?.y,
    disableWhenNarrow: Boolean(card && !preferTable), expandedColumns: showAllColumns,
    breakpoint: groups ? 920 : Math.min(960, Math.max(768, fullWidth * 0.76)),
    fullWidth
  });
  const compact = narrow && card && !preferTable;
  // Long names can inflate an auto-layout table even when all preferred widths fit.
  // Only the explicit comparison view should size columns to their full content.
  const fitViewport = card && !narrow && !scroll?.y && !(constrained && groups && showAllColumns);
  const fitted = fitViewport && constrained;
  const grouped = fitted && Boolean(groups);
  const count = dataSource?.length ?? 0;
  // An overlay would obscure the only row while the new page is empty.
  const loadingEmpty = loading === true && count === 0;
  const total = props.pagination && props.pagination.total;
  const tableScroll = narrow && card && preferTable ? { ...scroll, x: scroll?.x ?? 'max-content' } : scroll;
  const viewClass = compact ? ' responsive-table--records' : fitViewport ? ' responsive-table--fit' : '';
  const visible = compact ? [{ ...card, title: props.rowSelection ? '选择本页记录' : undefined }]
    : fitted ? fitColumns(groups ?? columns) : narrow ? unfix(columns) : columns;
  const page = props.pagination || undefined;
  const pagingProps = useTablePaging(page?.current, page?.pageSize, Boolean(loading));
  // Once the page strip has gaps, let users go straight to a distant page.
  const pagination = page ? {
    showLessItems: narrow,
    hideOnSinglePage: Boolean(narrow && card && showViewCount && total && total <= 10),
    showQuickJumper: Boolean(page.total && page.pageSize && page.total > 7 * page.pageSize),
    ...page
  } : props.pagination;
  const shortcuts = page && !page.simple && !page.disabled && !loading && count > 0 &&
    (total || count) > (page.pageSize ?? 10);
  const start = page?.pageSize && page.current ? (page.current - 1) * page.pageSize + 1 : 1;
  const range = total && total > count && page?.current && page.pageSize
    ? `${start}–${Math.min(start + count - 1, total)} 条，` : '';
  return <div {...viewportProps} {...pagingProps} tabIndex={loading || page ? -1 : undefined} className={`responsive-table${viewClass}`}>
    {shortcuts && <PagingShortcut destination="pager" />}
    {card && count > 0 && (narrow || (constrained && groups)) && <div className="responsive-table__view">
      {showViewCount && <span role="status">{range}共 {total || count} 条</span>}
      {narrow ? <Button type="text" size="small" icon={compact ? <TableOutlined aria-hidden /> : <UnorderedListOutlined aria-hidden />}
        aria-label={compact ? '切换为表格视图' : '切换为卡片视图'}
        onClick={() => setPreferTable(value => !value)}>
        {compact ? '表格视图' : '卡片视图'}
      </Button> : <Button type="text" size="small" icon={<ColumnWidthOutlined aria-hidden />}
        onClick={() => setShowAllColumns(value => !value)}>
        {grouped ? '展开全部列' : '合并关联列'}
      </Button>}
    </div>}
    <RowDrawerContext.Provider value={setRowDrawers}>
      <Table<T> {...props}
        loading={loadingEmpty ? false : loading}
        locale={loadingEmpty ? { ...props.locale, emptyText: <TableLoadingStatus label={loadingText} /> } : props.locale}
        pagination={pagination}
        rowSelection={props.rowSelection && {
          ...(narrow && { columnWidth: 44 }),
          getTitleCheckboxProps: () => ({ 'aria-label': '全选本页记录' }),
          ...props.rowSelection
        }}
        columns={visible}
        showHeader={compact ? Boolean(props.rowSelection) : props.showHeader}
        scroll={compact || fitViewport ? undefined : tableScroll}
        tableLayout={compact || fitViewport ? 'fixed' : props.tableLayout}
      />
    </RowDrawerContext.Provider>
    {shortcuts && <PagingShortcut destination="start" />}
  </div>;
}

function PagingShortcut({ destination }: { destination: 'pager' | 'start' }) {
  const toPager = destination === 'pager';
  return <Button className={`responsive-table__shortcut responsive-table__shortcut--${destination}`}
    onClick={event => {
      const table = event.currentTarget.closest('.responsive-table');
      const target = toPager ? '.ant-table-pagination .ant-pagination-item-active' : '.responsive-table__shortcut--pager';
      const next = table?.querySelector<HTMLElement>(target);
      next?.focus({ preventScroll: true });
      next?.scrollIntoView?.({ block: 'center', inline: 'nearest' });
    }}>
    {toPager ? '跳到分页' : '返回本页开头'}
  </Button>;
}
