import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Space, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useRef, useState } from 'react';
import type {
  FileParseDebugCase,
  FileParseDebugRevision
} from '../../../entities/file-parsing/debugTypes';
import { listFileParseDebugCases } from '../../../shared/api/fileParsingApi';
import { useFeedback } from '../../../shared/design/useFeedback';
import type { DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { useDrawerFocusReturn } from '../../../shared/hooks/useDrawerFocusReturn';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { GoldenCaseFormModal } from './GoldenCaseFormModal';
import { GoldenCaseDetailDrawer } from './GoldenCaseDetailDrawer';
import {
  GoldenCaseTags,
  GoldenListPagination,
  type GoldenFormState
} from './GoldenManagementPresentation';
import { useGoldenQuery } from './useGoldenQuery';
export type GoldenCasesProps = {
  canBrowseProduction?: boolean;
  canRead: boolean;
  canManage: boolean;
  canExecute?: boolean;
  onSelectRevision: (revision: FileParseDebugRevision, returnToSample: DrawerFocusReturnTarget) => void;
  onOpenRevision?: (revision: FileParseDebugRevision) => void;
  onForbidden?: () => void;
  onFormStateChange?: (state: GoldenFormState) => void;
};
export function GoldenCases({
  canBrowseProduction,
  canRead,
  canManage,
  canExecute = true,
  onSelectRevision,
  onOpenRevision,
  onForbidden,
  onFormStateChange
}: GoldenCasesProps) {
  const { message } = useFeedback();
  const [page, setPage] = useState({ offset: 0, limit: 20 }),
    [caseId, setCaseId] = useState<string>(),
    [creating, setCreating] = useState(false);
  const query = useGoldenQuery(
    canRead ? `cases:${page.offset}:${page.limit}` : null,
    useCallback((signal) => listFileParseDebugCases(page, signal), [page]),
    onForbidden
  );
  const region = useRef<HTMLDivElement>(null);
  const origin = useRef<string>();
  const buttons = useRef(new Map<string, HTMLElement>());
  const focus = useDrawerFocusReturn(Boolean(caseId), () =>
    buttons.current.get(origin.current ?? '') ?? region.current
  );
  const columns: ColumnsType<FileParseDebugCase> = [
    { title: '样本编码', dataIndex: 'code', width: 180, fixed: 'left' },
    {
      title: '说明',
      dataIndex: 'description',
      width: 260,
      ellipsis: true,
      render: (value) => value || '—'
    },
    {
      title: '标签',
      dataIndex: 'tags',
      width: 180,
      render: (tags: string[]) => <GoldenCaseTags tags={tags} />
    },
    {
      title: '状态',
      dataIndex: 'archived',
      width: 100,
      render: (value) => (
        <Tag color={value ? 'default' : 'green'}>
          {value ? '已归档' : '可使用'}
        </Tag>
      )
    },
    {
      title: '当前版本编号',
      dataIndex: 'currentRevisionId',
      width: 190,
      render: (value) => value ?? '—'
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 180,
      render: formatDateTime
    },
    {
      title: '操作', key: 'actions',
      width: 90,
      fixed: 'right',
      render: (_, row) => (
        <Button
          type="link"
          size="small"
          aria-label={`查看样本 ${row.code}`}
          ref={button => {
            if (button) buttons.current.set(row.caseId, button);
            else buttons.current.delete(row.caseId);
          }}
          onClick={(event) => {
            origin.current = row.caseId;
            focus.captureOpener(event.currentTarget);
            setCaseId(row.caseId);
          }}
        >
          查看
        </Button>
      )
    }
  ];
  const toolbar = (
    <Space wrap>
      {canRead && (
        <Button
          aria-label="刷新样本列表"
          icon={<ReloadOutlined />}
          loading={query.loading}
          onClick={query.reload}
        >
          刷新
        </Button>
      )}
      {canManage && (
        <Button
          aria-label="新建样本"
          type="primary"
          icon={<PlusOutlined />}
          onClick={event => {
            origin.current = undefined;
            focus.captureOpener(event.currentTarget);
            setCreating(true);
          }}
        >
          新建样本
        </Button>
      )}
    </Space>
  );
  return (
    <Space
      direction="vertical"
      size={16}
      style={{ width: '100%', minWidth: 0 }}
    >
      {canRead ? (
        <>
          <DataTableShell
            recordLayout={{ title: 'code', status: 'archived', fields: ['description', 'updatedAt'] }}
            title="样本库"
            ariaLabel="Golden 样本库"
            regionRef={region}
            toolbar={toolbar}
            columns={columns}
            dataSource={(query.data ?? []).map((row) => ({
              ...row,
              id: row.caseId
            }))}
            loading={query.loading}
            error={query.error}
            onRetry={query.reload}
            emptyText="本页暂无可见样本"
          />
          <GoldenListPagination
            label="样本库"
            {...page}
            count={query.data?.length ?? 0}
            loading={query.loading}
            onChange={(offset, limit) => setPage({ offset, limit })}
          />
        </>
      ) : (
        <>
          <div>{toolbar}</div>
          <Alert
            type="info"
            message="读取样本和版本需要调试结果读取权限；仍可使用已授权的创建操作。"
          />
        </>
      )}
      {creating && canManage && (
        <GoldenCaseFormModal
          onForbidden={onForbidden}
          onFormStateChange={onFormStateChange}
          onSaved={(item) => {
            setCreating(false);
            message.success(`已创建样本 ${item.code}`);
            if (canRead) setCaseId(item.caseId);
            query.reload();
          }}
          onClose={() => setCreating(false)}
        />
      )}
      {caseId && canRead && (
        <GoldenCaseDetailDrawer
          key={caseId}
          returnFocusTo={focus.returnFocusTo}
          caseId={caseId}
          canManage={canManage}
          canExecute={canExecute}
          canBrowseProduction={canBrowseProduction}
          onClose={() => setCaseId(undefined)}
          onChanged={query.reload}
          onSelectRevision={revision => onSelectRevision(revision, focus.returnFocusTo)}
          onOpenRevision={onOpenRevision}
          onForbidden={onForbidden}
          onFormStateChange={onFormStateChange}
        />
      )}
    </Space>
  );
}
