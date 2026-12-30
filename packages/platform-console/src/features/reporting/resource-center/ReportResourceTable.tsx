import { CopyableText } from '../../../shared/design/CopyableText';
import { ClockCircleOutlined, EditOutlined, FileExcelOutlined, FileTextOutlined, MoreOutlined, PlayCircleOutlined, SearchOutlined } from '@ant-design/icons';
import { Alert, Button, Form, Input, Popover, Select, Space, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode } from 'react';

import type { ReportDefinitionSummary, ReportListQuery } from '../../../entities/reporting/definitionTypes';
import type { PageResult } from '../../../shared/api/pageTypes';
import { captureOverlayOpener } from '../../../shared/hooks/useOverlayFocusRestore';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { focusOverlayButtonOnMouseDown } from '../../../shared/utils/overlayFocus';
import { getPopupContainer } from '../../../shared/utils/popupContainer';
import { AnalyticsEmptyState } from '../../bi/workspace/AnalyticsEmptyState';
import { InstalledResourceState } from '../../installed-resources/InstalledResourceState';
import { useInstalledResources } from '../../installed-resources/useInstalledResources';
import { useReleaseScopes } from '../../metadata-release/useReleaseScopes';
import { usePermission } from '../../permissions/usePermission';
import { ReportFilters, ReportRow, ReportTable, RowActions } from '../management/ReportListLayout';
import { useReportList, type ReportListControls } from '../management/useReportList';

type ReportResourceTableProps = ReportListControls<ReportListQuery> & {
  loadReports: (query: ReportListQuery) => Promise<PageResult<ReportDefinitionSummary>>;
  onDetail: (report: ReportDefinitionSummary) => void;
  onDesign: (report: ReportDefinitionSummary) => void;
  onDraft?: (report: ReportDefinitionSummary) => void;
  onViewer: (report: ReportDefinitionSummary) => void;
  onSchedules: (report: ReportDefinitionSummary) => void;
  onExecutions?: (report: ReportDefinitionSummary) => void;
  onSnapshots?: (report: ReportDefinitionSummary) => void;
  onPromote?: (report: ReportDefinitionSummary) => void;
  onVersions?: (report: ReportDefinitionSummary) => void;
  onArchive: (report: ReportDefinitionSummary) => Promise<void>;
  onEnable: (report: ReportDefinitionSummary) => Promise<void>;
  archiveRunningKey?: string;
  enableRunningKey?: string;
  toolbar?: ReactNode;
  alert?: ReactNode;
};

export function ReportResourceTable({
  loadReports, onDetail, onDesign, onDraft, onViewer, onSchedules, onExecutions, onSnapshots, onPromote, onVersions,
  onArchive, onEnable, archiveRunningKey, enableRunningKey, toolbar, alert, ...controls
}: ReportResourceTableProps) {
  const canWrite = usePermission(['report:definition:write']);
  const canExecute = usePermission(['report:execution:run', 'report:snapshot:view'], 'all');
  const canSchedule = usePermission(['report:execution:read']);
  const canPublish = usePermission(['report:definition:publish']);
  const releaseScopes = useReleaseScopes();
  const canPromote = usePermission(['metadata-release:bundle:read', 'metadata-release:bundle:write',
    'metadata-release:bundle:push', 'metadata-release:target:read'], 'all') && releaseScopes.bundles && releaseScopes.targets;
  const { statuses: installed, error: installationError, load: loadInstalled } = useInstalledResources('REPORT_VERSION');
  const readInstallations = useCallback((items: ReportDefinitionSummary[]) =>
    loadInstalled(items.map(item => item.id)), [loadInstalled]);
  const { query, table, apply, reload } = useReportList(loadReports, '报表', controls, readInstallations);
  const [keyword, setKeyword] = useState(query.keyword);
  const [enabled, setEnabled] = useState(query.enabled);
  const filtered = Boolean(query.keyword || query.enabled !== undefined);
  useEffect(() => {
    setKeyword(query.keyword);
    setEnabled(query.enabled);
  }, [query.keyword, query.enabled]);

  function reset() {
    setKeyword(undefined);
    setEnabled(undefined);
    apply({});
  }

  function status(report: ReportDefinitionSummary) {
    const installation = installed[report.id];
    return <Space direction="vertical" size={4}>
      {installation && <InstalledResourceState status={installation} report />}
      {(!installation || report.enabled || report.currentPublishedVersionId || report.currentDraftVersionId)
        && <Tag color={report.enabled ? 'green' : 'default'}>{installation ? '本地：' : ''}{report.enabled ? '已启用' : '已归档'}</Tag>}
    </Space>;
  }

  function version(report: ReportDefinitionSummary) {
    const id = report.currentPublishedVersionId;
    return <Space size={[8, 4]} wrap>
      {id ? <CopyableText label="版本 ID" value={id}>{`版本 ID ${id}`}</CopyableText>
        : <Tag>{installed[report.id] ? '无本地发布版本' : '未发布'}</Tag>}
      {report.enabled && report.currentDraftVersionId && (id && onDraft && canWrite
        ? <Button type="text" size="small" className="report-draft-link" onClick={() => onDraft(report)}>编辑草稿</Button>
        : <Tag color="gold">草稿</Tag>)}
    </Space>;
  }

  function actions(report: ReportDefinitionSummary) {
    const installation = installed[report.id];
    const local = !installation || !!report.currentPublishedVersionId || !!report.currentDraftVersionId;
    const canRun = installation?.managed || (report.enabled && !!report.currentPublishedVersionId);
    const schedule = report.enabled && local && canSchedule;
    const promote = report.enabled && local && canPromote && !!report.currentPublishedVersionId && onPromote;
    const publish = local && canPublish;
    return <RowActions>
      {canRun && canExecute && <Button size="small" icon={<PlayCircleOutlined aria-hidden />} onClick={() => onViewer(report)}>运行</Button>}
      {local && report.enabled && <Tooltip title={report.currentPublishedVersionId ? '查看当前发布版本的设计' : '打开草稿设计器'}>
        <Button type="link" size="small" icon={<EditOutlined aria-hidden />} onClick={() => onDesign(report)}>{installation ? '设计本地版本' : '设计'}</Button>
      </Tooltip>}
      {!local && <Typography.Text type="secondary">在发布中心管理</Typography.Text>}
      <Button type="link" size="small" onClick={() => onDetail(report)}>详情</Button>
      {onVersions && <Button type="link" size="small" onClick={() => onVersions(report)}>版本历史</Button>}
      {(onSnapshots || onExecutions || schedule || promote || publish) && <MoreActions>
        {onExecutions && <Button type="text" onClick={() => onExecutions(report)}>执行记录</Button>}
        {onSnapshots && <Button type="text" onClick={() => onSnapshots(report)}>快照记录</Button>}
        {schedule && <Button type="text" onClick={() => onSchedules(report)}>调度</Button>}
        {promote && <Button type="text" onClick={() => promote(report)}>跨环境发布</Button>}
        {publish && (report.enabled ? <Button type="text" danger loading={archiveRunningKey === `report:${report.id}`}
            disabled={Boolean(archiveRunningKey)} onClick={() => void onArchive(report)}>
            {installation ? '归档本地定义' : '归档'}
          </Button> : <Button type="text" loading={enableRunningKey === `enable:${report.id}`}
            disabled={Boolean(enableRunningKey) || installationError} onClick={() => void onEnable(report)}>
            {installation ? '启用本地定义' : '启用'}
          </Button>)}
      </MoreActions>}
    </RowActions>;
  }

  const columns: ColumnsType<ReportDefinitionSummary> = [
    {
      title: '报表', key: 'report',
      render: (_, report) => <div className="report-entry">
        <span className={`report-entry__icon${!report.enabled ? ' report-entry__icon--archived' : !report.currentPublishedVersionId ? ' report-entry__icon--draft' : ''}`} aria-hidden>
          {report.currentPublishedVersionId ? <FileExcelOutlined /> : <FileTextOutlined />}
        </span>
        <div className="report-entry__body">
          <strong>{report.name}</strong>
          <span className="report-row-subtitle">{report.code}</span>
          {report.description && <Typography.Text type="secondary" ellipsis={{ tooltip: report.description }}>{report.description}</Typography.Text>}
        </div>
      </div>
    },
    { title: '状态', width: 116, render: (_, report) => status(report) },
    { title: '发布版本与草稿', width: 210, render: (_, report) => version(report) },
    { title: '更新时间', width: 166, dataIndex: 'updatedAt', render: formatDateTime },
    { title: '操作', width: 350, render: (_, report) => actions(report) }
  ];

  return <div className="report-list">
    {alert}
    {installationError && <Alert type="warning" showIcon message="安装状态加载失败，当前仅显示本地状态"
      action={<Button size="small" onClick={() => void reload()}>重试</Button>} />}
    <ReportFilters active={filtered} compact submitText="查询" loading={table.loading} onReset={reset} onRefresh={reload}
      onApply={() => apply({ keyword: keyword?.trim(), enabled })}>
      <Form.Item className="report-search">
        <Input aria-label="报表编码或名称" prefix={<SearchOutlined aria-hidden />} placeholder="编码 / 名称" allowClear
          value={keyword ?? ''} onChange={event => setKeyword(event.target.value)} />
      </Form.Item>
      <Form.Item label="启用状态" htmlFor="report-enabled">
        <Select id="report-enabled" style={{ width: 152, maxWidth: '100%' }} value={enabled?.toString() ?? ''}
          onChange={value => setEnabled(value === '' ? undefined : value === 'true')}
          options={[{ label: '全部', value: '' }, { label: '已启用', value: 'true' }, { label: '已归档', value: 'false' }]} />
      </Form.Item>
    </ReportFilters>
    <ReportTable {...table} ariaLabel="报表" toolbar={toolbar} columns={columns} scrollX={1060}
      emptyText={<AnalyticsEmptyState kind={filtered ? 'filtered' : 'initial'} title="报表" onClearFilters={reset} />}
      mobileRow={report => <ReportRow title={report.name} status={status(report)} actions={actions(report)}>
        <span>{report.code}</span>{version(report)}
        <span><ClockCircleOutlined aria-hidden /> {formatDateTime(report.updatedAt)}</span>
      </ReportRow>} />
  </div>;
}

function MoreActions({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const panelId = useId();

  // The portal can mount after the trigger. Waiting for the animation loses
  // the first key and can override a choice already reached with Tab.
  const focusMenu = useCallback((panel: HTMLDivElement | null) => {
    if (!open || !panel) return;
    queueMicrotask(() => {
      const doc = panel.ownerDocument;
      if (!panel.isConnected || trigger.current?.getAttribute('aria-expanded') !== 'true') return;
      if (doc.activeElement !== trigger.current && doc.activeElement !== doc.body) return;
      panel.querySelector<HTMLButtonElement>('button:not(:disabled)')?.focus({ preventScroll: true });
    });
  }, [open]);

  useLayoutEffect(() => {
    const button = trigger.current;
    return () => {
      // A status filter can remove this row on refresh.
      if (button === document.activeElement) captureOverlayOpener(button)?.();
    };
  }, []);

  return <Popover trigger="click" placement="bottomRight" open={open} onOpenChange={setOpen}
    getPopupContainer={getPopupContainer}
    destroyOnHidden
    content={<div className="report-action-popover" ref={focusMenu} id={panelId} role="group" aria-label="更多报表操作"
      onMouseDown={focusOverlayButtonOnMouseDown}
      onClickCapture={event => {
        // A dialog must capture the persistent trigger before the menu item disappears.
        if (event.target instanceof Element && event.target.closest('button:not(:disabled)')) {
          trigger.current?.focus({ preventScroll: true });
        }
      }}
      onClick={() => setOpen(false)}
      onBlur={event => {
        const next = event.relatedTarget;
        if (next && next !== trigger.current && !event.currentTarget.contains(next)) setOpen(false);
      }}
      onKeyDown={event => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
          const buttons = [...event.currentTarget.querySelectorAll<HTMLButtonElement>('button:not(:disabled)')];
          const index = buttons.indexOf(event.target as HTMLButtonElement);
          event.preventDefault();
          buttons[(index + (event.key === 'ArrowDown' ? 1 : -1) + buttons.length) % buttons.length]?.focus();
        }
        if (event.key === 'Escape') {
          event.stopPropagation();
          setOpen(false);
          trigger.current?.focus();
        }
      }}>{children}</div>}>
    <Button ref={trigger} type="text" size="small" icon={<MoreOutlined aria-hidden />} aria-label="更多" aria-expanded={open} aria-controls={open ? panelId : undefined} />
  </Popover>;
}
