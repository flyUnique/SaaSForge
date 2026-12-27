import { CopyableText } from '../../../shared/design/CopyableText';
import { ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Progress, Skeleton, Tag, Typography } from 'antd';
import { useCallback, useEffect, useState, type ReactNode } from 'react';

import type {
  InvalidateReportPlanCachePayload,
  ReportOperationsCacheStats,
  ReportOperationsFailure,
  ReportOperationsOverview,
  ReportOperationsQuota,
  ReportOperationsStorageSummary,
  ReportOperationsTrends
} from '../../../entities/reporting/operationsTypes';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { formatDateTime } from '../../../shared/utils/dateTime';
import type { ReportLoader, VersionLoader } from '../management/ReportCatalog';
import { reportLabel, versionLabel } from '../management/reportPresentation';
import { ReportCacheControls } from './ReportCacheControls';
import { ReportTrendChart } from './ReportTrendChart';
import { formatReportBytes, quotaOperations, quotaScopes } from './operationsPresentation';
import './ReportOperationsPanel.css';

type Props = {
  loadOverview: () => Promise<ReportOperationsOverview>;
  loadQuotas: () => Promise<ReportOperationsQuota[]>;
  loadTrends: () => Promise<ReportOperationsTrends>;
  invalidateCache: (payload?: InvalidateReportPlanCachePayload) => Promise<ReportOperationsCacheStats>;
  loadReportOptions?: ReportLoader;
  loadVersionOptions?: VersionLoader;
  canInvalidate?: boolean;
  onFailures?: (reportId: string) => void;
};

/** Keep a failed section retryable without replacing independently loaded data with zeros. */
function useOperationsData<T>(load: () => Promise<T>, label: string) {
  const requests = useRequestEpoch();
  const [data, setData] = useState<T>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const reload = useCallback(async () => {
    const current = requests.begin('read');
    setLoading(true);
    setError(undefined);
    try {
      const value = await load();
      if (current()) setData(value);
    } catch (caught) {
      if (current()) setError(caught instanceof Error ? caught.message : '请稍后重试');
    } finally {
      if (current()) setLoading(false);
    }
  }, [load, requests]);
  useEffect(() => { void reload(); }, [reload]);
  const feedback = error ? <Alert type="error" showIcon message={`${label}加载失败${data ? '，当前显示上次数据' : ''}`}
    description={error} action={<Button size="small" onClick={() => void reload()}>重试{label}</Button>} />
    : loading && !data ? <Skeleton active title={false} paragraph={{ rows: 2 }} /> : null;
  return { data, loading, reload, feedback, setData };
}

export function ReportOperationsPanel({
  loadOverview, loadQuotas, loadTrends, invalidateCache, loadReportOptions, loadVersionOptions, canInvalidate, onFailures
}: Props) {
  const overview = useOperationsData(loadOverview, '概览');
  const quotas = useOperationsData(loadQuotas, '配额');
  const trends = useOperationsData(loadTrends, '趋势');
  const loading = overview.loading || quotas.loading || trends.loading;
  const stats = overview.data;

  return <div className="report-ops">
    <section className="report-ops-overview" aria-label="运行概览">
      {overview.feedback}
      {stats && <dl className="report-ops-metrics">
        <div><dt>活跃执行</dt><dd>{stats.activeExecutions}</dd></div>
        <div><dt>活跃导出</dt><dd>{stats.activeExports}</dd></div>
        <div><dt>近 24 小时失败</dt><dd className={Number(stats.recentFailures) ? 'report-ops-danger' : ''}>{stats.recentFailures}</dd></div>
        <div><dt>缓存命中率</dt><dd>{(stats.cache.hitRate * 100).toFixed(1)}%</dd></div>
      </dl>}
      <Button aria-label="刷新运维数据" icon={<ReloadOutlined />} loading={loading}
        onClick={() => { void overview.reload(); void quotas.reload(); void trends.reload(); }}>刷新</Button>
    </section>
    <div className="report-ops-split">
      <Panel title="近 24 小时趋势">
        {trends.feedback}
        {trends.data && <ReportTrendChart buckets={trends.data.buckets} />}
      </Panel>
      <Panel title="配额使用">
        {quotas.feedback}
        {quotas.data && <Quotas items={quotas.data} />}
      </Panel>
    </div>
    {stats && <>
      <Panel title="最近失败">
        <Failures items={stats.failures} onFailures={onFailures} />
      </Panel>
      <div className="report-ops-split report-ops-split--equal">
        <Panel title="执行计划缓存">
          <CacheStats cache={stats.cache} />
          {canInvalidate && <ReportCacheControls disabled={overview.loading} invalidateCache={invalidateCache}
            loadReportOptions={loadReportOptions} loadVersionOptions={loadVersionOptions}
            onSuccess={cache => overview.setData(previous => previous && { ...previous, cache })} />}
        </Panel>
        <Panel title="快照存储">
          <Storage items={stats.storage} />
        </Panel>
      </div>
    </>}
  </div>;
}

function Panel({ title, children }: { title: string; children: ReactNode }) {
  return <section className="report-ops-panel" aria-label={title}>
    <Typography.Title level={2}>{title}</Typography.Title>
    {children}
  </section>;
}

function Quotas({ items }: { items: ReportOperationsQuota[] }) {
  if (!items.length) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无配额记录" />;
  return <ul className="report-quota-list">{items.map(item => {
    const label = `${quotaOperations[item.operation] ?? item.operation} · ${quotaScopes[item.scope] ?? item.scope}`;
    const limit = Number(item.limit);
    const percent = limit > 0 ? Math.max(0, Math.min(100, Number(item.current) / limit * 100)) : undefined;
    return <li key={`${item.operation}:${item.scope}`}>
      <div className="report-quota-title">
        <span>{label}</span>
        <span>{item.current} / {item.limit}</span>
        <Tag color={item.allowed ? 'green' : 'red'}>{item.allowed ? '正常' : '受限'}</Tag>
      </div>
      {percent !== undefined && <Progress aria-label={`${label}配额`} aria-valuetext={`已使用 ${item.current}，上限 ${item.limit}`}
        percent={percent} size="small" showInfo={false} strokeColor={item.allowed ? '#267868' : '#bf3c35'} />}
      {item.reasonCode && <span className="report-ops-danger report-ops-note">{item.reasonCode}</span>}
    </li>;
  })}</ul>;
}

function Failures({ items, onFailures }: { items: ReportOperationsFailure[]; onFailures?: Props['onFailures'] }) {
  if (!items.length) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无失败记录" />;
  return <ul className="report-ops-failures">{items.map(item =>
    <li key={item.executionId}>
      <div><strong>{reportLabel(item)}</strong><div className="report-ops-note">{item.reportCode ?? item.reportDefinitionId}</div></div>
      <div>{versionLabel(item.reportRevisionNo, item.reportVersionStatus, item.reportVersionId)}
        <div className="report-ops-note">执行 ID {item.executionId}</div>
      </div>
      <CopyableText type="danger" label="错误码" value={item.errorCode} />
      <div className="report-ops-note">
        <div>提交 <time dateTime={item.submittedAt}>{formatDateTime(item.submittedAt)}</time></div>
        <div>完成 {item.finishedAt ? <time dateTime={item.finishedAt}>{formatDateTime(item.finishedAt)}</time> : '—'}</div>
      </div>
      {onFailures && <Button type="link" onClick={() => onFailures(item.reportDefinitionId)}>查看失败记录</Button>}
    </li>
  )}</ul>;
}

function Storage({ items }: { items: ReportOperationsStorageSummary[] }) {
  if (!items.length) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无存储记录" />;
  return <ul className="report-ops-storage">{items.map(item =>
    <li key={item.storageType}>
      <Tag>{item.storageType}</Tag>
      <dl>
        <div><dt>快照数</dt><dd>{item.snapshotCount}</dd></div>
        <div><dt>载荷大小</dt><dd title={item.payloadBytes}>{formatReportBytes(item.payloadBytes)}</dd></div>
        <div><dt>最大载荷</dt><dd title={item.maxPayloadBytes}>{formatReportBytes(item.maxPayloadBytes)}</dd></div>
      </dl>
    </li>
  )}</ul>;
}

function CacheStats({ cache }: { cache: ReportOperationsCacheStats }) {
  return <dl className="report-cache-stats">
    <div><dt>命中</dt><dd>{cache.hits}</dd></div>
    <div><dt>未命中</dt><dd>{cache.misses}</dd></div>
    <div><dt>写入</dt><dd>{cache.puts}</dd></div>
    <div><dt>失效</dt><dd>{cache.invalidations}</dd></div>
    <div><dt>降级</dt><dd>{cache.degraded}</dd></div>
    <div><dt>条目</dt><dd>{cache.estimatedSize}</dd></div>
  </dl>;
}
