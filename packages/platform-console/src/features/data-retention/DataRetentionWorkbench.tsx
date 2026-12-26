import { Alert, Button, DatePicker, Form, Input, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import type { Dayjs } from 'dayjs';
import { useCallback, useEffect, useRef, useState } from 'react';
import { createRetentionHold, listRetentionHolds, listRetentionTargetCatalog, listRetentionTargets, releaseRetentionHold, startRetentionRun } from '../../shared/api/dataRetentionApi';
import type { CreateRetentionHold, RetentionHold, RetentionTarget } from '../../shared/api/dataRetentionApi';
import { ApiError } from '../../shared/api/httpClient';
import type { PageQuery, PageResult } from '../../shared/api/pageTypes';
import { retentionStageAge, retentionStageName } from './retentionPresentation';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../shared/utils/dateTime';
import { isInternalId } from '../../shared/utils/internalId';

type HoldForm = { reason: string; resourceId?: string; holdUntil?: Dayjs };
type Filters = { targetCode?: string; status?: RetentionHold['status'] };
const emptyPage = <T,>(): PageResult<T> => ({ items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false });
const targetScopeLabels: Record<RetentionTarget['resourceScope'], string> = {
  APP: '按应用隔离',
  TENANT: '按租户处理',
  PLATFORM: '平台级处理',
};

export function DataRetentionWorkbench({ tenantId, tenantName, canExecute, canHold, canReadJobs }: {
  tenantId: string; tenantName: string; canExecute: boolean; canHold: boolean; canReadJobs: boolean;
}) {
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const refreshHolds = useRef<HTMLButtonElement>(null);
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const mobile = useMediaQuery('(max-width: 767px)');
  const [targets, setTargets] = useState(emptyPage<RetentionTarget>());
  const [targetQuery, setTargetQuery] = useState({ pageNo: 1, pageSize: 20 });
  const [holdQuery, setHoldQuery] = useState({ pageNo: 1, pageSize: 20 });
  const [filters, setFilters] = useState<Filters>({});
  const [targetLoading, setTargetLoading] = useState(false);
  const [targetError, setTargetError] = useState(false);
  const [targetCatalog, setTargetCatalog] = useState<RetentionTarget[]>([]);
  const [catalogLoading, setCatalogLoading] = useState(false);
  const [catalogError, setCatalogError] = useState(false);
  const [holdTarget, setHoldTarget] = useState<RetentionTarget>();
  const [writeBlocked, setWriteBlocked] = useState(false);
  const [notice, setNotice] = useState<string>();
  const [jobId, setJobId] = useState<string>();
  const [form] = Form.useForm<HoldForm>();
  const [filterForm] = Form.useForm<Filters>();
  const editor = useEditorInteraction({ open: !!holdTarget, identity: holdTarget?.targetCode, busy: lock.pending, onClose: () => setHoldTarget(undefined) });
  const disabled = lock.pending || writeBlocked;

  const loadTargets = useCallback(async () => {
    const current = requests.begin('targets'); setTargetLoading(true); setTargetError(false);
    try { const response = await listRetentionTargets(targetQuery); if (current()) setTargets(response); }
    catch { if (current()) { setTargets(emptyPage()); setTargetError(true); } }
    finally { if (current()) setTargetLoading(false); }
  }, [requests, targetQuery]);
  const readHolds = useCallback(async (query: PageQuery) => {
    const response = await listRetentionHolds({ tenantId, ...query, ...filters });
    if (response.items.some(item => item.tenantId !== tenantId)) throw new Error('Unexpected hold tenant');
    return response;
  }, [tenantId, filters]);
  const changeHoldPage = useCallback((pageNo: number) => setHoldQuery(query => ({ ...query, pageNo })), []);
  const { page: holds, loading: holdLoading, error: holdError, reload: loadHolds } =
    usePageRequest(true, readHolds, holdQuery, '法律保留加载失败', changeHoldPage);
  const loadCatalog = useCallback(async () => {
    const current = requests.begin('targetCatalog'); setCatalogLoading(true); setCatalogError(false);
    try { const response = await listRetentionTargetCatalog(); if (current()) setTargetCatalog(response); }
    catch { if (current()) { setTargetCatalog([]); setCatalogError(true); } }
    finally { if (current()) setCatalogLoading(false); }
  }, [requests]);
  useEffect(() => { void loadTargets(); }, [loadTargets]);
  useEffect(() => { void loadCatalog(); }, [loadCatalog]);

  async function write(action: () => Promise<void>) {
    const current = requests.begin('write');
    setJobId(undefined); setNotice(undefined);
    try { await action(); }
    catch (failure) {
      if (!current()) return;
      const status = failure instanceof ApiError ? failure.status : undefined;
      if (status !== undefined && status >= 400 && status < 500 && status !== 408) throw failure;
      setWriteBlocked(true);
      setNotice('提交结果未知，请先在任务中心或法律保留列表核对。为避免重复执行，本页已暂停新的写入；不会自动重发。');
    }
  }
  function run(target: RetentionTarget, dryRun: boolean) {
    if (!canExecute || disabled) return;
    const coverage = target.resourceScope === 'PLATFORM' ? '按平台级范围处理资源。' : '覆盖平台所管理的多个租户。';
    return lock.run(async () => {
      await confirm({
        title: dryRun ? '确认模拟运行？' : '确认实际执行？',
        content: `${target.targetCode}：${coverage}${dryRun ? '只计算候选与保留情况，不执行删除。' : '按服务端保留策略执行删除，处理完成的数据不能由本页面恢复。'}提交后请查看任务结果与各目标统计。`,
        okText: dryRun ? '确认模拟运行' : '确认实际执行', cancelText: '取消', danger: !dryRun,
        onConfirm: () => write(async () => {
          const current = requests.begin('run-result');
          const result = await startRetentionRun({ dryRun, targetCodes: [target.targetCode] });
          if (!current()) return;
          setJobId(result.jobId); setNotice(`任务已提交：${result.jobId}。尚未确认执行结果，请在任务中心查看。`);
        })
      });
    });
  }
  function release(hold: RetentionHold) {
    if (!canHold || disabled || hold.status !== 'ACTIVE' || hold.tenantId !== tenantId) return;
    return lock.run(async () => {
      await confirm({ title: '释放法律保留？', content: `释放 ${hold.id} 后，${hold.targetCode} 中受此保留保护的数据可能在后续任务中被删除。当前操作不会立即清理数据。`, okText: '确认释放', cancelText: '保留不变', danger: true,
        returnFocusTo: () => refreshHolds.current,
        onConfirm: () => write(async () => {
          const current = requests.begin('release-result');
          const result = await releaseRetentionHold(hold.id);
          if (!current()) return;
          if (result.id !== hold.id || result.tenantId !== tenantId || result.status !== 'RELEASED') throw new Error('Unexpected release result');
          message.success('法律保留已释放'); await loadHolds();
        })
      });
    });
  }
  async function create(values: HoldForm) {
    if (!canHold || disabled || !holdTarget?.holdsSupported) return;
    const targetCode = holdTarget.targetCode;
    const holdUntil = values.holdUntil?.toISOString();
    const expired = new Error('保留时间已过，请返回修改');
    const payload: CreateRetentionHold = { tenantId, targetCode, reason: values.reason.trim(), resourceId: values.resourceId?.trim() || undefined, holdUntil };
    return lock.run(async () => {
      await confirm({ title: '创建法律保留？', content: `当前租户 ${tenantName}（${tenantId}），目标 ${targetCode}，${payload.resourceId ? `资源 ${payload.resourceId}` : '全部资源'}。${holdUntil ? `保留至 ${formatDateTime(holdUntil)}` : '保留有效期不限，需要显式释放。'}`, okText: '确认创建保留', cancelText: '继续编辑',
        canRetry: error => error !== expired,
        getErrorMessage: error => error === expired ? expired.message : '操作失败，请重试',
        onConfirm: () => {
          if (values.holdUntil && values.holdUntil.valueOf() <= Date.now()) throw expired;
          return write(async () => {
            const current = requests.begin('create-result');
            const result = await createRetentionHold(payload);
            if (!current()) return;
            if (result.tenantId !== tenantId || result.targetCode !== targetCode || result.status !== 'ACTIVE') throw new Error('Unexpected hold result');
            editor.markClean(); setHoldTarget(undefined); message.success('法律保留已创建'); await loadHolds();
          });
        }
      });
    });
  }

  const targetColumns: ColumnsType<RetentionTarget & { id: string }> = [
    { title: '资源目标', dataIndex: 'targetCode' },
    { title: '处理范围', dataIndex: 'resourceScope', render: (_, target) => targetScopeLabels[target.resourceScope] },
    { title: '清理阶段与期限', key: 'stages', render: (_, target) => <Space direction="vertical" size={4}>
      {target.stages.map(stage => <Space key={stage.targetCode} wrap>
        <Typography.Text>{retentionStageName(stage)}</Typography.Text>
        <Tag>删除或回收</Tag>
        <Typography.Text type="secondary">{retentionStageAge(stage)}</Typography.Text>
      </Space>)}
    </Space> },
    { title: '操作', key: 'actions', render: (_, target) => <Space wrap>
      {canExecute ? <><Button disabled={disabled} onClick={() => { void run(target, true); }}>模拟运行</Button><Button danger disabled={disabled} onClick={() => { void run(target, false); }}>实际执行</Button></> : null}
      {!target.holdsSupported?<Typography.Text type="secondary">不支持法律保留</Typography.Text>:canHold ? <Button disabled={disabled} onClick={() => setHoldTarget(target)}>创建法律保留</Button> : null}
    </Space> }
  ];
  const holdColumns: ColumnsType<RetentionHold> = [
    { title: '保留 ID', dataIndex: 'id' }, { title: '目标代码', dataIndex: 'targetCode' },
    { title: '资源 ID', dataIndex: 'resourceId', render: value => value ?? '全部资源' }, { title: '原因', dataIndex: 'reason', width: 240 },
    { title: '状态', key: 'status', render: (_, hold) => <Tag>{hold.status === 'RELEASED' ? '已释放' : hold.holdUntil && Date.parse(hold.holdUntil) <= Date.now() ? '已到期' : '有效'}</Tag> },
    { title: '保留至', dataIndex: 'holdUntil', render: value => value ? formatDateTime(value) : '不限期' },
    { title: '创建人', dataIndex: 'createdBy' }, { title: '创建时间', dataIndex: 'createdAt', render: formatDateTime },
    { title: '释放人', dataIndex: 'releasedBy', render: value => value ?? '—' }, { title: '释放时间', dataIndex: 'releasedAt', render: formatDateTime },
    { title: '操作', key: 'actions', render: (_, hold) => canHold && hold.status === 'ACTIVE' ? <Button danger disabled={disabled} onClick={() => { void release(hold); }}>释放保留</Button> : null }
  ];
  function resetFilters() {
    filterForm.resetFields();
    setFilters({});
    setHoldQuery({ ...holdQuery, pageNo: 1 });
  }

  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    <ConsolePageHeader title="数据保留" description={`保留目标与执行策略由服务端注册，运行覆盖平台。法律保留的查询和创建限定当前租户 ${tenantName}（${tenantId}）。`} />
    {notice ? <Alert type={writeBlocked ? 'warning' : 'info'} showIcon message={notice} action={canReadJobs ? <a href={jobId ? `/platform/async-jobs?jobId=${encodeURIComponent(jobId)}` : '/platform/async-jobs'}>查看任务中心</a> : undefined} /> : null}
    <DataTableShell
      recordLayout={{ title: 'targetCode', status: 'resourceScope' }}
      title="保留目标" columns={targetColumns} dataSource={targets.items.map(target => ({ ...target, id: target.targetCode }))} loading={targetLoading} error={targetError ? '保留目标加载失败' : undefined} onRetry={() => { void loadTargets(); }} emptyText="尚未注册保留目标" toolbar={<Button onClick={() => { void loadTargets(); void loadCatalog(); }}>刷新目标</Button>} pagination={{ ...targetQuery, total: targets.total, onChange: (pageNo, pageSize) => setTargetQuery({ pageNo, pageSize }) }} />
    <Typography.Text type="secondary">保留锁覆盖资源的各个清理阶段；到期或释放后，相关数据可能被清理。保留锁不延长验证码等凭据的有效期，也不阻止正常业务销毁秘密。</Typography.Text>
    {catalogError ? <Alert type="error" showIcon message="目标目录加载失败" action={<Button onClick={() => { void loadCatalog(); }}>重试目标目录</Button>} /> : null}
    <FilterPanel label="法律保留筛选" applied={{
      目标: filters.targetCode, 状态: filters.status && (filters.status === 'ACTIVE' ? '未释放（含到期）' : '已释放')
    }} onClear={resetFilters}>
      <Form<Filters> form={filterForm} layout={mobile ? 'vertical' : 'inline'} onFinish={values => { setFilters({ targetCode: values.targetCode, status: values.status }); setHoldQuery({ ...holdQuery, pageNo: 1 }); }}>
        <Form.Item name="targetCode" label="筛选目标代码"><Select showSearch allowClear optionFilterProp="label" style={{ width: mobile ? '100%' : 280 }} loading={catalogLoading} disabled={catalogLoading || catalogError || !targetCatalog.length} placeholder={catalogLoading ? '正在加载目标目录' : targetCatalog.length ? '请选择已注册目标' : '暂无已注册目标'} options={targetCatalog.filter(item=>item.holdsSupported).map(item => ({ value:item.targetCode,label:item.targetCode }))} /></Form.Item>
        <Form.Item name="status" label="保留状态"><Select showSearch optionFilterProp="label" allowClear style={{ width: mobile ? '100%' : 180 }} placeholder="全部状态" options={[{ value: 'ACTIVE', label: '未释放（含到期）' }, { value: 'RELEASED', label: '已释放' }]} /></Form.Item>
        <Form.Item><Space wrap><Button type="primary" htmlType="submit">查询保留</Button><Button onClick={resetFilters}>重置</Button></Space></Form.Item>
      </Form>
    </FilterPanel>
    <DataTableShell
      recordLayout={{
        title: 'targetCode', status: 'status', fields: ['resourceId', 'reason', 'holdUntil'],
        groups: [
          ['targetCode', 'resourceId', 'id'], ['status', 'holdUntil'],
          ['createdAt', 'createdBy'], ['releasedAt', 'releasedBy']
        ]
      }}
      title="法律保留" columns={holdColumns} dataSource={holdError ? [] : holds.items} loading={holdLoading} error={holdError} onRetry={() => { void loadHolds(); }} emptyText="当前租户没有匹配的法律保留" toolbar={<Button ref={refreshHolds} onClick={() => { void loadHolds(); }}>刷新保留</Button>} pagination={{ ...holdQuery, total: holds.total, onChange: (pageNo, pageSize) => setHoldQuery({ pageNo, pageSize }) }} />
    <DetailDrawer title="创建法律保留" open={!!holdTarget} width={560} onClose={() => { void editor.close(); }} closable={!lock.pending} keyboard={!lock.pending} maskClosable={false} destroyOnClose footer={<Space><Button disabled={lock.pending} onClick={() => { void editor.close(); }}>取消</Button><Button type="primary" disabled={disabled} loading={lock.pending} onClick={() => form.submit()}>提交法律保留</Button></Space>}>
      <Typography.Paragraph>当前租户：{tenantName}（{tenantId}）；目标：{holdTarget?.targetCode}</Typography.Paragraph>
      {writeBlocked ? <Alert type="warning" showIcon message="保留提交结果未知，输入已保留。请关闭后刷新法律保留列表核对；本页不会自动重发。" /> : null}
      <Form form={form} layout="vertical" clearOnDestroy onValuesChange={editor.markDirty} scrollToFirstError={{ focus: true }} onFinish={values => { void create(values); }} disabled={disabled}>
        <Form.Item name="reason" label="保留原因" rules={[{ required: true, whitespace: true, message: '请输入保留原因' }, { max: 500, message: '保留原因不能超过 500 字' }]}><Input.TextArea rows={3} maxLength={500} /></Form.Item>
        <Form.Item name="resourceId" label="资源 ID（可选）" extra="留空表示保护此租户内该目标的全部资源。" rules={[{
          validator: (_, value?: string) => !value || isInternalId(value)
            ? Promise.resolve() : Promise.reject(new Error('请输入有效的资源 ID'))
        }]}><Input /></Form.Item>
        <Form.Item name="holdUntil" label="保留至（可选）" extra="按浏览器本地时区选择；留空表示不限期。" rules={[{ validator: (_, value: Dayjs | undefined) => !value || (value.isValid() && value.valueOf() > Date.now()) ? Promise.resolve() : Promise.reject(new Error('请选择未来的保留时间')) }]}><DatePicker showTime format="YYYY-MM-DD HH:mm:ss" style={{ width: '100%' }} placeholder="请选择保留日期与时间" /></Form.Item>
      </Form>
    </DetailDrawer>
  </Space>;
}
