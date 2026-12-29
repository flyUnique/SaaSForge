import { Alert, Button, Empty, Space, Spin, Tag, Typography } from 'antd';
import { useLayoutEffect, useRef } from 'react';

import { DEFAULT_PAGE_SIZE, type PageResult } from '../../../shared/api/pageTypes';
import type { ReportVersionSummary } from '../../../shared/api/reportingApi';
import { ConsolePagination } from '../../../shared/design/ConsolePagination';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { useActionGroupFocus } from '../../../shared/hooks/useActionGroupFocus';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { reportVersionActionLabel, reportVersionStatusColor, reportVersionStatusLabel } from './reportVersionPresentation';

export function ReportVersionHistoryDrawer({
  open, loading, error, page, currentVersionId, canWrite, onClose, onPage, onOpenVersion
}: {
  open: boolean;
  loading: boolean;
  error?: string;
  page?: PageResult<ReportVersionSummary>;
  currentVersionId: string;
  canWrite: boolean;
  onClose: () => void;
  onPage: (pageNo?: number) => void;
  onOpenVersion: (version: ReportVersionSummary) => void;
}) {
  const actions = useActionGroupFocus(loading);
  const retry = useRef<HTMLButtonElement>(null);
  const warning = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    if (open && error && !loading) focusDrawerResult(retry.current ?? warning.current);
  }, [open, error, loading]);

  return (
    <DetailDrawer title="版本历史" open={open} onClose={onClose} width={520} destroyOnHidden
      extra={<Button size="small" loading={loading} onClick={() => onPage()}>刷新</Button>}>
      <div {...actions.group} aria-busy={loading}>
        {error && <div ref={warning} tabIndex={-1} style={{ marginBottom: 12 }}>
          <Alert type="warning" showIcon message={error} action={!page &&
            <Button ref={retry} size="small" onClick={(event) => {
              actions.remember(event.currentTarget);
              actions.focusResult(() => retry.current ?? actions.group.ref.current?.querySelector<HTMLElement>(
                '.ant-pagination-item-active, .report-designer-version-history-item button:enabled'
              ));
              onPage();
            }}>重试</Button>} />
        </div>}
        {!page && loading && <Space role="status"><Spin size="small" />正在读取版本…</Space>}
        {page && (page.items.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无版本记录" />
        ) : (
          <div className="report-designer-version-history-list">
            {page.items.map((version) => {
              const isCurrent = version.id === currentVersionId;
              const action = !canWrite && version.status === 'DRAFT' ? '查看草稿' : reportVersionActionLabel(version.status);
              return (
                <div className="report-designer-version-history-item" key={version.id}>
                  <div className="report-designer-version-history-meta">
                    <Space size={6} wrap>
                      <Typography.Text strong>版本 {version.revisionNo}</Typography.Text>
                      <Tag color={reportVersionStatusColor(version.status)}>{reportVersionStatusLabel(version.status)}</Tag>
                    </Space>
                    <Typography.Text type="secondary">行版本 {version.versionNo}</Typography.Text>
                  </div>
                  <Button type="link" size="small" disabled={isCurrent || loading}
                    onClick={() => onOpenVersion(version)}>
                    {isCurrent ? '当前正在查看' : action}
                  </Button>
                </div>
              );
            })}
          </div>
        ))}
        <ConsolePagination current={page?.pageNo} total={page?.total} onChange={onPage}
          loading={loading} disabled={loading} hideOnSinglePage size="small" pageSize={DEFAULT_PAGE_SIZE}
          showSizeChanger={false} showTotal={total => `共 ${total} 条`} style={{ marginTop: 16 }} />
      </div>
    </DetailDrawer>
  );
}
