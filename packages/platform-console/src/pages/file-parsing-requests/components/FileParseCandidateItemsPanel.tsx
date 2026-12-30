import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { useActionGroupFocus } from '../../../shared/hooks/useActionGroupFocus';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';

import { Alert, Button, Card, Descriptions, Flex, Input, Space, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { ComponentRef, Key } from 'react';
import { useCallback, useEffect, useId, useRef, useState } from 'react';

import type {
  FileParseCandidateItem,
  FileParseCandidateItemDetail,
  FileParseCandidateItemState,
  FileParseRequestStatus
} from '../../../entities/file-parsing/types';
import {
  acceptFileParseCandidateItem,
  bulkDeleteFileParseCandidateItems,
  deleteFileParseCandidateItem,
  getFileParseCandidateItem,
  listFileParseCandidateItems,
  rejectFileParseCandidateItem
} from '../../../shared/api/fileParsingApi';
import { PermissionGate } from '../../../features/permissions/PermissionGate';
import { FileParseSafeSummary } from './FileParseSafeSummary';
import './FileParseCandidateItemsPanel.css';

const { TextArea } = Input;
const defaultReasonCode = 'MANUAL_REJECT';
const defaultReason = '人工拒绝候选项';
type ReviewField = 'code' | 'reason' | 'candidate';
const candidateStatePresentation: Record<FileParseCandidateItemState, { label: string; color?: string }> = {
  DRAFT: { label: '草稿' },
  READY: { label: '待审核', color: 'gold' },
  ACCEPTED: { label: '已接受', color: 'green' },
  REJECTED: { label: '已拒绝', color: 'red' },
  FAILED: { label: '失败', color: 'red' }
};

type FileParseCandidateItemsPanelProps = {
  requestId: string;
  requestStatus: FileParseRequestStatus;
  requestVersionNo?: string;
  canReadSensitive?: boolean;
  canReview?: boolean;
  canDelete?: boolean;
  onChanged?: () => void | Promise<void>;
  onPendingChange?: (pending: boolean) => void;
  onDirtyChange?: (dirty: boolean) => void;
};

export function FileParseCandidateItemsPanel(props: FileParseCandidateItemsPanelProps) {
  return <CandidateItemsOwner key={`${props.requestId}:${props.canReadSensitive ? 'sensitive' : 'summary'}`} {...props} />;
}

function CandidateItemsOwner({
  requestId,
  requestStatus,
  requestVersionNo,
  canReadSensitive = false,
  canReview = false,
  canDelete = false,
  onChanged,
  onPendingChange,
  onDirtyChange
}: FileParseCandidateItemsPanelProps) {
  const requests = useRequestEpoch();
  const mutations = useSubmissionLock();
  useEffect(() => onPendingChange?.(mutations.pending), [onPendingChange, mutations.pending]);
  useEffect(() => () => onPendingChange?.(false), [onPendingChange]);
  const { message, feedbackError, clearError } = usePageFeedback();
  const [items, setItems] = useState<FileParseCandidateItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState<string>();
  const [actionKey, setActionKey] = useState<string>();
  const detailFocus = useActionGroupFocus(Boolean(actionKey));
  const detailHeading = useRef<HTMLHeadingElement>(null);
  const detailHeadingId = useId();
  const [detail, setDetail] = useState<FileParseCandidateItemDetail | null>(null);
  const detailOwner = useRef<string>();
  const detailSelection = useRef(0);
  const [candidateEditor, setCandidateEditor] = useState('');
  const [rejectReasonCode, setRejectReasonCode] = useState(defaultReasonCode);
  const [rejectReason, setRejectReason] = useState(defaultReason);
  const reviewErrorId = useId();
  const [reviewError, setReviewError] = useState<{ field: ReviewField; message: string }>();
  const codeRef = useRef<ComponentRef<typeof Input>>(null);
  const reasonRef = useRef<ComponentRef<typeof Input>>(null);
  const editorRef = useRef<ComponentRef<typeof TextArea>>(null);
  const [selectedRowKeys, setSelectedRowKeys] = useState<Key[]>([]);
  const [itemsRefreshRevision, setItemsRefreshRevision] = useState(0);
  const itemsReadRevision = useRef(0);
  const itemsRead = useRef<Promise<void>>();
  const itemsRefreshWaiters = useRef<Array<() => void>>([]);
  const requestReviewable = requestStatus === 'CANDIDATE_READY' || requestStatus === 'PARTIALLY_READY';
  const showReviewActions = Boolean(detail?.state === 'READY' && canReview && requestReviewable
    && items.some((item) => item.candidateItemId === detail.candidateItemId && item.state === 'READY'));
  const showDeleteActions = canDelete && requestReviewable;
  const dirty = detail?.state === 'READY' && (
    candidateEditor !== stringifyJson(detail.candidate)
    || rejectReasonCode !== defaultReasonCode
    || rejectReason !== defaultReason
  );
  useEffect(() => onDirtyChange?.(dirty), [dirty, onDirtyChange]);
  useEffect(() => () => onDirtyChange?.(false), [onDirtyChange]);
  const review = useEditorInteraction({
    open: Boolean(detail), identity: detail?.candidateItemId, isDirty: () => dirty, onClose: clearDetail
  });

  function clearDetail() {
    detailOwner.current = undefined;
    requests.invalidate('detail');
    setDetail(null);
    setCandidateEditor('');
  }

  function removeItems(keys: Key[], action: () => Promise<void>) {
    if (detail && keys.includes(detail.candidateItemId)) void review.discard(() => void action());
    else void action();
  }

  const loadItems = useCallback(async (mounted?: () => boolean) => {
    const isCurrent = requests.begin('items');
    setLoading(true);
    setLoadError(undefined);
    try {
      const loaded = await listFileParseCandidateItems(requestId);
      if (isCurrent() && (!mounted || mounted())) {
        setItems(loaded);
        setSelectedRowKeys((keys) => keys.filter((key) => loaded.some((item) => item.candidateItemId === key)));
      }
    } catch (error: unknown) {
      if (isCurrent() && (!mounted || mounted())) {
        setLoadError(resolveErrorMessage(error, '候选项加载失败'));
      }
    } finally {
      if (isCurrent() && (!mounted || mounted())) {
        setLoading(false);
      }
    }
  }, [requestId, requests]);

  useEffect(() => {
    let mounted = true;
    const waiters = itemsRefreshWaiters.current.splice(0);
    const read = loadItems(() => mounted);
    itemsReadRevision.current += 1;
    itemsRead.current = read;
    void read.then(() => waiters.forEach(resolve => resolve()));
    return () => {
      mounted = false;
    };
  }, [loadItems, requestStatus, requestVersionNo, itemsRefreshRevision]);
  useEffect(() => () => {
    itemsRefreshWaiters.current.splice(0).forEach(resolve => resolve());
  }, []);

  async function refreshAfterMutation(isCurrent: () => boolean) {
    const revision = itemsReadRevision.current;
    try {
      await onChanged?.();
    } finally {
      if (isCurrent()) {
        // A parent status/version refresh and the fallback share the same Effect-owned read.
        if (itemsReadRevision.current !== revision) await itemsRead.current;
        else await new Promise<void>(resolve => {
          itemsRefreshWaiters.current.push(resolve);
          setItemsRefreshRevision(value => value + 1);
        });
      }
    }
  }

  async function loadDetail(item: FileParseCandidateItem) {
    const isCurrent = requests.begin('detail');
    clearError();
    if (detailOwner.current !== item.candidateItemId) {
      setDetail(null);
      setCandidateEditor('');
    }
    detailOwner.current = item.candidateItemId;
    detailSelection.current += 1;
    setActionKey(`detail:${item.candidateItemId}`);
    try {
      const loaded = await getFileParseCandidateItem(requestId, item.candidateItemId);
      if (!isCurrent()) return;
      detailFocus.focusResult(() => detailHeading.current);
      setDetail(loaded);
      setRejectReasonCode(defaultReasonCode);
      setRejectReason(defaultReason);
      setReviewError(undefined);
      setCandidateEditor(stringifyJson(loaded.candidate));
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '候选项敏感详情加载失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
  }

  function invalidField(field: ReviewField, message: string) {
    setReviewError({ field, message });
    const refs = { code: codeRef, reason: reasonRef, candidate: editorRef };
    refs[field].current?.focus();
  }

  function reviewInput(field: ReviewField) {
    const invalid = reviewError?.field === field;
    return {
      'aria-invalid': invalid,
      'aria-describedby': invalid ? reviewErrorId : undefined,
      status: invalid ? 'error' as const : undefined,
      onChange: (event: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => {
        if (invalid) setReviewError(undefined);
        const update = { code: setRejectReasonCode, reason: setRejectReason, candidate: setCandidateEditor };
        update[field](event.target.value);
      }
    };
  }

  async function acceptItem(trigger: HTMLElement) {
    return mutations.run(async () => {
    const isCurrent = requests.begin('mutation');
    const selection = detailSelection.current;
    if (!detail) {
      return;
    }
    let reviewedCandidate: unknown;
    try {
      reviewedCandidate = JSON.parse(candidateEditor);
    } catch {
      return invalidField('candidate', '候选项 JSON 无效');
    }
    if (!reviewedCandidate || typeof reviewedCandidate !== 'object' || Array.isArray(reviewedCandidate)) {
      return invalidField('candidate', '候选内容必须是 JSON 对象');
    }
    detailFocus.remember(trigger);
    setActionKey('accept-item');
    try {
      await acceptFileParseCandidateItem(requestId, detail.candidateItemId, {
        candidateItemVersionNo: detail.versionNo,
        candidateDigest: detail.candidateDigest,
        reviewedCandidate
      });
      if (!isCurrent()) return;
      message.success('已保存解析数据');
      if (detailOwner.current === detail.candidateItemId && detailSelection.current === selection) await loadDetail(detail);
      if (!isCurrent()) return;
      await refreshAfterMutation(isCurrent);
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '解析数据保存失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
    });
  }

  async function rejectItem(trigger: HTMLElement) {
    return mutations.run(async () => {
    const isCurrent = requests.begin('mutation');
    const selection = detailSelection.current;
    if (!detail) {
      return;
    }
    const normalizedReasonCode = rejectReasonCode.trim();
    const normalizedReason = rejectReason.trim();
    if (!normalizedReasonCode) return invalidField('code', '请输入拒绝原因编码');
    if (!normalizedReason) return invalidField('reason', '请输入拒绝原因');
    detailFocus.remember(trigger);
    setActionKey('reject-item');
    try {
      await rejectFileParseCandidateItem(requestId, detail.candidateItemId, {
        candidateItemVersionNo: detail.versionNo,
        candidateDigest: detail.candidateDigest,
        reasonCode: normalizedReasonCode,
        reason: normalizedReason
      });
      if (!isCurrent()) return;
      message.success('已拒绝候选项');
      if (detailOwner.current === detail.candidateItemId && detailSelection.current === selection) await loadDetail(detail);
      if (!isCurrent()) return;
      await refreshAfterMutation(isCurrent);
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '候选项拒绝失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
    });
  }

  async function deleteItem(item: FileParseCandidateItem) {
    return mutations.run(async () => {
    const isCurrent = requests.begin('mutation');
    setActionKey(`delete:${item.candidateItemId}`);
    try {
      const result = await deleteFileParseCandidateItem(requestId, item.candidateItemId, {
        candidateItemVersionNo: item.versionNo,
        candidateDigest: item.candidateDigest
      });
      if (!isCurrent()) return;
      reportDeleteResult(result);
      if (detailOwner.current === item.candidateItemId
        && [...result.deletedIds, ...result.skippedIds].includes(item.candidateItemId)) {
        clearDetail();
      }
      await refreshAfterMutation(isCurrent);
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '候选项删除失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
    });
  }

  async function bulkDeleteItems() {
    return mutations.run(async () => {
    const isCurrent = requests.begin('mutation');
    const selectedItems = selectedRowKeys
      .map((key) => items.find((item) => item.candidateItemId === key))
      .filter((item): item is FileParseCandidateItem => Boolean(item));
    if (selectedItems.length === 0) {
      if (!isCurrent()) return;
      message.warning('请先选择候选项');
      return;
    }
    setActionKey('bulk-delete');
    try {
      const result = await bulkDeleteFileParseCandidateItems(requestId, {
        items: selectedItems.map((item) => ({
          candidateItemId: item.candidateItemId,
          candidateItemVersionNo: item.versionNo,
          candidateDigest: item.candidateDigest
        }))
      });
      if (!isCurrent()) return;
      reportDeleteResult(result);
      if (detailOwner.current && [...result.deletedIds, ...result.skippedIds].includes(detailOwner.current)) {
        clearDetail();
      }
      setSelectedRowKeys([]);
      await refreshAfterMutation(isCurrent);
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '候选项批量删除失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
    });
  }

  function reportDeleteResult(result: Parameters<typeof deleteSummaryMessage>[0]) {
    const summary = deleteSummaryMessage(result);
    if (result.blockedItems.length) message.warning(summary);
    else message.success(summary);
  }

  const columns: ColumnsType<FileParseCandidateItem> = [
    {
      title: '候选项编码',
      dataIndex: 'itemCode',
      width: 160
    },
    {
      title: '状态',
      dataIndex: 'state',
      width: 120,
      render: (_, item) => (
        <Tag color={candidateStatePresentation[item.state].color}>{candidateStatePresentation[item.state].label}</Tag>
      )
    },
    {
      title: '分组 ID',
      dataIndex: 'groupId',
      width: 120,
      render: (value?: string) => value ?? '-'
    },
    {
      title: '质量分',
      dataIndex: 'qualityScore',
      width: 100,
      render: (value?: number) => value ?? '-'
    },
    {
      title: '问题数',
      dataIndex: 'issueCount',
      width: 90
    },
    {
      title: '安全摘要',
      dataIndex: 'safeSummary',
      render: (_, item) => <FileParseSafeSummary value={item.safeSummary} />
    },
    {
      title: '操作',
      key: 'actions',
      width: 160,
      render: (_, item) => canReadSensitive ? (
        <Space size={0}>
          <PermissionGate permissions={['file-parsing:request:read-sensitive']}>
            <Button
              type="link"
              size="small"
              loading={actionKey === `detail:${item.candidateItemId}`}
              onClick={({ currentTarget }) => void review.discard(() => {
                detailFocus.remember(currentTarget);
                void loadDetail(item);
              })}
            >
              加载敏感详情
            </Button>
          </PermissionGate>
          {showDeleteActions ? (
            <PermissionGate permissions={['file-parsing:request:delete-candidate-item']}>
              <Button
                danger
                type="link"
                size="small"
                loading={actionKey === `delete:${item.candidateItemId}`}
                onClick={() => removeItems([item.candidateItemId], () => deleteItem(item))}
              >
                删除候选项
              </Button>
            </PermissionGate>
          ) : null}
        </Space>
      ) : showDeleteActions ? (
        <PermissionGate permissions={['file-parsing:request:delete-candidate-item']}>
          <Button
            danger
            type="link"
            size="small"
            loading={actionKey === `delete:${item.candidateItemId}`}
            onClick={() => removeItems([item.candidateItemId], () => deleteItem(item))}
          >
            删除候选项
          </Button>
        </PermissionGate>
      ) : '-'
    }
  ];

  return <>{feedbackError}{(
    <Card {...detailFocus.group} size="small" title="候选项">
      <Space direction="vertical" size={12} style={{ width: '100%' }}>
        {showDeleteActions ? (
          <Space>
            <PermissionGate permissions={['file-parsing:request:delete-candidate-item']}>
              <Button
                danger
                loading={actionKey === 'bulk-delete'}
                onClick={() => removeItems(selectedRowKeys, bulkDeleteItems)}
              >
                批量删除
              </Button>
            </PermissionGate>
            <span style={{ color: '#64748b' }}>已选择 {selectedRowKeys.length} 项</span>
          </Space>
        ) : null}
        {loadError && <Alert showIcon type="error" message={loadError}
          action={<Button aria-label="重试加载候选项" onClick={() => void loadItems()}>重试</Button>} />}
        {!loadError && <ResponsiveTable
                         recordLayout={{ title: 'itemCode', status: 'state', fields: ['qualityScore', 'issueCount', 'safeSummary'] }}
          size="small"
          rowKey="candidateItemId"
          columns={columns}
          dataSource={items}
          loading={loading}
          rowSelection={showDeleteActions ? {
            getCheckboxProps: item => ({
              'aria-label': `选择候选项 ${item.itemCode}`,
              disabled: mutations.pending || loading
            }),
            selectedRowKeys,
            onChange: setSelectedRowKeys
          } : undefined}
          pagination={false}
          scroll={{ x: 980 }}
          locale={{ emptyText: loading ? <span role="status">正在加载候选项…</span> : undefined }}
        />}
        {!canReadSensitive ? (
          <Alert showIcon type="info" message="候选项敏感详情需要 read-sensitive 权限后手动加载。" />
        ) : null}
        {detail ? (
          <Card
            className="console-responsive-card"
            role="region"
            aria-labelledby={detailHeadingId}
            size="small"
            title={<h3 id={detailHeadingId} ref={detailHeading} tabIndex={-1} className="file-parse-candidate-review__heading">
              候选项敏感详情：{detail.itemCode}
            </h3>}
            extra={showReviewActions ? (
              <Flex wrap gap={8} className="file-parse-candidate-review__actions">
                <PermissionGate permissions={['file-parsing:request:review']}>
                  <Button
                    type="primary"
                    loading={actionKey === 'accept-item'}
                    onClick={({ currentTarget }) => void acceptItem(currentTarget)}
                  >
                    保存解析数据
                  </Button>
                </PermissionGate>
                <PermissionGate permissions={['file-parsing:request:review']}>
                  <Button
                    danger
                    loading={actionKey === 'reject-item'}
                    onClick={({ currentTarget }) => void rejectItem(currentTarget)}
                  >
                    拒绝候选项
                  </Button>
                </PermissionGate>
              </Flex>
            ) : null}
          >
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }}>
                <Descriptions.Item label="候选项 ID">{detail.candidateItemId}</Descriptions.Item>
                <Descriptions.Item label="版本号">{detail.versionNo}</Descriptions.Item>
                <Descriptions.Item label="结构版本">{detail.schemaVersion}</Descriptions.Item>
                <Descriptions.Item label="候选项摘要值">{detail.candidateDigest}</Descriptions.Item>
              </Descriptions>
              {showReviewActions && reviewError && (
                <Alert id={reviewErrorId} showIcon type="error" message={reviewError.message} />
              )}
              {showReviewActions ? (
                <Space direction="vertical" size={8} style={{ width: '100%' }}>
                  <Input aria-label="拒绝原因编码"
                    value={rejectReasonCode}
                    ref={codeRef} {...reviewInput('code')}
                    placeholder="拒绝原因编码"
                  />
                  <Input aria-label="拒绝原因"
                    value={rejectReason}
                    ref={reasonRef} {...reviewInput('reason')}
                    placeholder="拒绝原因"
                  />
                </Space>
              ) : null}
              <TextArea aria-label="候选内容 JSON"
                value={candidateEditor}
                rows={12}
                spellCheck={false}
                disabled={!showReviewActions || Boolean(actionKey)}
                ref={editorRef} {...reviewInput('candidate')}
              />
            </Space>
          </Card>
        ) : null}
      </Space>
    </Card>
  )}</>;
}

function stringifyJson(value: unknown): string {
  return JSON.stringify(value, null, 2);
}

function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}

function deleteSummaryMessage(result: {
  deletedIds: string[];
  skippedIds: string[];
  blockedItems: Array<{ candidateItemId: string; reason: string }>;
}) {
  const blockedSummary = result.blockedItems
    .map((item) => `${item.candidateItemId}: ${item.reason}`)
    .join('；');
  const base = `候选项删除完成：成功 ${result.deletedIds.length}，跳过 ${result.skippedIds.length}，阻止 ${result.blockedItems.length}`;
  return blockedSummary ? `${base}（${blockedSummary}）` : base;
}
