import { formatDateTime } from '../../shared/utils/dateTime';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Descriptions, Empty, Form, Modal, Select, Space, Spin, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { TodoItem, TodoStatus } from '../../entities/todo/types';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { cancelTodo, completeTodo, getTodo, listTodos, markTodoRead } from '../../shared/api/todoApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { captureOverlayOpener, useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';

const statusLabels: Record<TodoStatus, string> = { OPEN: '待处理', DONE: '已完成', CANCELLED: '已取消' };
const priorityLabels = { LOW: '低', NORMAL: '普通', HIGH: '高' };
type Confirmation = { item: TodoItem; action: 'done' | 'cancel' };
const emptyPage: PageResult<TodoItem> = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };

export function TodosPage() {
  const requests = useRequestEpoch();
  const submission = useSubmissionLock();
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState();
  const [form] = Form.useForm<{ status: TodoStatus }>();
  const [status, setStatus] = useState<TodoStatus>('OPEN');
  const [page, setPage] = useState(emptyPage);
  const [loading, setLoading] = useState(false);
  const [listError, setListError] = useState<string>();
  const [actionError, setActionError] = useState<string>();
  const [detailId, setDetailId] = useState<string>();
  const [detail, setDetail] = useState<TodoItem>();
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string>();
  const [confirmation, setConfirmation] = useState<Confirmation>();
  const confirmationOpener = useRef<ReturnType<typeof captureOverlayOpener>>();
  useOverlayFocusRestore(Boolean(detailId) && submission.pending);

  function confirmAction(item: TodoItem, action: Confirmation['action'], trigger: HTMLElement) {
    confirmationOpener.current = captureOverlayOpener(trigger);
    setActionError(undefined);
    setConfirmation({ item, action });
  }

  const load = useCallback(async () => {
    const current = requests.begin('list');
    setLoading(true); setListError(undefined);
    try {
      const result = await listTodos({ ...pageQuery, status });
      if (current()) {
        setPage(result);
        if (result.items.length === 0 && result.total > 0 && pageQuery.pageNo > result.totalPages) {
          setPageNo(result.totalPages);
        }
      }
    } catch (error) {
      if (current()) { setPage(emptyPage); setListError(errorText(error, '待办加载失败')); }
    } finally { if (current()) setLoading(false); }
  }, [pageQuery, setPageNo, requests, status]);
  useEffect(() => { void load(); }, [load]);

  async function openDetail(id: string) {
    const current = requests.begin('detail');
    setDetailId(id); setDetail(undefined); setDetailError(undefined); setDetailLoading(true);
    try { const result = await getTodo(id); if (current()) setDetail(result); }
    catch (error) { if (current()) setDetailError(errorText(error, '待办详情加载失败')); }
    finally { if (current()) setDetailLoading(false); }
  }
  function closeDetail() { requests.invalidate('detail'); setDetailId(undefined); setDetail(undefined); }

  function execute(item: TodoItem, action: 'read' | 'done' | 'cancel') {
    return submission.run(async () => {
      const current = requests.begin('mutation');
      setActionError(undefined);
      try {
        const result = await (action === 'read' ? markTodoRead : action === 'done' ? completeTodo : cancelTodo)(item.id);
        if (!current()) return;
        setDetail(existing => existing?.id === result.id ? result : existing);
        await load();
        if (current()) setConfirmation(undefined);
      } catch (error) { if (current()) setActionError(errorText(error, '待办操作失败')); }
    });
  }

  const columns: ColumnsType<TodoItem> = [
    { title: '待办', dataIndex: 'title', width: 260 },
    { title: '状态', dataIndex: 'status', width: 110, render: (value: TodoStatus) => <Tag>{statusLabels[value]}</Tag> },
    { title: '优先级', dataIndex: 'priority', width: 90, render: (value: TodoItem['priority']) => priorityLabels[value] },
    { title: '已读', key: 'read', width: 90, render: (_, item) => item.readAt ? '已读' : '未读' },
    { title: '创建时间', dataIndex: 'openedAt', width: 200, render: formatDateTime },
    { title: '操作', key: 'actions', width: 280, render: (_, item) => <Space wrap>
      <Button type="link" aria-label="查看待办" disabled={submission.pending} onClick={() => void openDetail(item.id)}>查看</Button>
      {item.status === 'OPEN' && <>
        <PermissionGate permissions={['todo:item:done']}><Button type="link" aria-label="完成待办" disabled={submission.pending} onClick={event => confirmAction(item, 'done', event.currentTarget)}>完成</Button></PermissionGate>
        <PermissionGate permissions={['todo:item:cancel']}><Button type="link" danger aria-label="取消待办" disabled={submission.pending} onClick={event => confirmAction(item, 'cancel', event.currentTarget)}>取消</Button></PermissionGate>
      </>}
    </Space> }
  ];

  function resetFilters() {
    form.setFieldsValue({ status: 'OPEN' });
    setStatus('OPEN');
    setPageNo(1);
  }

  return <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
    <ConsolePageHeader title="我的待办" description="显示分派给当前用户、角色或组织的待办。完成和取消仅关闭待办，业务办理请进入所属功能。" />
    {actionError && !confirmation && !detailId && <Alert type="error" showIcon message={actionError} />}
    <FilterPanel applied={{ 待办状态: statusLabels[status] }} onClear={status === 'OPEN' ? undefined : resetFilters} clearLabel="恢复待处理" disabled={submission.pending}><Form form={form} layout="inline" initialValues={{ status: 'OPEN' }} disabled={submission.pending} onFinish={values => { requests.invalidate('list'); setStatus(values.status); setPageNo(1); }}>
      <Form.Item name="status" label="待办状态"><Select aria-label="待办状态" style={{ width: 160 }} options={Object.entries(statusLabels).map(([value, label]) => ({ value, label }))} /></Form.Item>
      <Form.Item><Space><Button type="primary" htmlType="submit">查询</Button><Button onClick={resetFilters}>重置</Button><Button loading={loading} onClick={() => void load()}>刷新</Button></Space></Form.Item>
    </Form></FilterPanel>
    <DataTableShell
      recordLayout={{ title: 'title', status: 'status' }}
      ariaLabel="待办列表" columns={columns} dataSource={page.items} loading={loading} error={listError} onRetry={() => void load()} emptyText="当前状态下没有可见待办" pagination={{ pageNo: page.pageNo, pageSize: page.pageSize, total: page.total, onChange: onTablePageChange }} />
    <Drawer open={detailId !== undefined} title="待办详情" aria-label="待办详情" onClose={closeDetail} closable={!submission.pending} maskClosable={!submission.pending} keyboard={!submission.pending} destroyOnHidden extra={<Button disabled={submission.pending} onClick={closeDetail}>关闭详情</Button>}>
      {detailLoading ? <Spin aria-label="正在加载待办详情" /> : detailError ? <Alert type="error" showIcon message={detailError} action={<Button onClick={() => detailId && void openDetail(detailId)}>重试详情</Button>} /> : detail ? <Space direction="vertical" size={16} style={{ width: '100%' }}>
        {actionError && <Alert type="error" showIcon message={actionError} />}
        <Descriptions column={1} bordered size="small">
          <Descriptions.Item label="标题">{detail.title}</Descriptions.Item><Descriptions.Item label="摘要">{detail.summary ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="状态">{statusLabels[detail.status]}</Descriptions.Item><Descriptions.Item label="优先级">{priorityLabels[detail.priority]}</Descriptions.Item>
          <Descriptions.Item label="已读">{detail.readAt ? '已读' : '未读'}</Descriptions.Item><Descriptions.Item label="创建时间">{formatDateTime(detail.openedAt)}</Descriptions.Item>
          <Descriptions.Item label="业务类型">{detail.bizType}</Descriptions.Item><Descriptions.Item label="业务引用">{detail.bizId}</Descriptions.Item>
          {detail.closedAt && <Descriptions.Item label="关闭时间">{formatDateTime(detail.closedAt)}</Descriptions.Item>}
          {detail.closeReason && <Descriptions.Item label="关闭原因">{detail.closeReason === 'AUTO_BIZ' ? '业务事件自动关闭' : '手动关闭'}</Descriptions.Item>}
        </Descriptions>
        {!detail.readAt && <PermissionGate permissions={['todo:item:read']}><Button loading={submission.pending} onClick={() => void execute(detail, 'read')}>标为已读</Button></PermissionGate>}
      </Space> : <Empty description="暂无待办详情" />}
    </Drawer>
    <Modal destroyOnHidden open={confirmation !== undefined} afterClose={() => confirmationOpener.current?.()} title={confirmation?.action === 'done' ? '完成待办' : '取消待办'} onCancel={() => { setConfirmation(undefined); setActionError(undefined); }} onOk={() => confirmation && execute(confirmation.item, confirmation.action)} okText={confirmation?.action === 'done' ? '确认完成' : '确认取消'} cancelText="返回" confirmLoading={submission.pending} maskClosable={!submission.pending} keyboard={!submission.pending} closable={!submission.pending} cancelButtonProps={{ disabled: submission.pending }} okButtonProps={{ danger: confirmation?.action === 'cancel' }}>
      <Typography.Paragraph>{confirmation?.item.title}</Typography.Paragraph>
      <Typography.Paragraph>仅关闭这条待办，业务状态由所属功能办理。</Typography.Paragraph>
      {actionError && <Alert type="error" showIcon message={actionError} />}
    </Modal>
  </Space>;
}
function errorText(error: unknown, fallback: string) { return error instanceof Error && error.message ? error.message : fallback; }
