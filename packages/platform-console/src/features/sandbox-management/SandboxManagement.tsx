import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { isInternalId, optionalInternalIdRule } from '../../shared/utils/internalId';
import { formatDateTime } from '../../shared/utils/dateTime';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { usePageStepFocus } from '../../shared/hooks/usePageStepFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { Alert, Button, Descriptions, Form, Input, Modal, Select, Space, Typography } from 'antd';
import type { InputRef } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import type {
  CursorPage,
  SandboxEvent,
  SandboxInstance,
  SandboxInstanceStatus,
  SandboxOperation,
  SandboxProcess
} from '../../entities/sandbox/types';
import { PermissionGate } from '../permissions/PermissionGate';
import { usePermissionRequirement } from '../permissions/usePermission';
import {
  getSandbox,
  getSandboxOperation,
  listSandboxEvents,
  listSandboxOperations,
  listSandboxProcesses,
  listSandboxes,
  reconcileSandboxOperation,
  terminateSandbox
} from '../../shared/api/sandboxApi';
import type { ListSandboxesQuery } from '../../shared/api/sandboxApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { formatJsonPreview } from '../../shared/utils/jsonFormatting';
import { useSandboxResource } from './useSandboxResource';
import { SandboxInteractionPanel } from './SandboxInteractionPanel';
import { SandboxCreateDrawer } from './SandboxCreateDrawer';
import { SandboxLifecycleControls } from './SandboxLifecycleControls';

const providerOptions = [
  { label: '云函数', value: 'cloud-function' },
  { label: 'OpenSandbox', value: 'opensandbox' },
  { label: 'E2B', value: 'e2b' }
];

const statusLabels: Record<SandboxInstanceStatus, string> = {
  REQUESTED: '已请求',
  PROVISIONING: '供应中',
  RUNNING: '运行中',
  PAUSING: '暂停中',
  PAUSED: '已暂停',
  RESUMING: '恢复中',
  ROTATING: '实例轮换中',
  TERMINATING: '终止中',
  TERMINATED: '已终止',
  EXPIRED: '已过期',
  FAILED: '失败'
};
const actionStatuses: Record<string, string> = {
  PENDING: '待处理',
  IN_FLIGHT: '执行中',
  ACCEPTED: '已受理',
  SUCCEEDED: '成功',
  FAILED: '失败',
  CANCELLED: '已取消',
  UNKNOWN: '结果待确认',
  QUEUED: '排队中',
  STARTING: '启动中',
  RUNNING: '运行中',
  EXITED: '已退出',
  TIMED_OUT: '已超时'
};
function canTerminate(sandbox: SandboxInstance) {
  return !['TERMINATING', 'TERMINATED', 'EXPIRED', 'FAILED'].includes(
    sandbox.status
  );
}

function useSandboxTable<T>(load: () => Promise<T>, active: boolean) {
  const resource = useSandboxResource(load, active);
  const { data, error, loading, refreshing, refresh } = resource;
  const regionRef = useRef<HTMLDivElement>(null);
  function retry() {
    regionRef.current?.focus({ preventScroll: true });
    void refresh();
  }
  return {
    ...resource,
    tableProps: {
      regionRef, loading, error: data ? undefined : error, onRetry: refresh
    },
    refreshWarning: error && data ? (
      <Alert type="warning" showIcon message="刷新失败，仍显示上次查询的结果"
        description={error} action={<Button loading={refreshing} onClick={retry}>重试</Button>} />
    ) : null
  };
}

export function SandboxManagement() {
  const canCreate = usePermissionRequirement({ permissions: ['sandbox:instance:operate', 'sandbox:config:read'], mode: 'all' });
  const requests = useRequestEpoch();
  const [form] = Form.useForm<ListSandboxesQuery & { sandboxId?: string }>();
  const [creating, setCreating] = useState(false);
  const [searchParams, setSearchParams] = useSearchParams();
  const selectedId = searchParams.get('sandboxId') || undefined;
  const selectedOperationId = searchParams.get('operationId') || undefined;
  // The initial URL may open a detail directly after login, without a list button to restore.
  const [openedFromUrl, setOpenedFromUrl] = useState(Boolean(selectedId));
  const activeTab = searchParams.get('sandboxTab') || 'operations';
  const select = (id?: string, operationId?: string, tab = 'operations') => {
    if (id && !selectedId) setOpenedFromUrl(false);
    setSearchParams((previous) => {
      const next = new URLSearchParams(previous);
      for (const key of ['sandboxId', 'operationId', 'sandboxTab'])
        next.delete(key);
      if (id) next.set('sandboxId', id);
      if (id && operationId) next.set('operationId', operationId);
      if (id && tab !== 'operations') next.set('sandboxTab', tab);
      return next;
    });
  };
  const directLookup = Boolean(Form.useWatch('sandboxId', form)?.trim());
  const [filters, setFilters] = useState<ListSandboxesQuery>({});
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]);
  const cursor = cursors[cursors.length - 1];
  const newest = useRef(new Map<string, SandboxInstance>());
  // A lifecycle receipt can be newer than the next detail poll or a reopened drawer.
  const loadDetail = useCallback(async (id: string) =>
    latestInstance(await getSandbox(id), newest.current.get(id)), []);
  const load = useCallback(async () => {
    const isCurrent = requests.begin('load');
    const response = await listSandboxes({ ...filters, cursor, limit: 20 });
      if (!isCurrent()) return;
    return {
      ...response,
      items: response.items.map((item) =>
        latestInstance(item, newest.current.get(item.sandboxId))
      )
    };
  }, [requests, filters, cursor]);
  const list = useSandboxTable(load, !selectedId);
  const setListData = list.setData;
  const updateInstance = useCallback(
    (updated: SandboxInstance) => {
      newest.current.set(
        updated.sandboxId,
        latestInstance(updated, newest.current.get(updated.sandboxId))
      );
      setListData((current) =>
        current
          ? {
              ...current,
              items: current.items.map((item) =>
                item.sandboxId === updated.sandboxId
                  ? latestInstance(updated, item)
                  : item
              )
            }
          : current
      );
    },
    [setListData]
  );
  function resetFilters() {
    form.resetFields();
    setFilters({});
    setCursors([undefined]);
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader
        title="沙箱运行时"
        description="查看实例和执行进度，终止沙箱或核对待确认的操作。每 5 秒刷新当前页，隐藏页面时暂停刷新。"
        primaryAction={canCreate && <Button type="primary" onClick={() => setCreating(true)}>新建沙箱</Button>}
      />
      {creating && (
        <SandboxCreateDrawer
          onClose={() => setCreating(false)}
          onCreated={(instance) => {
            setCreating(false);
            updateInstance(instance);
            select(instance.sandboxId);
          }}
        />
      )}
      <FilterPanel applied={{
        执行服务: providerOptions.find(item => item.value === filters.providerCode)?.label ?? filters.providerCode,
        状态: filters.status && statusLabels[filters.status],
        业务类型: filters.ownerType, 业务引用: filters.ownerRef
      }} onClear={resetFilters}><Form
        scrollToFirstError={{ focus: true }} form={form}
        layout="inline"
        onFinish={(values) => {
          const { sandboxId, ...nextFilters } = values;
          if (sandboxId?.trim()) {
            select(sandboxId.trim());
            return;
          }
          setCursors([undefined]);
          setFilters({
            ...nextFilters,
            ownerType: nextFilters.ownerType?.trim() || undefined,
            ownerRef: nextFilters.ownerRef?.trim() || undefined
          });
        }}
      >
        <Form.Item
          label="沙箱 ID"
          name="sandboxId"
          extra={directLookup ? '按 ID 直接打开详情，保留当前列表筛选。' : undefined}
          rules={[optionalInternalIdRule('沙箱 ID')]}
        >
          <Input allowClear placeholder="按 ID 直接打开" />
        </Form.Item>
        <Form.Item label="执行服务" name="providerCode">
          <Select
            disabled={directLookup}
            allowClear
            style={{ width: 180 }}
            options={providerOptions}
          />
        </Form.Item>
        <Form.Item label="状态" name="status">
          <Select
            disabled={directLookup}
            allowClear
            style={{ width: 160 }}
            virtual={false}
            options={Object.entries(statusLabels).map(([value, label]) => ({
              value,
              label
            }))}
          />
        </Form.Item>
        <Form.Item label="业务类型" name="ownerType">
          <Input allowClear disabled={directLookup} />
        </Form.Item>
        <Form.Item label="业务引用" name="ownerRef">
          <Input allowClear disabled={directLookup} />
        </Form.Item>
        <Form.Item>
          <Space wrap>
            <Button type="primary" htmlType="submit" aria-label="查询">
              查询
            </Button>
            <Button onClick={resetFilters}>重置</Button>
            <Button aria-label="刷新" aria-busy={list.refreshing} onClick={() => void list.refresh()} loading={list.refreshing}>
              刷新
            </Button>
          </Space>
        </Form.Item>
      </Form></FilterPanel>
      {list.refreshWarning}
      <DataTableShell
        recordLayout={{ title: 'sandboxId', showTitleLabel: true, status: 'status', fields: ['providerCode', 'owner', 'expiresAt'] }}
        ariaLabel="沙箱实例"
        {...list.tableProps}
        dataSource={list.data?.items ?? []}
        emptyText="暂无沙箱实例"
        hasActiveFilters={Object.values(filters).some(Boolean)}
        scrollX={1100}
        columns={[
          { title: '沙箱 ID', dataIndex: 'sandboxId', width: 160 },
          { title: '执行服务', dataIndex: 'providerCode', width: 140 },
          {
            title: '业务引用',
            key: 'owner',
            width: 200,
            render: (_, record: SandboxInstance) =>
              `${record.ownerType}:${record.ownerRef}`
          },
          {
            title: '模板 / 资源配置',
            key: 'config',
            width: 240,
            render: (_, record: SandboxInstance) =>
              `${record.templateCode}@${record.templateVersion} / ${record.profileCode}@${record.profileVersion}`
          },
          {
            title: '状态',
            dataIndex: 'status',
            width: 110,
            render: (status: SandboxInstanceStatus) => statusLabels[status]
          },
          { title: '逻辑过期时间', dataIndex: 'expiresAt', width: 180, render: formatDateTime },
          {
            title: '物理 Session 到期',
            dataIndex: 'providerSessionExpiresAt',
            width: 180,
            render: formatDateTime
          },
          {
            title: '操作',
            key: 'actions',
            width: 90,
            render: (_, record: SandboxInstance) => (
              <Button type="link" onClick={() => select(record.sandboxId)}>
                查看
              </Button>
            )
          }
        ]}
      />
      <CursorControls
        name="实例"
        cursors={cursors}
        setCursors={setCursors}
        nextCursor={list.data?.nextCursor}
        loading={list.loading}
      />
      <Drawer
        title="沙箱详情"
        returnFocusTo={openedFromUrl ? () => list.tableProps.regionRef.current : undefined}
        open={Boolean(selectedId)}
        width={980}
        onClose={() => select()}
        destroyOnHidden
      >
        {selectedId && (
          <SandboxDetail
            key={selectedId}
            sandboxId={selectedId}
            loadDetail={loadDetail}
            onUpdated={updateInstance}
            operationId={selectedOperationId}
            activeTab={activeTab}
            onTabChange={(tab) => select(selectedId, selectedOperationId, tab)}
            onOperationSelect={(operationId) => select(selectedId, operationId)}
          />
        )}
      </Drawer>
    </Space>
  );
}

function SandboxDetail({
  sandboxId,
  loadDetail,
  onUpdated,
  operationId,
  activeTab,
  onTabChange,
  onOperationSelect
}: {
  sandboxId: string;
  loadDetail: (id: string) => Promise<SandboxInstance>;
  onUpdated: (value: SandboxInstance) => void;
  operationId?: string;
  activeTab: string;
  onTabChange: (tab: string) => void;
  onOperationSelect: (id?: string) => void;
}) {
  const { message, feedbackError } = usePageFeedback();
  const load = useCallback(() => loadDetail(sandboxId), [loadDetail, sandboxId]);
  const detail = useSandboxResource(load);
  const [terminationOpen, setTerminationOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const actionLock = useRef(false);
  const [revision, setRevision] = useState(0);
  const sandbox = detail.data;
  useEffect(() => {
    if (sandbox) onUpdated(sandbox);
  }, [sandbox, onUpdated]);
  const refreshDetail = detail.refresh;
  const refresh = useCallback(async () => {
    await refreshDetail();
    setRevision((value) => value + 1);
  }, [refreshDetail]);
  async function terminate() {
    if (actionLock.current || !reason.trim()) return;
    actionLock.current = true;
    setSubmitting(true);
    try {
      const latest = await loadDetail(sandboxId);
      detail.replaceData(latest);
      onUpdated(latest);
      if (!canTerminate(latest)) {
        message.warning('沙箱状态已变化，当前不可终止');
        setTerminationOpen(false);
        return;
      }
      const updated = await terminateSandbox(sandboxId, {
        expectedVersionNo: latest.versionNo,
        reason: reason.trim(),
        idempotencyKey: `sandbox-console-terminate-${sandboxId}-${latest.versionNo}`
      });
      detail.replaceData(updated);
      onUpdated(updated);
      setTerminationOpen(false);
      setReason('');
      setRevision((value) => value + 1);
      message.success('已提交终止请求');
    } catch (error) {
      message.error(
        error instanceof Error ? error.message : '终止失败，请刷新后重试'
      );
      await refresh();
    } finally {
      actionLock.current = false;
      setSubmitting(false);
    }
  }
  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Space wrap>
        <Button aria-label="刷新详情" aria-busy={detail.refreshing} onClick={() => void refresh()} loading={detail.refreshing}>
          刷新详情
        </Button>
        <PermissionGate permissions={['sandbox:instance:operate']}>
          <Button
            danger
            disabled={!sandbox || !canTerminate(sandbox) || submitting}
            onClick={() => setTerminationOpen(true)}
          >
            终止沙箱
          </Button>
        </PermissionGate>
      </Space>
      {detail.error && <Alert type="error" showIcon message={detail.error} />}
      {sandbox && (
        <PermissionGate permissions={['sandbox:instance:operate']}>
          <SandboxLifecycleControls
            sandbox={sandbox}
            refresh={refresh}
            onUpdated={(value) => {
              detail.replaceData(value);
              onUpdated(value);
              setRevision((revision) => revision + 1);
            }}
          />
        </PermissionGate>
      )}
      {sandbox && (
        <Descriptions bordered column={{ xs: 1, sm: 2 }} size="small" styles={{ content: { overflowWrap: 'anywhere' } }}>
          <Descriptions.Item label="沙箱 ID">
            {sandbox.sandboxId}
          </Descriptions.Item>
          <Descriptions.Item label="状态">
            {statusLabels[sandbox.status]}
          </Descriptions.Item>
          <Descriptions.Item label="执行服务">
            {sandbox.providerCode}
          </Descriptions.Item>
          <Descriptions.Item label="业务引用">
            {sandbox.ownerType}:{sandbox.ownerRef}
          </Descriptions.Item>
          <Descriptions.Item label="模板">
            {sandbox.templateCode}@{sandbox.templateVersion}
          </Descriptions.Item>
          <Descriptions.Item label="资源配置">
            {sandbox.profileCode}@{sandbox.profileVersion}
          </Descriptions.Item>
          <Descriptions.Item label="逻辑过期时间">
            {formatDateTime(sandbox.expiresAt)}
          </Descriptions.Item>
          <Descriptions.Item label="物理 Session 到期">
            {formatDateTime(sandbox.providerSessionExpiresAt)}
          </Descriptions.Item>
        </Descriptions>
      )}
      <ConsoleTabs tabListLabel="沙箱详情" focusOnActiveChange
        activeKey={activeTab}
        onChange={onTabChange}
        items={[
          {
            key: 'interaction',
            label: '交互',
            children: (
              <PermissionGate permissions={['sandbox:instance:operate']}>
                <SandboxInteractionPanel
                  sandboxId={sandboxId}
                  status={sandbox?.status}
                  active={activeTab === 'interaction'}
                  canExecute={sandbox?.status === 'RUNNING'}
                  onOperation={onOperationSelect}
                />
              </PermissionGate>
            )
          },
          {
            key: 'operations',
            label: '操作记录',
            children: (
              <OperationTable
                sandboxId={sandboxId}
                revision={revision}
                onReconciled={refresh}
                active={activeTab === 'operations'}
                selectedOperationId={operationId}
                onSelect={onOperationSelect}
              />
            )
          },
          {
            key: 'processes',
            label: '进程',
            children: (
              <ProcessTable
                sandboxId={sandboxId}
                revision={revision}
                active={activeTab === 'processes'}
              />
            )
          },
          {
            key: 'events',
            label: '事件',
            children: (
              <EventTable
                sandboxId={sandboxId}
                revision={revision}
                active={activeTab === 'events'}
              />
            )
          },
          {
            key: 'diagnostics',
            label: '只读诊断',
            children: sandbox && (
              <Descriptions bordered column={1} size="small">
                <Descriptions.Item label="协议">
                  {sandbox.protocolVersion}
                </Descriptions.Item>
                <Descriptions.Item label="隔离令牌">
                  {sandbox.fencingToken}
                </Descriptions.Item>
                <Descriptions.Item label="数据版本">
                  {sandbox.versionNo}
                </Descriptions.Item>
                <Descriptions.Item label="模板摘要">
                  {sandbox.templateDigest}
                </Descriptions.Item>
                <Descriptions.Item label="资源配置摘要">
                  {sandbox.profileDigest}
                </Descriptions.Item>
                <Descriptions.Item label="执行路由摘要">
                  {sandbox.providerRouteDigest}
                </Descriptions.Item>
              </Descriptions>
            )
          }
        ]}
      />
      <Modal
        title="确认终止沙箱"
        open={terminationOpen}
        okText="确认终止"
        cancelText="取消"
        onCancel={() => {
          if (!actionLock.current) setTerminationOpen(false);
        }}
        onOk={() => void terminate()}
        confirmLoading={submitting}
        okButtonProps={{ danger: true, disabled: !reason.trim() }}
        cancelButtonProps={{ disabled: submitting }}
        closable={!submitting}
        maskClosable={!submitting}
        keyboard={!submitting}
      >
        <Typography.Paragraph>
          终止将停止此沙箱中的执行任务。请填写原因并确认。
        </Typography.Paragraph>
        <label htmlFor="sandbox-termination-reason">终止原因</label>
        <Input.TextArea
          id="sandbox-termination-reason"
          maxLength={500}
          value={reason}
          onChange={(event) => setReason(event.target.value)}
          disabled={submitting}
        />
      </Modal>
    </Space>
  )}</>;
}

function useCursorResource<T>(
  sandboxId: string,
  revision: number,
  query: (id: string, cursor?: string) => Promise<CursorPage<T>>,
  active = true
) {
  const [cursors, setCursors] = useState<(string | undefined)[]>([undefined]);
  const cursor = cursors[cursors.length - 1];
  const load = useCallback(() => {
    void revision;
    return query(sandboxId, cursor);
  }, [sandboxId, cursor, revision, query]);
  return { ...useSandboxTable(load, active), cursors, setCursors };
}
const operationsQuery = (id: string, cursor?: string) =>
  listSandboxOperations(id, { cursor, limit: 20 });
const processesQuery = (id: string, cursor?: string) =>
  listSandboxProcesses(id, { cursor, limit: 20 });
const eventsQuery = (id: string, afterSequence?: string) =>
  listSandboxEvents(id, { afterSequence, limit: 20 });

function OperationTable({
  sandboxId,
  revision,
  onReconciled,
  active,
  selectedOperationId,
  onSelect
}: {
  sandboxId: string;
  revision: number;
  onReconciled: () => Promise<void>;
  active: boolean;
  selectedOperationId?: string;
  onSelect: (id?: string) => void;
}) {
  const { message, feedbackError } = usePageFeedback();
  const query = useCallback(
    async (id: string, cursor?: string) =>
      selectedOperationId
        ? { items: [await getSandboxOperation(id, selectedOperationId)] }
        : operationsQuery(id, cursor),
    [selectedOperationId]
  );
  const resource = useCursorResource(sandboxId, revision, query, active);
  const [operationSearch, setOperationSearch] = useState('');
  const search = useRef<InputRef>(null);
  const back = useRef<HTMLButtonElement>(null);
  const locating = useRef<string | undefined>(undefined);
  const validSearch = isInternalId(operationSearch);
  const locate = (id: string) => {
    if (id === selectedOperationId) {
      back.current?.focus();
      return;
    }
    locating.current = id;
    onSelect(id);
  };
  useLayoutEffect(() => {
    if (active && selectedOperationId && locating.current === selectedOperationId) back.current?.focus();
    locating.current = undefined;
  }, [active, selectedOperationId]);
  const [pending, setPending] = useState<string>();
  const locked = useRef(false);
  async function reconcile(operation: SandboxOperation) {
    if (locked.current || operation.status !== 'UNKNOWN') return;
    locked.current = true;
    setPending(operation.operationId);
    try {
      await reconcileSandboxOperation(sandboxId, operation.operationId, {
        expectedVersionNo: operation.versionNo
      });
      message.success('已提交对账请求，结果以刷新后的操作状态为准');
      await onReconciled();
    } catch (error) {
      message.error(
        error instanceof Error ? error.message : '对账提交失败，请刷新后重试'
      );
      await resource.refresh();
    } finally {
      locked.current = false;
      setPending(undefined);
    }
  }
  return <>{feedbackError}{(
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space wrap>
        <Input
          ref={search}
          aria-label="操作 ID"
          aria-invalid={!!operationSearch && !validSearch}
          onPressEnter={() => { if (validSearch) locate(operationSearch); }}
          value={operationSearch}
          onChange={(event) => setOperationSearch(event.target.value)}
          placeholder="输入操作 ID"
        />
        <Button
          disabled={!validSearch}
          onClick={() => locate(operationSearch)}
        >
          定位操作
        </Button>
        {selectedOperationId && (
          <Button ref={back} onClick={() => {
            search.current?.focus();
            onSelect();
          }}>返回全部操作</Button>
        )}
      </Space>
      {operationSearch && !validSearch && (
        <Typography.Text type="danger" role="alert">请输入有效的操作 ID</Typography.Text>
      )}
      {resource.refreshWarning}
      <DataTableShell
        recordLayout={{ title: 'operationType', status: 'status', fields: ['operationId', 'error'], actions: ['action'] }}
        dataSource={resource.data?.items ?? []}
        {...resource.tableProps}
        ariaLabel="沙箱操作记录"
        emptyText="暂无操作"
        columns={[
          {
            title: '操作 ID',
            dataIndex: 'operationId',
            render: (id: string) => (
              <Button type="link" onClick={() => locate(id)}>
                {id}
              </Button>
            )
          },
          { title: '操作类型', dataIndex: 'operationType' },
          {
            title: '状态',
            dataIndex: 'status',
            render: (status: string) => actionStatuses[status] ?? status
          },
          {
            title: '错误与处理建议',
            key: 'error',
            render: (_, operation: SandboxOperation) => (
              <OperationFeedback operation={operation} />
            )
          },
          {
            title: '发起原因',
            key: 'reason',
            render: (_, operation: SandboxOperation) =>
              operation.origin?.reason ?? '—'
          },
          {
            title: '来源诊断',
            key: 'origin',
            render: (_, operation: SandboxOperation) =>
              operation.origin ? (
                <details>
                  <summary>查看来源</summary>
                  <div>主体类型：{operation.origin.actorType}</div>
                  <div>主体 ID：{operation.origin.actorId ?? '无注册主体'}</div>
                  <div>
                    执行引用：{operation.origin.executionReference ?? '—'}
                  </div>
                </details>
              ) : (
                '历史来源未知'
              )
          },
          { title: '更新时间', dataIndex: 'updatedAt', render: formatDateTime },
          {
            title: '操作',
            key: 'action',
            render: (_, operation: SandboxOperation) => (
              <PermissionGate permissions={['sandbox:operation:reconcile']}>
                <Button
                  aria-label="对账"
                  disabled={operation.status !== 'UNKNOWN' || Boolean(pending)}
                  loading={pending === operation.operationId}
                  onClick={() => void reconcile(operation)}
                >
                  对账
                </Button>
              </PermissionGate>
            )
          }
        ]}
      />
      {!selectedOperationId && (
        <CursorControls
          name="操作"
          {...resource}
          nextCursor={resource.data?.nextCursor}
        />
      )}
    </Space>
  )}</>;
}
function ProcessTable({
  sandboxId,
  revision,
  active
}: {
  sandboxId: string;
  revision: number;
  active: boolean;
}) {
  const resource = useCursorResource(
    sandboxId,
    revision,
    processesQuery,
    active
  );
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {resource.refreshWarning}
      <DataTableShell<SandboxProcess>
        recordLayout={{ title: 'processId', showTitleLabel: true, status: 'status' }}
        dataSource={resource.data?.items ?? []}
        {...resource.tableProps}
        ariaLabel="沙箱进程记录"
        emptyText="暂无进程"
        columns={[
          { title: '进程 ID', dataIndex: 'processId' },
          { title: '操作 ID', dataIndex: 'operationId' },
          {
            title: '状态',
            dataIndex: 'status',
            render: (status: string) => actionStatuses[status] ?? status
          },
          { title: '退出码', dataIndex: 'exitCode' }
        ]}
      />
      <CursorControls
        name="进程"
        {...resource}
        nextCursor={resource.data?.nextCursor}
      />
    </Space>
  );
}
function EventTable({
  sandboxId,
  revision,
  active
}: {
  sandboxId: string;
  revision: number;
  active: boolean;
}) {
  const resource = useCursorResource(sandboxId, revision, eventsQuery, active);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {resource.refreshWarning}
      <DataTableShell<SandboxEvent>
        recordLayout={{ title: 'operationType', fields: ['operationId', 'createdAt'] }}
        dataSource={resource.data?.items ?? []}
        {...resource.tableProps}
        ariaLabel="沙箱事件记录"
        emptyText="暂无事件"
        columns={[
          { title: '序号', dataIndex: 'sequence' },
          { title: '操作', dataIndex: 'operationType' },
          { title: '操作 ID', dataIndex: 'operationId' },
          {
            title: '事件内容',
            dataIndex: 'payloadJson',
            render: (payload: string) => (
              <details>
                <summary>查看事件内容</summary>
                <pre
                  style={{
                    maxWidth: 460,
                    maxHeight: 320,
                    overflow: 'auto',
                    whiteSpace: 'pre-wrap'
                  }}
                >
                  {formatJsonPreview(payload)}
                </pre>
              </details>
            )
          },
          { title: '发生时间', dataIndex: 'createdAt', render: formatDateTime }
        ]}
      />
      <CursorControls
        name="事件"
        {...resource}
        nextCursor={resource.data?.nextCursor}
      />
    </Space>
  );
}
function CursorControls({
  name,
  cursors,
  setCursors,
  nextCursor,
  loading
}: {
  name: string;
  cursors: (string | undefined)[];
  setCursors: (value: (string | undefined)[]) => void;
  nextCursor?: string;
  loading: boolean;
}) {
  const { pager } = usePageStepFocus(loading);
  return (
    <Space wrap {...pager}>
      <Button
        aria-label={`${name}上一页`}
        disabled={loading || cursors.length <= 1}
        onClick={() => setCursors(cursors.slice(0, -1))}
      >
        上一页
      </Button>
      <span>第 {cursors.length} 页</span>
      <Button
        aria-label={`${name}下一页`}
        disabled={loading || !nextCursor}
        onClick={() => setCursors([...cursors, nextCursor])}
      >
        下一页
      </Button>
    </Space>
  );
}

function latestInstance(value: SandboxInstance, previous?: SandboxInstance) {
  if (!previous) return value;
  return BigInt(previous.versionNo) > BigInt(value.versionNo)
    ? previous
    : value;
}

function OperationFeedback({ operation }: { operation: SandboxOperation }) {
  if (!operation.safeErrorCode && operation.status !== 'UNKNOWN') return <>—</>;
  return (
    <Space direction="vertical" size={2}>
      {operation.safeErrorCode && (
        <Typography.Text code>{operation.safeErrorCode}</Typography.Text>
      )}
      {operation.safeErrorMessage && (
        <Typography.Text>{operation.safeErrorMessage}</Typography.Text>
      )}
      <Typography.Text type="secondary">
        {operation.status === 'UNKNOWN'
          ? '执行结果尚未确认，请先对账，避免重复提交产生副作用。'
          : operation.errorCategory === 'LEASE_LOST'
            ? '实例已变化，请刷新实例状态后重新确认操作。'
            : operation.retryableBeforeAccept
              ? '请求尚未受理，可排查连接或资源问题后重新提交。'
              : '请根据错误信息检查配置、权限及实例状态；确认原操作结果后再决定是否重试。'}
      </Typography.Text>
    </Space>
  );
}
