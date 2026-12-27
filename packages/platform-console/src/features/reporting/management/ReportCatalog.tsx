import { Alert, Button, Select } from 'antd';
import type { SelectProps } from 'antd';
import { useCallback, useEffect, useState } from 'react';

import type { ReportDefinitionSummary, ReportListQuery, ReportVersionDetail } from '../../../entities/reporting/definitionTypes';
import type { PageQuery, PageResult } from '../../../shared/api/pageTypes';
import { usePagedCatalog } from '../../../shared/hooks/usePagedCatalog';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { versionLabel } from './reportPresentation';

export type ReportLoader = (query: ReportListQuery) => Promise<PageResult<ReportDefinitionSummary>>;
type Version = Pick<ReportVersionDetail, 'id' | 'reportDefinitionId' | 'revisionNo' | 'status' | 'versionNo'>;
export type VersionLoader = (reportId: string, query: PageQuery) => Promise<PageResult<Version>>;

function useDirectory<T extends { id: string }>(loader: ((query: ReportListQuery) => Promise<PageResult<T>>) | undefined, label: string) {
  const [result, setResult] = useState<{ loader: typeof loader; page?: PageResult<T>; error?: string }>();
  const requests = useRequestEpoch();
  const current = result?.loader === loader ? result : undefined;
  const read = useCallback(async () => {
    if (!loader) return;
    const active = requests.begin('directory');
    setResult(undefined);
    try {
      const page = await loader({ pageNo: 1, pageSize: 100 });
      if (active()) setResult({ loader, page });
    } catch (error) {
      if (active()) setResult({ loader, error: error instanceof Error ? error.message : '请重试' });
    }
  }, [loader, requests]);
  useEffect(() => { void read(); return () => requests.invalidate('directory'); }, [read, requests]);

  const directory = usePagedCatalog(current?.page, query => loader!(query), item => item.id, label);
  const loading = Boolean(loader && !current) || directory.selectProps.loading;
  return {
    ...directory, loading, firstPage: current?.page?.items ?? [],
    error: current?.error && <Alert type="error" showIcon message={`${label}目录加载失败，${current.error}`}
      action={<Button aria-label={`重试${label}目录`} onClick={() => void read()} size="small">重试</Button>} />,
    empty: loading ? '正在加载…' : current?.error ? '加载失败，请重试' : `暂无${label}`
  };
}

type SelectorProps = Pick<SelectProps<string>, 'id' | 'value' | 'onChange' | 'placeholder' | 'disabled' | 'aria-label' | 'allowClear' | 'style'>;

export function useReportCatalog(loader?: ReportLoader) {
  const catalog = useDirectory(loader, '报表');
  const [selection, remember] = useState<ReportDefinitionSummary>();
  function findReport(id?: string) {
    return catalog.firstPage.find(item => item.id === id) ?? catalog.items.find(item => item.id === id)
      ?? (selection?.id === id ? selection : undefined);
  }
  return { ...catalog, findReport, remember };
}

export function ReportSelect({ catalog, fallback, ...props }: SelectorProps & {
  catalog: ReturnType<typeof useReportCatalog>;
  fallback?: string;
}) {
  const { items, selectProps, loading, footer, empty } = catalog;
  const options = items.map(report => ({ value: report.id, label: report.name, code: report.code }));
  return <Select<string> {...selectProps} {...props} aria-label={props['aria-label'] ?? (props.id ? undefined : '报表')}
    options={options} loading={loading} notFoundContent={empty}
    onSelect={id => {
      catalog.remember(catalog.findReport(id));
      selectProps.onSelect();
    }}
    labelRender={({ value, label }) => label ?? catalog.findReport(String(value))?.name ?? fallback ?? `报表 ${value}`}
    optionRender={({ data }) => <>{data.label}<small className="report-option-code">{data.code}</small></>}
    popupRender={menu => <>{menu}{footer}</>} />;
}

export function useVersionCatalog(loader: VersionLoader | undefined, reportId?: string) {
  const load = useCallback(async ({ pageNo, pageSize }: PageQuery) => {
    const page = await loader!(reportId!, { pageNo, pageSize });
    if (page.items.some(version => version.reportDefinitionId !== reportId)) throw new Error('版本与所选报表不匹配');
    return page;
  }, [loader, reportId]);
  return useDirectory(reportId && loader ? load : undefined, '版本');
}

export function VersionSelect({ catalog, publishedOnly, ...props }: SelectorProps & {
  catalog: ReturnType<typeof useVersionCatalog>;
  publishedOnly?: boolean;
}) {
  const { items, selectProps, loading, footer, empty } = catalog;
  return <Select<string> showSearch optionFilterProp="label" {...props} loading={loading}
    aria-label={props['aria-label'] ?? (props.id ? undefined : '版本')}
    options={items.filter(item => !publishedOnly || item.status === 'PUBLISHED')
      .map(item => ({ value: item.id, label: versionLabel(item.revisionNo, item.status) }))}
    labelRender={({ value, label }) => {
      // An existing schedule may keep a retired version without offering it for a new binding.
      const pinned = publishedOnly && items.find(item => item.id === value && item.status === 'ARCHIVED');
      return pinned ? versionLabel(pinned.revisionNo, pinned.status) : label ?? `版本 ID ${value}`;
    }}
    onPopupScroll={selectProps.onPopupScroll}
    notFoundContent={empty} popupRender={menu => <>{menu}{footer}</>} />;
}
