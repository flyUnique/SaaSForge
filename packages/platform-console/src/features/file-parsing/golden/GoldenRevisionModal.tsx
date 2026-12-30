import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import {
  Alert,
  Button,
  Collapse,
  Descriptions,
  Modal,
  Space,
  Tag,
  Typography
} from 'antd';
import { useCallback } from 'react';
import type { FileParseDebugRevision } from '../../../entities/file-parsing/debugTypes';
import {
  getFileParseDebugExpected,
  getFileParseDebugRevisionLifecycle,
  retireFileParseDebugRevision
} from '../../../shared/api/fileParsingApi';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { QueryFeedback, MutationFeedback } from './GoldenFeedback';
import { useGoldenQuery } from './useGoldenQuery';
import { useGoldenMutation } from './useGoldenMutation';
export function GoldenRevisionModal({
  revision,
  canManage,
  canExecute,
  onClose,
  onChanged,
  onSelectRevision,
  onOpenRevision,
  onForbidden
}: {
  revision: FileParseDebugRevision;
  canManage: boolean;
  canExecute: boolean;
  onClose: () => void;
  onChanged: () => void;
  onSelectRevision: (revision: FileParseDebugRevision) => void;
  onOpenRevision?: (revision: FileParseDebugRevision) => void;
  onForbidden?: () => void;
}) {
  const lifecycle = useGoldenQuery(
    revision.revisionId,
    useCallback(
      (signal) =>
        getFileParseDebugRevisionLifecycle(revision.revisionId, signal),
      [revision.revisionId]
    ),
    onForbidden
  );
  useOverlayFocusRestore();
  const expected = useGoldenQuery(
    revision.revisionId,
    useCallback(
      (signal) => getFileParseDebugExpected(revision.revisionId, signal),
      [revision.revisionId]
    ),
    onForbidden
  );
  const mutation = useGoldenMutation(onForbidden),
    state = lifecycle.data;
  return (
    <Modal
      className="golden-management-modal"
      open
      title={`样本版本 v${revision.revisionNo}`}
      width="min(880px, calc(100vw - 24px))"
      onCancel={() => {
        if (!mutation.pending) onClose();
      }}
      closable={!mutation.pending}
      keyboard={!mutation.pending}
      maskClosable={!mutation.pending}
      footer={
        <Button disabled={mutation.pending} onClick={onClose}>
          关闭
        </Button>
      }
    >
      <Space direction="vertical" style={{ width: '100%' }}>
        <QueryFeedback query={lifecycle} />
        <QueryFeedback query={expected} />
        {state && (
          <Space wrap>
            <Tag color={state.isRetired ? 'default' : 'green'}>
              {state.isRetired ? '已退役' : '可使用'}
            </Tag>
            {state.isCurrent && <Tag>当前版本</Tag>}
            {state.caseArchived && (
              <Alert type="warning" message="所属样本已归档" />
            )}
          </Space>
        )}
        {state?.isCurrent && !state.caseArchived && (
          <Alert type="info" showIcon message="当前版本不能单独退役，请在样本详情中归档样本。" />
        )}
        <Descriptions
          size="small"
          column={1}
          items={[
            {
              key: 'revision',
              label: '版本编号',
              children: revision.revisionId
            },
            {
              key: 'source',
              label: '来源请求',
              children: revision.source.sourceRequestId
            },
            {
              key: 'time',
              label: '创建时间',
              children: formatDateTime(revision.actionAt)
            }
          ]}
        />
        <Typography.Title level={5}>预期结果</Typography.Title>
        {expected.data && (
          <pre className="golden-literal">{expected.data.literal}</pre>
        )}
        <Collapse
          items={[
            {
              key: 'details',
              label: '来源、断言与内容摘要',
              children: (
                <Space direction="vertical" style={{ width: '100%' }}>
                  {revision.source.roots.map((root, index) => (
                    <Typography.Paragraph key={index}>
                      {root.rootCode ?? '未命名 ROOT'} · 分组{' '}
                      {root.groupId ?? '—'} · 页{' '}
                      {root.pageArtifactIds.join(', ') || '—'} ·{' '}
                      {root.replayArtifactIds.length
                        ? `回放 ${root.replayArtifactIds.join(', ')}`
                        : '未选择回放'}
                    </Typography.Paragraph>
                  ))}
                  <Typography.Text>
                    来源摘要 {revision.sourceDigest}
                  </Typography.Text>
                  <Typography.Text>
                    预期结果摘要 {revision.expectedDigest}
                  </Typography.Text>
                  <pre className="golden-literal">
                    {JSON.stringify(revision.assertions, null, 2)}
                  </pre>
                </Space>
              )
            }
          ]}
        />
        <MutationFeedback mutation={mutation} />
        <Space wrap>
          {onOpenRevision && (
            <Button
              disabled={mutation.pending}
              onClick={() => onOpenRevision(revision)}
            >
              在工作区查看
            </Button>
          )}
          {canExecute && (
            <Button
              type="primary"
              disabled={
                !state ||
                state.isRetired ||
                state.caseArchived ||
                mutation.pending
              }
              onClick={() => onSelectRevision(revision)}
            >
              加入运行选择
            </Button>
          )}
          {canManage && (
            <ActionPopconfirm
              disabled={!state || state.isRetired || state.caseArchived || state.isCurrent}
              title="确认退役此版本？"
              description="历史内容会保留，退役后不能用于新运行。"
              okText="确认退役"
              cancelText="取消"
              onConfirm={() =>
                state &&
                mutation.execute(
                  (signal) =>
                    retireFileParseDebugRevision(
                      revision.revisionId,
                      state.caseVersion,
                      signal
                    ),
                  () => {
                    lifecycle.reload();
                    onChanged();
                  }
                )
              }
            >
              <Button
                danger
                loading={mutation.pending}
                disabled={!state || state.isRetired || state.caseArchived || state.isCurrent}
              >
                退役版本
              </Button>
            </ActionPopconfirm>
          )}
        </Space>
      </Space>
    </Modal>
  );
}
