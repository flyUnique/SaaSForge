import { formatDateTime } from '../../shared/utils/dateTime';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { useAuth } from '../../features/auth/AuthProvider';
import { FileParseRequestCreateModal } from '../../features/file-parsing/requests/FileParseRequestCreateModal';
import type { FileParseRequestCreated } from '../../features/file-parsing/requests/FileParseRequestCreateModal';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageFeedback } from '../../shared/design/usePageFeedback';

import {
  EyeOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
  StopOutlined,
  SyncOutlined
} from '@ant-design/icons';
import { Alert, Button, Form, Input, Select, Space } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import type {
  FileParseOperationResult,
  FileParseProfileSummary,
  FileParseRequestRecord,
  FileParseRequestStatus,
  FileParseStageCode
} from '../../entities/file-parsing/types';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermissionRequirement } from '../../features/permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import {
  cancelFileParseRequest,
  getFileParseRequest,
  listFileParseProfiles,
  listFileParseRequests,
  retryFileParseRequest,
  retryFileParseStage
} from '../../shared/api/fileParsingApi';
import type { ListFileParseRequestsQuery } from '../../shared/api/fileParsingApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { FileParseRequestDetail } from './components/FileParseRequestDetail';

type RequestFilters = {
  profileCode?: string;
  keyword?: string;
};

const emptyPage: PageResult<FileParseRequestRecord> = {
  items: [],
  total: 0,
  pageNo: 1,
  pageSize: 20,
  totalPages: 0,
  hasNext: false
};

export function FileParsingRequestsPage() {
  const auth = useAuth();
  const owner = JSON.stringify([auth.sessionVersion, auth.me?.app, auth.me?.tenant, auth.me?.principal, [...auth.permissionsSet].sort(), [...auth.rolesSet].sort(), auth.isAuthenticated, auth.isInitializing, auth.isSwitchingTenant]);
  return <FileParsingRequestsSession key={owner} />;
}
function FileParsingRequestsSession() {
  const requestActionLock = useSubmissionLock();
  const confirmAction = useConfirmAction();
  const requests = useRequestEpoch();
  const { message, feedbackError, clearError } = usePageFeedback();
  const [form] = Form.useForm<RequestFilters>();
  const [searchParams] = useSearchParams();
  const initialFilters = useMemo<RequestFilters>(() => ({
    profileCode: optionalSearchParam(searchParams, 'profileCode'),
    keyword: optionalSearchParam(searchParams, 'keyword')
  }), [searchParams]);
  const [createOpen, setCreateOpen] = useState(false);
  const canReadRequests = usePermissionRequirement({ permissions: ['file-parsing:request:read'] });
  const canReadProfiles = usePermissionRequirement({ permissions: ['file-parsing:profile:read'] });
  const [profiles, setProfiles] = useState<FileParseProfileSummary[]>([]);
  const [filters, setFilters] = useState<RequestFilters>(() => initialFilters);
  const [page, setPage] = useState<PageResult<FileParseRequestRecord>>(emptyPage);
  const [profilesLoading, setProfilesLoading] = useState(false);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const [profileError, setProfileError] = useState<string>();
  const [detailIssue, setDetailIssue] = useState<string>();
  const [refreshingDetail, setRefreshingDetail] = useState(false);
  const [selectedRequest, setSelectedRequest] = useState<FileParseRequestRecord | null>(null);
  const listedRequest = selectedRequest && page.items.find(item => item.requestId === selectedRequest.requestId);
  const staleDetail = listedRequest && selectedRequest && BigInt(listedRequest.versionNo) > BigInt(selectedRequest.versionNo);
  const detailWarning = staleDetail ? '已有较新版本，当前状态待核实。请刷新详情后再操作。' : detailIssue;
  const detailOwner = useRef<string>();
  const [detailOpen, setDetailOpen] = useState(false);
  const [actionKey, setActionKey] = useState<string>();
  const [checkpointPending, setCheckpointPending] = useState(false);
  const [candidatePending, setCandidatePending] = useState(false);
  const detailBusy = checkpointPending || candidatePending || requestActionLock.pending || Boolean(actionKey && !actionKey.startsWith('detail:'));
  const detailActionsBlocked = refreshingDetail || Boolean(detailWarning);
  const [checkpointDirty, setCheckpointDirty] = useState(false);
  const [candidateDirty, setCandidateDirty] = useState(false);
  const detailEditor = useEditorInteraction({
    open: detailOpen, identity: selectedRequest?.requestId, busy: detailBusy,
    isDirty: () => checkpointDirty || candidateDirty, onClose: closeDetail
  });
  const detailPending = detailOpen && detailBusy;
  const navigation = useDraftNavigationGuard(detailEditor.dirty, undefined, { pending: detailPending });
  const pagination = usePaginationState();
  const canReadSensitive = usePermissionRequirement({
    permissions: ['file-parsing:request:read-sensitive']
  });
  const canReview = usePermissionRequirement({
    permissions: ['file-parsing:request:review']
  });
  const canRetry = usePermissionRequirement({
    permissions: ['file-parsing:request:retry']
  });
  const canDelete = usePermissionRequirement({
    permissions: ['file-parsing:request:delete-candidate-item']
  });

  const loadProfiles = useCallback(async () => {
    if (!canReadRequests || !canReadProfiles) return;
    const isCurrent = requests.begin('loadProfiles');
    if (!isCurrent()) return;
    setProfilesLoading(true);
    setProfileError(undefined);
    try {
      const loaded = await listFileParseProfiles();
      if (!isCurrent()) return;
      setProfiles(loaded);
      const firstProfileCode = loaded[0]?.profileCode;
      if (!form.getFieldValue('profileCode') && firstProfileCode) {
        form.setFieldValue('profileCode', firstProfileCode);
        setFilters(current => ({ ...current, profileCode: firstProfileCode }));
      }
    } catch (error) {
      if (!isCurrent()) return;
      setProfiles([]);
      setProfileError(resolveErrorMessage(error, '文件解析配置加载失败'));
    } finally {
      if (isCurrent()) setProfilesLoading(false);
    }
  }, [requests, form, canReadProfiles, canReadRequests]);

  const loadRequests = useCallback(async () => {
    if (!canReadRequests) return;
    const isCurrent = requests.begin('loadRequests');
    if (!isCurrent()) return;
    if (!filters.profileCode) {
      setPage(emptyPage);
      setLoading(false);
      setListError(undefined);
      return;
    }
    setLoading(true);
    setListError(undefined);
    try {
      const response = await listFileParseRequests(toRequestQuery(filters, pagination.pageQuery));
      if (!isCurrent()) return;
      setPage(current => ({ ...response, items: response.items.map(incoming => {
        const existing = current.items.find(item => item.requestId === incoming.requestId);
        return existing ? newerRequestRecord(existing, incoming) : incoming;
      }) }));
    } catch (error) {
      if (!isCurrent()) return;
      setPage({
        ...emptyPage,
        pageNo: pagination.pageQuery.pageNo,
        pageSize: pagination.pageQuery.pageSize
      });
      setListError(resolveErrorMessage(error, '文件解析任务加载失败'));
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests, filters, pagination.pageQuery, canReadRequests]);

  useEffect(() => {
    void loadProfiles();
  }, [loadProfiles]);

  const latestListQuery = useRef(loadRequests);
  useEffect(() => {
    latestListQuery.current = loadRequests;
    void loadRequests();
  }, [loadRequests]);

  function handleSearch(values: RequestFilters) {
    const profileCode = values.profileCode?.trim();
    if (!profileCode) {
      message.warning('请先选择解析配置');
      return;
    }
    setFilters({
      profileCode,
      keyword: values.keyword?.trim() || undefined
    });
    pagination.setPage(1);
  }

  function handleReset() {
    const firstProfileCode = profiles[0]?.profileCode ?? filters.profileCode;
    form.setFieldsValue({
      profileCode: firstProfileCode,
      keyword: undefined
    });
    setFilters(firstProfileCode ? { profileCode: firstProfileCode } : {});
    pagination.setPage(1);
  }

  function requestSubmitted(result: FileParseRequestCreated) {
    if (!canReadRequests) return;
    const next = { profileCode: result.profileCode, keyword: result.requestId };
    form.setFieldsValue(next); setFilters(next); pagination.setPage(1);
  }

  function updateVisibleRequest(detail: FileParseRequestRecord) {
    setPage(current => ({ ...current, items: current.items.map(item => item.requestId === detail.requestId
      ? newerRequestRecord(item, detail) : item) }));
  }

  async function openDetail(record: Pick<FileParseRequestRecord, 'requestId'>) {
    if (!canReadRequests) return;
    const isCurrent = requests.begin('detail');
    if (!isCurrent()) return;
    detailOwner.current = record.requestId;
    setActionKey(`detail:${record.requestId}`);
    try {
      const detail = await getFileParseRequest(record.requestId);
      if (!isCurrent()) return;
      if (detail.requestId !== record.requestId) throw new Error('详情与当前任务不一致，请刷新后重试');
      clearError();
      setDetailIssue(undefined);
      setSelectedRequest(detail);
      updateVisibleRequest(detail);
      setDetailOpen(true);
    } catch (error) {
      if (!isCurrent()) return;
      detailOwner.current = undefined;
      message.error(resolveErrorMessage(error, '任务详情加载失败'));
    } finally {
      if (isCurrent()) setActionKey(undefined);
    }
  }

  function closeDetail() {
    if (detailBusy) return;
    requests.invalidate('detail');
    detailOwner.current = undefined;
    setRefreshingDetail(false);
    setDetailIssue(undefined);
    setActionKey(undefined);
    setDetailOpen(false);
    setSelectedRequest(null);
  }

  function retryRequest(record: FileParseRequestRecord) {
    return requestActionLock.run(() => runRequestAction(`retry:${record.requestId}`, record.requestId, async current => {
      const receipt = await retryFileParseRequest(record.requestId);
      if (!current()) return;
      await applyReceipt(record, receipt, '已提交重试');
    }));
  }

  function retryStage(stageCode: FileParseStageCode) {
    if (!selectedRequest || detailActionsBlocked || detailBusy) return;
    return requestActionLock.run(() => runRequestAction(`retry-stage:${stageCode}`, selectedRequest.requestId, async current => {
      const receipt = await retryFileParseStage(selectedRequest.requestId, stageCode);
      if (!current()) return;
      if (!receipt.accepted || receipt.requestId !== selectedRequest.requestId
        || receipt.asyncJobId !== selectedRequest.asyncJobId || receipt.stageCode !== stageCode) {
        throw new Error('阶段重试未获确认');
      }
      message.success('已提交阶段重试');
      await refreshSelectedRequest(selectedRequest.requestId);
    }));
  }

  function cancelRequest(record: FileParseRequestRecord) {
    if (!record.cancelEligible || requestActionLock.isLocked()) return;
    return confirmAction({
      title: `确认取消解析任务 ${record.requestId}？`,
      content: `业务引用 ${record.bizType} / ${record.bizId}。取消后将停止后续解析，已完成的处理不会撤销。`,
      okText: '确认取消', cancelText: '保留任务', danger: true,
      canRetry: () => false,
      getErrorMessage: error => error instanceof ApiError && error.status === 409
        ? '任务状态已变化，请返回核对最新状态。' : '取消结果未确认，请返回并刷新任务。',
      onConfirm: () => requestActionLock.run(() => runRequestAction(`cancel:${record.requestId}`, record.requestId, async current => {
        const receipt = await cancelFileParseRequest(record.requestId);
        if (!current()) return;
        await applyReceipt(record, receipt, '已提交取消');
      }, true))
    });
  }

  async function applyReceipt(record: FileParseRequestRecord, receipt: FileParseOperationResult, notice: string) {
    if (receipt.requestId !== record.requestId || receipt.asyncJobId !== record.asyncJobId) {
      throw new Error('任务响应不一致，请刷新后核对');
    }
    const { status, asyncJobId, retryEligible, cancelEligible } = receipt;
    const updated = { ...record, status, asyncJobId, retryEligible, cancelEligible };
    updateVisibleRequest(updated);
    message.success(notice);
    if (detailOwner.current === record.requestId && detailOpen) {
      setSelectedRequest(updated);
      await refreshSelectedRequest(record.requestId);
    } else if (!detailOwner.current) {
      await latestListQuery.current();
    }
  }

  async function refreshSelectedRequest(requestId: string) {
    if (!canReadRequests || detailOwner.current !== requestId) return;
    const isCurrent = requests.begin('detail');
    setRefreshingDetail(true);
    try {
      const detail = await getFileParseRequest(requestId);
      if (!isCurrent() || detailOwner.current !== requestId) return;
      if (detail.requestId !== requestId) throw new Error('任务不一致');
      if (selectedRequest && BigInt(detail.versionNo) < BigInt(selectedRequest.versionNo)) {
        setDetailIssue('本次返回的版本较旧，当前状态待核实。请刷新详情后再操作。');
        return;
      }
      setDetailIssue(undefined);
      setSelectedRequest(detail);
      updateVisibleRequest(detail);
    } catch {
      if (isCurrent() && detailOwner.current === requestId) setDetailIssue('详情刷新失败，当前状态待核实。请点击刷新，再继续操作。');
    } finally {
      if (isCurrent() && detailOwner.current === requestId) setRefreshingDetail(false);
    }
  }

  async function runRequestAction(key: string, requestId: string, action: (current: () => boolean) => Promise<void>, propagate = false) {
    const current = requests.begin('requestAction');
    setActionKey(key);
    try {
      await action(current);
    } catch (error) {
      if (!current()) return;
      if (error instanceof ApiError && error.status === 409) {
        if (detailOwner.current === requestId) {
          if (!propagate) message.warning('任务已被他人更新，请核对最新状态。');
          await refreshSelectedRequest(requestId);
        } else {
          message.error('任务已被他人更新，请刷新后重试');
          await latestListQuery.current();
        }
      } else if (detailOwner.current === requestId) {
        const reason = propagate ? '取消结果未确认' : resolveErrorMessage(error, '文件解析任务操作失败');
        setDetailIssue(`${reason} 请刷新任务，核对当前状态后再操作。`);
      } else if (!propagate) {
        message.error(resolveErrorMessage(error, '文件解析任务操作失败'));
      }
      if (propagate) throw error;
    } finally {
      if (current()) setActionKey(existing => existing === key ? undefined : existing);
    }
  }

  function reloadRequests() {
    if (profilesLoading || loading) return;
    if (!filters.profileCode && canReadProfiles) void loadProfiles();
    else void loadRequests();
  }

  const summaryColumns = profiles.find((profile) => profile.profileCode === filters.profileCode)?.summaryColumns ?? [];
  const columns: ColumnsType<FileParseRequestRecord> = [
    {
      title: '任务 ID',
      dataIndex: 'requestId',
      width: 180,
      fixed: 'left'
    },
    {
      title: '业务引用',
      key: 'bizRef',
      width: 240,
      render: (_, record) => `${record.bizType} / ${record.bizId}`
    },
    {
      title: '文件编码',
      dataIndex: 'inputFileCode',
      width: 220,
      ellipsis: true
    },
    ...summaryColumns.map((column) => ({
      title: column.title,
      key: `summary:${column.key}`,
      width: column.width,
      ellipsis: true,
      render: (_: unknown, record: FileParseRequestRecord) => summaryColumnText(record, column.key)
    })),
    {
      title: '状态',
      dataIndex: 'status',
      width: 130,
      render: (status: FileParseRequestStatus) => (
        <StatusTag tone={requestStatusTone(status)}>{requestStatusLabel(status)}</StatusTag>
      )
    },
    {
      title: '质量分',
      dataIndex: 'qualityScore',
      width: 110,
      render: (value?: number) => value ?? '-'
    },
    {
      title: '问题数',
      dataIndex: 'issueCount',
      width: 100,
      render: (value?: number) => value ?? '-'
    },
    {
      title: '异步任务 ID',
      dataIndex: 'asyncJobId',
      width: 180
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 190,
      render: formatDateTime
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 260,
      render: (_, record) => (
        <Space size={0}>
          <Button
            type="link"
            size="small"
            icon={<EyeOutlined aria-hidden />}
            disabled={actionKey === `retry:${record.requestId}` || actionKey === `cancel:${record.requestId}`}
            loading={actionKey === `detail:${record.requestId}`}
            onClick={() => void openDetail(record)}
          >
            详情
          </Button>
          {record.retryEligible ? (
            <PermissionGate permissions={['file-parsing:request:retry']}>
              <Button
                type="link"
                size="small"
                icon={<SyncOutlined aria-hidden />}
                disabled={requestActionLock.pending || loading || actionKey === `detail:${record.requestId}`}
                loading={actionKey === `retry:${record.requestId}`}
                onClick={() => void retryRequest(record)}
              >
                重试
              </Button>
            </PermissionGate>
          ) : null}
          {record.cancelEligible ? (
            <PermissionGate permissions={['file-parsing:request:cancel']}>
              <Button
                danger
                type="link"
                size="small"
                icon={<StopOutlined aria-hidden />}
                disabled={requestActionLock.pending || loading || actionKey === `detail:${record.requestId}`}
                loading={actionKey === `cancel:${record.requestId}`}
                onClick={() => void cancelRequest(record)}
              >
                取消
              </Button>
            </PermissionGate>
          ) : null}
        </Space>
      )
    }
  ];

  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader title="文件解析任务" description="查看通用文件解析请求、异步执行状态、安全摘要，并按权限处理候选结果。" primaryAction={<Space wrap><PermissionGate permissions={['file-parsing:request:debug']}><Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={() => setCreateOpen(true)}>新建解析</Button></PermissionGate></Space>} />
      {canReadRequests ? <>
      <FilterPanel applied={{ 解析配置: filters.profileCode, 关键词: filters.keyword }}
        onClear={filters.keyword || (profiles.length && filters.profileCode !== profiles[0].profileCode) ? handleReset : undefined}
        clearLabel="恢复默认" disabled={requestActionLock.pending || profilesLoading}>
      <Form
        scrollToFirstError={{ focus: true }} form={form}
        initialValues={initialFilters}
        layout="inline"
        onFinish={handleSearch}
      >
        <Form.Item name="profileCode" label={<>解析配置<span className="console-visually-hidden">（Profile）</span></>}>
          <Select notFoundContent="暂无可选项"
            showSearch
            disabled={profilesLoading || !profiles.length}
            loading={profilesLoading}
            placeholder={profilesLoading ? '正在读取配置' : profiles.length ? '选择解析配置' : '暂无可选配置'}
            style={{ width: 260 }}
            optionFilterProp="label"
            options={profiles.map((profile) => ({
              value: profile.profileCode,
              label: `${profile.profileCode} / ${profile.displayName}`
            }))}
          />
        </Form.Item>
        <Form.Item name="keyword" label="关键字">
          <Input allowClear placeholder="请求编号 / 业务 ID / 文件编码" style={{ width: 260 }} />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" icon={<SearchOutlined aria-hidden />} disabled={!filters.profileCode && !profiles.length}>
              查询
            </Button>
            <Button onClick={handleReset}>
              重置
            </Button>
            <Button
              icon={<ReloadOutlined aria-hidden />}
              disabled={profilesLoading || loading || requestActionLock.pending}
              onClick={reloadRequests}
            >
              刷新
            </Button>
          </Space>
        </Form.Item>
      </Form></FilterPanel>

      {profileError && filters.profileCode && <Alert type="error" showIcon message={profileError}
        action={<Button loading={profilesLoading} onClick={() => void loadProfiles()}>重试配置读取</Button>} />}
      <DataTableShell
        recordLayout={{
          title: 'requestId', showTitleLabel: true, status: 'status', fields: ['inputFileCode', 'bizRef', 'issueCount'],
          groups: [
            ['inputFileCode', 'requestId'],
            ['bizRef', 'asyncJobId'],
            ['qualityScore', 'issueCount']
          ]
        }}
        error={filters.profileCode ? listError : profileError} onRetry={reloadRequests} ariaLabel="解析任务列表"
        emptyText={filters.profileCode ? '当前配置暂无解析任务' : canReadProfiles
          ? '暂无解析配置，配置就绪后可刷新查看任务。' : '暂无可用配置，请从有权限的解析任务链接进入。'}
        hasActiveFilters={Boolean(filters.profileCode && filters.keyword)}
        columns={columns}
        dataSource={page.items}
        loading={loading || (!filters.profileCode && profilesLoading)}
        pagination={{
          pageNo: page.pageNo,
          pageSize: page.pageSize,
          total: page.total,
          onChange: pagination.onTablePageChange
        }}
        scrollX={1720 + summaryColumns.reduce((width, column) => width + column.width, 0)}
      />
      </> : <Alert type="info" showIcon message="当前权限允许创建解析；任务列表和详情需要请求读取权限。" />}
      {createOpen && <FileParseRequestCreateModal open initialProfileCode={(canReadRequests ? form.getFieldValue('profileCode') : undefined) ?? filters.profileCode} onClose={() => setCreateOpen(false)} onSubmitted={requestSubmitted}
        onViewRequest={canReadRequests ? result => { setCreateOpen(false); void openDetail(result); } : undefined} />}

      {navigation.hasRouter && <DraftRouteGuard blocked={detailEditor.dirty} pending={detailPending} />}
      {canReadRequests && <Drawer
        title={selectedRequest ? `文件解析任务：${selectedRequest.requestId}` : '文件解析任务'}
        open={detailOpen}
        width={940}
        onClose={() => void detailEditor.close()}
        closable={!detailBusy} keyboard={!detailBusy} maskClosable={!detailBusy}
        destroyOnClose
        footer={(
          <>
            {detailWarning && <Alert type="warning" showIcon message={detailWarning}
              style={{ marginBottom: 8, overflowWrap: 'anywhere', maxHeight: '25dvh', overflowY: 'auto' }} />}
            <div style={{ textAlign: 'right' }}>
              <Button disabled={detailBusy} onClick={() => void detailEditor.close()}>返回列表</Button>
            </div>
          </>
        )}
        extra={selectedRequest ? (
          <Space>
            <Button
              icon={<ReloadOutlined aria-hidden />}
              disabled={detailBusy || refreshingDetail}
              loading={refreshingDetail}
              onClick={() => void refreshSelectedRequest(selectedRequest.requestId)}
            >
              刷新
            </Button>
            {selectedRequest.retryEligible ? (
              <PermissionGate permissions={['file-parsing:request:retry']}>
                <Button
                  icon={<SyncOutlined aria-hidden />}
                  disabled={detailBusy || detailActionsBlocked}
                  loading={actionKey === `retry:${selectedRequest.requestId}`}
                  onClick={() => void retryRequest(selectedRequest)}
                >
                  重试
                </Button>
              </PermissionGate>
            ) : null}
            {selectedRequest.cancelEligible ? (
              <PermissionGate permissions={['file-parsing:request:cancel']}>
                <Button
                  danger
                  icon={<StopOutlined aria-hidden />}
                  disabled={detailBusy || detailActionsBlocked}
                  loading={actionKey === `cancel:${selectedRequest.requestId}`}
                  onClick={() => void cancelRequest(selectedRequest)}
                >
                  取消
                </Button>
              </PermissionGate>
            ) : null}
          </Space>
        ) : null}
      >
        {selectedRequest ? (
          <FileParseRequestDetail key={selectedRequest.requestId} request={selectedRequest}
            status={<StatusTag tone={requestStatusTone(selectedRequest.status)}>{requestStatusLabel(selectedRequest.status)}</StatusTag>}
            canReview={canReview && !actionKey && !detailActionsBlocked} canDelete={canDelete && !actionKey && !detailActionsBlocked} canReadSensitive={canReadSensitive} pending={detailBusy}
            retryLoadingStage={stageRetryLoadingStage(actionKey)} onRetryStage={canRetry && !detailActionsBlocked ? stageCode => { void retryStage(stageCode); } : undefined}
            onChanged={() => refreshSelectedRequest(selectedRequest.requestId)} onCheckpointPending={setCheckpointPending} onCandidatePending={setCandidatePending}
            onCheckpointDirty={setCheckpointDirty} onCandidateDirty={setCandidateDirty}
          />
        ) : null}
      </Drawer>}
    </Space>
  )}</>;
}

function toRequestQuery(
  filters: RequestFilters,
  pageQuery: { pageNo: number; pageSize: number }
): ListFileParseRequestsQuery {
  if (!filters.profileCode) {
    throw new Error('profileCode is required');
  }
  return {
    ...pageQuery,
    profileCode: filters.profileCode,
    keyword: filters.keyword
  };
}

function optionalSearchParam(params: URLSearchParams, key: string) {
  return params.get(key)?.trim() || undefined;
}

function stageRetryLoadingStage(actionKey?: string): FileParseStageCode | undefined {
  const prefix = 'retry-stage:';
  if (!actionKey?.startsWith(prefix)) {
    return undefined;
  }
  return actionKey.slice(prefix.length) as FileParseStageCode;
}


function requestStatusTone(status: FileParseRequestStatus) {
  if (status === 'ACCEPTED' || status === 'PARTIALLY_ACCEPTED') {
    return 'success';
  }
  if (status === 'REJECTED' || status === 'CANCELLED') {
    return 'default';
  }
  if (status === 'FAILED') {
    return 'error';
  }
  if (status === 'CANDIDATE_READY' || status === 'PARTIALLY_READY' || status === 'WAITING_CONFIRMATION') {
    return 'warning';
  }
  return 'processing';
}

function newerRequestRecord(current: FileParseRequestRecord, incoming: FileParseRequestRecord) {
  return BigInt(incoming.versionNo) >= BigInt(current.versionNo) ? incoming : current;
}

function requestStatusLabel(status: FileParseRequestStatus) {
  const labels: Record<FileParseRequestStatus, string> = {
    CREATED: '已创建',
    PROCESSING: '处理中',
    WAITING_CALLBACK: '等待回调',
    WAITING_CONFIRMATION: '等待确认',
    CANDIDATE_READY: '待人审',
    PARTIALLY_READY: '部分待人审',
    ACCEPTED: '已接受',
    PARTIALLY_ACCEPTED: '部分已接受',
    REJECTED: '已拒绝',
    CANCELLED: '已取消',
    FAILED: '失败'
  };
  return labels[status];
}

function summaryColumnText(record: FileParseRequestRecord, key: string) {
  const nested = jsonObjectValue(record.safeSummary.preparseSummary);
  return scalarDisplayText(nested?.[key] ?? record.safeSummary[key]);
}

function jsonObjectValue(value: unknown): Record<string, unknown> | undefined {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return undefined;
  }
  return value as Record<string, unknown>;
}

function scalarDisplayText(value: unknown) {
  if (typeof value === 'string' && value.trim()) {
    return value.trim();
  }
  if (typeof value === 'number' || typeof value === 'boolean') {
    return String(value);
  }
  return '-';
}


function resolveErrorMessage(error: unknown, fallback: string) {
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}
