import { ConsolePagination } from '../../../shared/design/ConsolePagination';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { Alert, Button, Descriptions, Space, Spin, Tag, Typography } from 'antd';

import { useEffect, useState } from 'react';

import { InstalledResourceState } from '../../installed-resources/InstalledResourceState';
import { useInstalledResources } from '../../installed-resources/useInstalledResources';
import { reportVersionStatusColor, reportVersionStatusLabel } from '../designer/reportVersionPresentation';
import type { ReportDefinitionSummary } from '../../../entities/reporting/definitionTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import { reportingApi, type ReportVersionSummary } from '../../../shared/api/reportingApi';

type ReportResourceDetailDrawerProps = {
  report?: ReportDefinitionSummary;
  versions: ReportVersionSummary[];
  open: boolean;
  loading?: boolean;
  errorMessage?: string;
  onRetry?: () => void;
  pagination?: { current: number; total: number; onChange: (page: number) => void };
  onClose: () => void;
  onEditDraft?: (report: ReportDefinitionSummary, version: ReportVersionSummary) => void;
  onViewPublishedDesign?: (report: ReportDefinitionSummary, version: ReportVersionSummary) => void;
};

export function ReportDetails({ selected, ...props }: Pick<ReportResourceDetailDrawerProps, 'onClose' | 'onEditDraft' | 'onViewPublishedDesign'> & {
  selected: ReportDefinitionSummary;
}) {
  const [report, setReport] = useState<ReportDefinitionSummary>();
  const [versions, setVersions] = useState<PageResult<ReportVersionSummary>>();
  const [pageNo, setPageNo] = useState(1);
  const [attempt, setAttempt] = useState(0);
  const [error, setError] = useState<string>();
  useEffect(() => {
    let active = true;
    setError(undefined);
    setVersions(undefined);
    void Promise.all([
      reportingApi.getReport(selected.id),
      reportingApi.listVersions(selected.id, { pageNo, pageSize: 20 })
    ]).then(([definition, page]) => {
      if (!active) return;
      if (definition.id !== selected.id || page.items.some(item => item.reportDefinitionId !== selected.id)) {
        setError('返回的版本与当前报表不匹配');
        return;
      }
      setReport(definition);
      setVersions(page);
    }).catch(() => { if (active) setError('报表详情加载失败'); });
    return () => { active = false; };
  }, [selected.id, pageNo, attempt]);

  return <ReportResourceDetailDrawer {...props} open report={report ?? selected} versions={versions?.items ?? []}
    errorMessage={error} onRetry={() => setAttempt(value => value + 1)} loading={!versions && !error}
    pagination={versions && { current: versions.pageNo, total: versions.total, onChange: setPageNo }} />;
}

export function ReportResourceDetailDrawer({
  report,
  versions,
  open, loading, errorMessage, onRetry, pagination,
  onClose,
  onEditDraft,
  onViewPublishedDesign
}: ReportResourceDetailDrawerProps) {
  const { statuses, error, load } = useInstalledResources('REPORT_VERSION');
  const reportId = report?.id;
  const installed = reportId ? statuses[reportId] : undefined;
  useEffect(() => {
    if (open && reportId) void load([reportId]);
  }, [open, reportId, load]);
  return (
    <Drawer title="报表详情" open={open} onClose={onClose} width={520} destroyOnHidden>
      {error && <Alert type="warning" showIcon message="安装状态加载失败，当前仅显示本地状态" action={<Button onClick={() => reportId && void load([reportId])}>重试</Button>} />}
      {report && (
        <Descriptions
          bordered
          column={1}
          size="small"
          items={[
            { key: 'name', label: '名称', children: report.name },
            { key: 'code', label: '编码', children: report.code },
            { key: 'description', label: '说明', children: report.description || '无' },
            { key: 'versionNo', label: '定义版本号', children: report.versionNo },
            {
              key: 'published',
              label: '当前发布版本',
              children: report.currentPublishedVersionId ?? (installed ? '无本地发布版本' : '无')
            },
            {
              key: 'enabled',
              label: '资源状态',
              children: <Space direction="vertical">
                {installed && <InstalledResourceState status={installed} report />}
                {(!installed || report.enabled || report.currentPublishedVersionId || report.currentDraftVersionId)
                  && <Tag color={report.enabled ? 'green' : 'default'}>{installed ? '本地：' : ''}{report.enabled ? '已启用' : '已归档'}</Tag>}
              </Space>
            },
            {
              key: 'versions',
              label: '版本记录',
              children: errorMessage ? <Alert type="error" showIcon message={errorMessage} action={<Button onClick={onRetry}>重试</Button>} />
                : loading ? <Space role="status"><Spin size="small" />正在读取版本…</Space> : (
                <VersionList
                  report={report}
                  versions={versions}
                  onEditDraft={onEditDraft}
                  onViewPublishedDesign={onViewPublishedDesign}
                />
              )
            }
          ]}
        />
      )}
      {(loading || pagination) && <ConsolePagination loading={loading} {...pagination} hideOnSinglePage size="small" pageSize={20} showSizeChanger={false}
        showTotal={total => `共 ${total} 条`} style={{ marginTop: 16 }} />}
    </Drawer>
  );
}

function VersionList({
  report,
  versions,
  onEditDraft,
  onViewPublishedDesign
}: {
  report: ReportDefinitionSummary;
  versions: ReportVersionSummary[];
  onEditDraft?: (report: ReportDefinitionSummary, version: ReportVersionSummary) => void;
  onViewPublishedDesign?: (report: ReportDefinitionSummary, version: ReportVersionSummary) => void;
}) {
  if (versions.length === 0) return <>无</>;
  return (
    <Space direction="vertical" size={6} style={{ width: '100%' }}>
      {versions.map((version) => {
        const isCurrentDraft = version.status === 'DRAFT' && version.id === report.currentDraftVersionId;
        const isCurrentPublished = version.status === 'PUBLISHED' && version.id === report.currentPublishedVersionId;
        return (
          <Space key={version.id} wrap style={{ width: '100%', justifyContent: 'space-between' }}>
            <Space size={6}>
              <Typography.Text>版本 {version.revisionNo}</Typography.Text>
              <Tag color={reportVersionStatusColor(version.status)}>{reportVersionStatusLabel(version.status)}</Tag>
            </Space>
            {report.enabled && isCurrentDraft && onEditDraft !== undefined ? (
              <Button type="link" size="small" onClick={() => onEditDraft(report, version)}>继续编辑</Button>
            ) : null}
            {report.enabled && isCurrentPublished && onViewPublishedDesign !== undefined ? (
              <Button type="link" size="small" onClick={() => onViewPublishedDesign(report, version)}>查看设计</Button>
            ) : null}
          </Space>
        );
      })}
    </Space>
  );
}
