import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { Button, Descriptions, Empty, Space, Tag } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { ColumnsType } from 'antd/es/table';
import type {
  FileParseDebugCase,
  FileParseDebugRevision
} from '../../../entities/file-parsing/debugTypes';
import {
  archiveFileParseDebugCase,
  getFileParseDebugCase,
  listFileParseDebugRevisions
} from '../../../shared/api/fileParsingApi';
import type { DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { GoldenCaseFormModal } from './GoldenCaseFormModal';
import { GoldenRevisionModal } from './GoldenRevisionModal';
import { GoldenFormModal } from './GoldenFormModal';
import {
  GoldenRevisionForm,
  type GoldenRevisionFormHandle,
  type GoldenRevisionFormState
} from './GoldenRevisionForm';
import { GoldenCaseTags, type GoldenFormState } from './GoldenManagementPresentation';
import { MutationFeedback, QueryFeedback } from './GoldenFeedback';
import { useGoldenMutation } from './useGoldenMutation';
import { useGoldenQuery } from './useGoldenQuery';
export function GoldenCaseDetailDrawer({
  caseId,
  canManage,
  canExecute,
  canBrowseProduction,
  onClose,
  returnFocusTo,
  onChanged,
  onSelectRevision,
  onOpenRevision,
  onForbidden,
  onFormStateChange
}: {
  caseId: string;
  canManage: boolean;
  canExecute: boolean;
  canBrowseProduction?: boolean;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onChanged: () => void;
  onSelectRevision: (revision: FileParseDebugRevision) => void;
  onOpenRevision?: (revision: FileParseDebugRevision) => void;
  onForbidden?: () => void;
  onFormStateChange?: (state: GoldenFormState) => void;
}) {
  const query = useGoldenQuery(
    caseId,
    useCallback((signal) => getFileParseDebugCase(caseId, signal), [caseId]),
    onForbidden
  );
  const revisions = useGoldenQuery(
    caseId,
    useCallback(
      (signal) => listFileParseDebugRevisions(caseId, signal),
      [caseId]
    ),
    onForbidden
  );
  const [snapshot, setSnapshot] = useState<FileParseDebugCase>();
  useEffect(() => {
    if (query.data) setSnapshot(query.data);
  }, [query.data]);
  const [form, setForm] = useState<'edit' | 'append'>(),
    [revision, setRevision] = useState<FileParseDebugRevision>();
  const [formState, setFormState] = useState<GoldenFormState>({
    dirty: false,
    pending: false
  });
  const mutation = useGoldenMutation(onForbidden);
  const refresh = () => {
    query.reload();
    revisions.reload();
    onChanged();
  };
  const notify = (state: GoldenFormState) => {
    setFormState((current) =>
      current.dirty === state.dirty && current.pending === state.pending
        ? current
        : state
    );
    onFormStateChange?.(state);
  };
  const blocked =
    formState.pending || mutation.pending || Boolean(form) || Boolean(revision);
  const unavailable = query.loading || Boolean(query.error);
  const columns: ColumnsType<FileParseDebugRevision> = [
    {
      title: '版本',
      dataIndex: 'revisionNo',
      width: 100,
      render: (value) => `v${value}`
    },
    { title: '版本编号', dataIndex: 'revisionId', width: 190 },
    {
      title: '状态', key: 'status',
      width: 110,
      render: (_, row) =>
        row.revisionId === snapshot?.currentRevisionId ? (
          <Tag color="blue">当前版本</Tag>
        ) : (
          '历史版本'
        )
    },
    {
      title: '创建时间',
      dataIndex: 'actionAt',
      width: 180,
      render: formatDateTime
    },
    {
      title: '操作', key: 'actions',
      width: 100,
      render: (_, row) => (
        <Button
          type="link"
          size="small"
          aria-label={`查看样本版本 ${row.revisionNo}`}
          onClick={() => setRevision(row)}
        >
          查看
        </Button>
      )
    }
  ];
  return (
    <>
      <DetailDrawer
        className="golden-management-detail"
        returnFocusTo={returnFocusTo}
        open
        title={`样本详情 · ${snapshot?.code ?? caseId}`}
        width="min(1000px, calc(100vw - 24px))"
        onClose={() => {
          if (!blocked) onClose();
        }}
        closable={!blocked}
        keyboard={!blocked}
        maskClosable={!blocked}
      >
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <QueryFeedback query={query} />
          {snapshot && (
            <>
              <Descriptions
                size="small"
                column={{ xs: 1, sm: 2 }}
                items={[
                  { key: 'code', label: '样本编码', children: snapshot.code },
                  {
                    key: 'state',
                    label: '状态',
                    children: (
                      <Tag color={snapshot.archived ? 'default' : 'green'}>
                        {snapshot.archived ? '已归档' : '可使用'}
                      </Tag>
                    )
                  },
                  {
                    key: 'desc',
                    label: '说明',
                    children: snapshot.description || '—'
                  },
                  {
                    key: 'tags',
                    label: '标签',
                    children: <GoldenCaseTags tags={snapshot.tags} />
                  },
                  {
                    key: 'time',
                    label: '更新时间',
                    children: formatDateTime(snapshot.updatedAt)
                  },
                  {
                    key: 'current',
                    label: '当前版本编号',
                    children: snapshot.currentRevisionId ?? '—'
                  }
                ]}
              />
              {canManage && (
                <Space wrap>
                  <Button
                    onClick={() => setForm('edit')}
                    disabled={
                      snapshot.archived || unavailable || mutation.pending
                    }
                  >
                    编辑样本
                  </Button>
                  <Button
                    type="primary"
                    onClick={() => setForm('append')}
                    disabled={
                      snapshot.archived || unavailable || mutation.pending
                    }
                  >
                    追加版本
                  </Button>
                  <ActionPopconfirm
                    title="确认归档此样本？"
                    description="归档后不能继续创建版本或执行，历史数据会保留。"
                    okText="确认归档"
                    cancelText="取消"
                    onConfirm={() =>
                      mutation.execute(
                        (signal) =>
                          archiveFileParseDebugCase(
                            caseId,
                            snapshot.versionNo,
                            signal
                          ),
                        refresh
                      )
                    }
                  >
                    <Button
                      danger
                      disabled={
                        snapshot.archived || unavailable || mutation.pending
                      }
                      loading={mutation.pending}
                    >
                      归档样本
                    </Button>
                  </ActionPopconfirm>
                </Space>
              )}
            </>
          )}
          <MutationFeedback mutation={mutation} />
          <DataTableShell
            recordLayout={{ title: 'revisionNo', showTitleLabel: true, status: 'status' }}
            key="case-revisions"
            title="样本版本"
            ariaLabel="样本版本列表"
            toolbar={
              <Button
                onClick={() => {
                  query.reload();
                  revisions.reload();
                }}
                loading={query.loading || revisions.loading}
              >
                刷新
              </Button>
            }
            columns={columns}
            dataSource={(revisions.data ?? []).map((row) => ({
              ...row,
              id: row.revisionId
            }))}
            loading={revisions.loading}
            error={revisions.error}
            onRetry={revisions.reload}
            emptyText={<Empty description="尚无 Golden 版本" />}
          />
        </Space>
      </DetailDrawer>
      {snapshot && canManage && form === 'edit' && (
        <GoldenCaseFormModal
          item={snapshot}
          readPending={unavailable}
          onReload={query.reload}
          onSaved={(updated) => {
            // The response includes the committed metadata and version. Keep the
            // editing action available while the parent list catches up.
            setSnapshot(updated);
            setForm(undefined);
            onChanged();
          }}
          onClose={() => setForm(undefined)}
          onForbidden={onForbidden}
          onFormStateChange={notify}
        />
      )}
      {snapshot && canManage && form === 'append' && (
        <AppendRevisionModal
          item={snapshot}
          disabled={unavailable}
          canBrowseProduction={canBrowseProduction}
          onReload={query.reload}
          onClose={() => setForm(undefined)}
          onAppended={(row) => {
            setForm(undefined);
            setRevision(row);
            refresh();
          }}
          onForbidden={onForbidden}
          onFormStateChange={notify}
        />
      )}
      {revision && (
        <GoldenRevisionModal
          key={revision.revisionId}
          revision={revision}
          canManage={canManage}
          canExecute={canExecute}
          onClose={() => setRevision(undefined)}
          onChanged={refresh}
          onSelectRevision={(row) => {
            onClose();
            onSelectRevision(row);
          }}
          onOpenRevision={
            onOpenRevision
              ? (row) => {
                  onClose();
                  onOpenRevision(row);
                }
              : undefined
          }
          onForbidden={onForbidden}
        />
      )}
    </>
  );
}
function AppendRevisionModal({
  item,
  disabled,
  canBrowseProduction,
  onReload,
  onClose,
  onAppended,
  onForbidden,
  onFormStateChange
}: {
  item: FileParseDebugCase;
  disabled: boolean;
  canBrowseProduction?: boolean;
  onReload: () => void;
  onClose: () => void;
  onAppended: (row: FileParseDebugRevision) => void;
  onForbidden?: () => void;
  onFormStateChange?: (state: GoldenFormState) => void;
}) {
  const form = useRef<GoldenRevisionFormHandle>(null),
    [state, setState] = useState<GoldenRevisionFormState>({
      dirty: false,
      pending: false,
      canSubmit: false
    });
  return (
    <GoldenFormModal
      title={`追加样本版本 · ${item.code}`}
      width="min(920px, calc(100vw - 24px))"
      dirty={state.dirty}
      pending={state.pending}
      onClose={onClose}
      onFormStateChange={onFormStateChange}
      onOk={() => form.current?.submit()}
      okText="保存新版本"
      cancelText="取消"
      okButtonProps={{ disabled: !state.canSubmit }}
    >
      <GoldenRevisionForm
        ref={form}
        item={item}
        disabled={disabled}
        canBrowseProduction={canBrowseProduction}
        onAppended={onAppended}
        onReloadCase={onReload}
        onForbidden={onForbidden}
        renderActions={false}
        onStateChange={setState}
      />
      <Button type="link" disabled={state.pending} onClick={onReload}>
        刷新样本版本，保留草稿
      </Button>
    </GoldenFormModal>
  );
}
