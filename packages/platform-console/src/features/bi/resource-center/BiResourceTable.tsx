import { useInRouterContext, useLocation, useNavigate } from 'react-router-dom';
import { biVersionStatuses } from '../../../entities/bi/commonTypes';
import { normalizePageQuery } from '../../../shared/api/pageResult';
import { FilterPanel } from '../../../shared/design/FilterPanel';
import { Alert, Button, Form, Input, Space, Select } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { ReactNode, Ref } from 'react';
import { useCallback, useEffect, useId, useImperativeHandle, useMemo, useState } from 'react';

import type { BiResourceListQuery, BiVersionStatus } from '../../../entities/bi/commonTypes';
import { MAX_PAGE_SIZE, type PageResult } from '../../../shared/api/pageTypes';
import { usePageRequest } from '../../../shared/hooks/usePageRequest';
import { useListScrollRestore } from '../../../shared/hooks/useListScrollRestore';
import type { RecordLayout } from '../../../shared/ui/DataTableShell/RecordLayout';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { AnalyticsEmptyState } from '../workspace/AnalyticsEmptyState';

type BiResourceFilters = {
  keyword?: string;
  enabled?: string;
  versionStatus?: BiVersionStatus | '';
};

type BiResourceFilterState = Pick<BiResourceListQuery, 'keyword' | 'enabled' | 'versionStatus'>;

export type BiResourceTableProps<T extends object> = {
  title: string;
  rowKey: keyof T & string;
  columns: ColumnsType<T>;
  recordLayout?: RecordLayout;
  loadResources: (query: BiResourceListQuery) => Promise<PageResult<T>>;
  alert?: ReactNode;
  toolbar?: ReactNode;
  createAction?: ReactNode;
  queryKey?: string;
  reloadRef?: Ref<() => Promise<void>>;
};

const versionLabels: Record<BiVersionStatus, string> = {
  DRAFT: '有草稿',
  PUBLISHED: '有已发布版本',
  ARCHIVED: '有归档版本',
  WITHDRAWN: '有撤销版本'
};

type TableQueryState = BiResourceFilterState & { pageNo: number; pageSize: number };

export function BiResourceTable<T extends object>(props: BiResourceTableProps<T>) {
  const routed = useInRouterContext();
  return routed && props.queryKey ? <RoutedResourceTable {...props} queryKey={props.queryKey} /> : <BiResourceTableContent {...props} />;
}

function RoutedResourceTable<T extends object>(props: BiResourceTableProps<T> & { queryKey: string }) {
  const location = useLocation();
  const navigate = useNavigate();
  const query = new URLSearchParams(location.search);
  const key = props.queryKey;
  const versionStatus = query.get(`${key}VersionStatus`);
  const enabled = query.get(`${key}Enabled`);
  const initialState: TableQueryState = {
    ...normalizePageQuery({ pageNo: positiveQueryNumber(query.get(`${key}PageNo`), 1), pageSize: positiveQueryNumber(query.get(`${key}PageSize`), 20, MAX_PAGE_SIZE) }),
    keyword: query.get(`${key}Keyword`)?.trim() || undefined,
    enabled: enabled === 'true' ? true : enabled === 'false' ? false : undefined,
    versionStatus: biVersionStatuses.find(item => item === versionStatus)
  };
  const update = useCallback((next: TableQueryState) => {
    const search = new URLSearchParams(location.search);
    const values = { Keyword: next.keyword, Enabled: next.enabled, VersionStatus: next.versionStatus || undefined, PageNo: next.pageNo, PageSize: next.pageSize };
    Object.entries(values).forEach(([suffix, value]) => {
      if (value === undefined || value === '') search.delete(`${key}${suffix}`);
      else search.set(`${key}${suffix}`, String(value));
    });
    const state = { ...location.state, biRestoreScrollY: undefined };
    navigate({ pathname: location.pathname, search: search.toString(), hash: location.hash }, { replace: true, state });
  }, [key, location, navigate]);
  const restoreScrollY = (location.state as { biRestoreScrollY?: number } | null)?.biRestoreScrollY;
  return <BiResourceTableContent {...props} routedQuery={initialState} onQueryChange={update} restoreScrollY={restoreScrollY} />;
}

function BiResourceTableContent<T extends object>({
  title,
  rowKey,
  columns,
  recordLayout,
  loadResources,
  reloadRef,
  alert,
  toolbar,
  createAction, routedQuery, onQueryChange, restoreScrollY
}: BiResourceTableProps<T> & { routedQuery?: TableQueryState; onQueryChange?: (query: TableQueryState) => void; restoreScrollY?: number }) {
  const filterId = useId();
  const [form] = Form.useForm<BiResourceFilters>();
  const [localQuery, setLocalQuery] = useState<TableQueryState>({ pageNo: 1, pageSize: 20 });
  const { pageNo, pageSize, keyword, enabled, versionStatus } = routedQuery ?? localQuery;
  const query = useMemo<TableQueryState>(
    () => ({ pageNo, pageSize, keyword, enabled, versionStatus }),
    [pageNo, pageSize, keyword, enabled, versionStatus]
  );
  const recoverPage = useCallback((nextPage: number) => {
    const next = { ...query, pageNo: nextPage };
    if (onQueryChange) onQueryChange(next);
    else setLocalQuery(next);
  }, [onQueryChange, query]);
  const { page, loading, error, hasResult, reload } = usePageRequest(true, loadResources, query, `${title}加载失败`, recoverPage);
  useImperativeHandle(reloadRef, () => reload, [reload]);
  useListScrollRestore(restoreScrollY, hasResult && !loading);

  // URL navigation replaces the submitted filters. Paging leaves unsent input and focus intact.
  const formValues = useMemo<BiResourceFilters>(() => ({
    keyword, enabled: enabled === undefined ? '' : String(enabled), versionStatus: versionStatus ?? ''
  }), [keyword, enabled, versionStatus]);
  useEffect(() => { form.setFieldsValue(formValues); }, [form, formValues]);

  function apply(next: TableQueryState) {
    if (pageNo === next.pageNo && pageSize === next.pageSize && keyword === next.keyword &&
      versionStatus === next.versionStatus && enabled === next.enabled) {
      void reload();
    } else if (!onQueryChange) {
      setLocalQuery(next);
    }
    onQueryChange?.(next);
  }

  function handleSearch(values: BiResourceFilters) {
    apply({
      pageNo: 1, pageSize,
      keyword: values.keyword?.trim() || undefined,
      enabled: values.enabled ? values.enabled === 'true' : undefined,
      versionStatus: values.versionStatus || undefined
    });
  }

  function handleReset() {
    form.setFieldsValue({ keyword: undefined, enabled: '', versionStatus: '' });
    apply({ pageNo: 1, pageSize });
  }

  const filtered = Boolean(keyword || versionStatus || enabled !== undefined);

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {alert}
      <FilterPanel applied={{
        关键词: keyword,
        版本: versionStatus && versionLabels[versionStatus],
        状态: enabled === undefined ? undefined : enabled ? '已启用' : '已停用'
      }} onClear={handleReset}>
        <Form name={`biResourceFilters-${filterId}`} scrollToFirstError={{ focus: true }} form={form} layout="inline" initialValues={formValues} onFinish={handleSearch}>
          <Form.Item name="keyword">
            <Input aria-label="编码或名称" placeholder="编码 / 名称" allowClear />
          </Form.Item>
          <Form.Item label="版本记录" name="versionStatus">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }}
              placeholder="请选择版本记录" notFoundContent="暂无可用选项" aria-label="版本记录"
              options={[{ label: '全部', value: '' }, ...biVersionStatuses.map(value => ({ value, label: versionLabels[value] }))]} />
          </Form.Item>
          <Form.Item label="启用状态" name="enabled">
            <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} placeholder={"请选择启用状态"} notFoundContent="暂无可用选项" aria-label="启用状态">
              <Select.Option label={"全部"} value="">全部</Select.Option>
              <Select.Option label={"已启用"} value="true">已启用</Select.Option>
              <Select.Option label={"已停用"} value="false">已停用</Select.Option>
            </Select>
          </Form.Item>
          <Space wrap>
            <Button type="primary" htmlType="submit" aria-label="查询">
              查询
            </Button>
            <Button onClick={handleReset} aria-label="重置">
              重置
            </Button>
            <Button onClick={() => void reload()} aria-label="刷新">
              刷新
            </Button>
          </Space>
        </Form>
      </FilterPanel>
      {hasResult && error && <Alert type="warning" showIcon message={error} description="仍显示上次查询的结果。"
        action={<Button size="small" aria-label="重试" onClick={() => void reload()}>重试</Button>} />}
      <DataTableShell
        error={!hasResult ? error : undefined}
        onRetry={() => void reload()}
        ariaLabel={title}
        toolbar={toolbar}
        recordLayout={recordLayout}
        columns={columns}
        dataSource={page.items.map((item) => ({ ...item, id: String(item[rowKey]) }))}
        emptyText={<AnalyticsEmptyState kind={filtered ? 'filtered' : 'initial'} title={title}
          createAction={filtered ? undefined : createAction} onClearFilters={handleReset} />}
        loading={loading}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: (nextPage, nextSize) => apply({
            ...query, pageNo: nextSize === pageSize ? nextPage : 1, pageSize: nextSize
          })
        }}
        scrollX={960}
      />
    </Space>
  );
}

function positiveQueryNumber(value: string | null, fallback: number, maximum = Number.MAX_SAFE_INTEGER) {
  const number = value && /^[1-9]\d*$/.test(value) ? Number(value) : NaN;
  return Number.isSafeInteger(number) && number > 0 && number <= maximum ? number : fallback;
}
