import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Input, Select, Space } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../../shared/api/httpClient';
import * as api from '../../shared/api/identitySyncApi';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import type { DirectoryIdentity, DirectorySyncRun } from '../../shared/api/identitySyncApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { useDialogTarget } from '../../shared/hooks/useDialogTarget';
import { restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { formatDateTime } from '../../shared/utils/dateTime';
import { IdentityBindingDialog } from './IdentityBindingDialog';
import { IdentitySyncRunDetails, syncStatusLabels } from './IdentitySyncRunDetails';

function needsReadback(reason: unknown) {
  return !(reason instanceof ApiError) || reason.kind === 'network' || reason.kind === 'server' || reason.status === 409;
}

export function IdentitySyncPanel({ canRun, canBind, canUnbind }: { canRun: boolean; canBind: boolean; canUnbind: boolean }) {
  const requests = useRequestEpoch(), lock = useSubmissionLock();
  const [sources, setSources] = useState<Awaited<ReturnType<typeof api.listDirectorySources>>>(), [source, setSource] = useState<string>();
  const [sourceError, setSourceError] = useState(false), [actionError, setActionError] = useState('');
  const [runs, setRuns] = useState<PageResult<DirectorySyncRun>>(), [identities, setIdentities] = useState<PageResult<DirectoryIdentity>>();
  const [runQuery, setRunQuery] = useState({ pageNo: 1, pageSize: 20 }), [identityQuery, setIdentityQuery] = useState({ pageNo: 1, pageSize: 20 });
  const [keyword, setKeyword] = useState(''), [filter, setFilter] = useState(''), [detail, setDetail] = useState<string>();
  const binding = useDialogTarget<DirectoryIdentity>();
  const [bindingNotice, setBindingNotice] = useState('');
  const [unconfirmed, setUnconfirmed] = useState(() => new Map<string, string>());
  const retryId = source ? unconfirmed.get(source) : undefined;
  const startButton = useRef<HTMLButtonElement>(null);
  const runsRegion = useRef<HTMLDivElement>(null);
  const runButtons = useRef(new Map<string, HTMLElement>());
  const returnTo = useRef<string>();
  const identitiesRegion = useRef<HTMLDivElement>(null);
  const [runError, setRunError] = useState(''), [identityError, setIdentityError] = useState(''), [runLoading, setRunLoading] = useState(false), [identityLoading, setIdentityLoading] = useState(false);
  const loadSources = useCallback(async () => {
    const current = requests.begin('sources'); setSourceError(false);
    try { const result = await api.listDirectorySources(); if (current()) { setSources(result); setSource(result[0]?.sourceCode); } }
    catch { if (current()) setSourceError(true); }
  }, [requests]);
  const loadRuns = useCallback(async () => {
    const current = requests.begin('runs'); setRunLoading(true); setRunError('');
    try { const result = await api.pageDirectorySyncRuns(runQuery); if (current()) setRuns(result); }
    catch { if (current()) setRunError('同步记录加载失败'); } finally { if (current()) setRunLoading(false); }
  }, [requests, runQuery]);
  const loadIdentities = useCallback(async () => {
    const current = requests.begin('identities'); if (!source) { setIdentities(undefined); return; }
    setIdentityLoading(true); setIdentityError(''); setBindingNotice('');
    try {
      const result = await api.pageDirectoryIdentityCandidates(source, { ...identityQuery, keyword: filter });
      if (!current()) return;
      setIdentities(result);
      return result;
    }
    catch { if (current()) setIdentityError('来源身份加载失败'); } finally { if (current()) setIdentityLoading(false); }
  }, [requests, source, identityQuery, filter]);
  useEffect(() => { void loadSources(); }, [loadSources]);
  useEffect(() => { void loadRuns(); }, [loadRuns]);
  useEffect(() => { void loadIdentities(); }, [loadIdentities]);
  useLayoutEffect(() => {
    const origin = returnTo.current;
    if (!origin || detail) return;
    returnTo.current = undefined;
    const target = origin === 'start' ? startButton.current : runButtons.current.get(origin);
    restoreOverlayFocus(() => target ?? runsRegion.current);
  }, [detail]);

  function searchIdentities() {
    if (!source) return;
    setFilter(keyword);
    setIdentityQuery({ pageNo: 1, pageSize: 20 });
  }
  function start() {
    if (!canRun || !source) return;
    const code = source;
    void lock.run(async () => {
      const current = requests.begin('action');
      setActionError('');
      const requestId = retryId ?? crypto.randomUUID();
      try {
        const run = await api.startDirectorySync(code, requestId);
        if (!current()) return;
        setUnconfirmed(previous => {
          const next = new Map(previous);
          next.delete(code);
          return next;
        });
        returnTo.current = 'start';
        setDetail(run.runId);
        void loadRuns();
      } catch (reason) {
        if (!current()) return;
        if (!(reason instanceof ApiError) || reason.kind === 'network' || reason.kind === 'server') {
          setUnconfirmed(previous => new Map(previous).set(code, requestId));
        } else {
          setActionError(reason.message);
        }
      }
    });
  }
  async function readBinding(identity: DirectoryIdentity) {
    const result = await loadIdentities();
    return result?.items.find(row => row.identityId === identity.identityId &&
      row.sourceCode === identity.sourceCode && row.externalUuid === identity.externalUuid);
  }

  async function checkBinding(identity: DirectoryIdentity, userId: string, reason: unknown) {
    if (!needsReadback(reason)) return 'rejected';
    const current = requests.begin('action');
    const row = await readBinding(identity);
    if (!current()) return 'closed';
    if (row?.status === 'ACTIVE' && row.bindingStatus === 'UNBOUND') return 'unbound';
    if (!row || row.status !== 'ACTIVE' || row.bindingStatus !== 'BOUND' || row.userId !== userId) {
      setBindingNotice('未能确认所选用户的关联，请核对当前来源身份。');
    }
    binding.handoff();
    return 'closed';
  }

  function unbind(identity: DirectoryIdentity) {
    if (!canUnbind) return;
    void lock.run(async () => {
      const current = requests.begin('action');
      setBindingNotice('');
      try {
        await api.unbindDirectoryIdentity(identity.identityId);
        if (current()) void loadIdentities();
      } catch (reason) {
        if (!current()) return;
        if (!needsReadback(reason)) {
          setBindingNotice('解绑失败，请刷新身份状态后重试');
          return;
        }
        const row = await readBinding(identity);
        if (!current() || row?.bindingStatus === 'UNBOUND') return;
        setBindingNotice(row
          ? '当前仍有关联，请核对本地用户后再尝试解绑。'
          : '未能确认解绑结果，请重新查询来源身份。');
      }
    });
  }
  return <Space direction="vertical" style={{ width: '100%' }}>
    <ConsolePageHeader title="内部员工同步" description={<>同步公司内部员工到本地用户。需要业务访问权限时，请到<Link to="/platform/tenants">租户管理</Link>配置用户授权。</>} />
    {actionError && <Alert type="error" message={actionError} />}
    {detail ? <IdentitySyncRunDetails key={detail} runId={detail} onBack={() => { setDetail(undefined); void loadRuns(); void loadIdentities(); }} /> : <>
      {sourceError && <Alert type="error" message="来源加载失败" action={<Button onClick={() => void loadSources()}>重试来源</Button>} />}
      {sources?.length === 0 && <Alert type="warning" message="尚未配置可用的内部员工来源" />}
      {canRun && retryId && (
        <Alert type="warning" showIcon message="未收到本次同步的确认"
          description="点击“重试同步”会使用本次请求编号。已受理的请求会打开原执行记录。" />
      )}
      <Space wrap><Select aria-label="内部员工来源" placeholder="选择来源" value={source} disabled={lock.pending} style={{ minWidth: 200 }} options={sources?.map(s => ({ value: s.sourceCode, label: s.displayName }))} onChange={code => { requests.invalidate('identities'); setIdentities(undefined); setActionError(''); setSource(code); setIdentityQuery({ pageNo: 1, pageSize: 20 }); binding.close(); }} />
        {canRun && <Button ref={startButton} type="primary" loading={lock.pending} disabled={!source} onClick={start}>
          {retryId ? '重试同步' : '开始同步'}
        </Button>}
        <Button onClick={() => { void loadRuns(); void loadIdentities(); }} disabled={lock.pending}>刷新列表</Button></Space>
      <DataTableShell
        recordLayout={{ title: 'sourceCode', status: 'status' }}
        regionRef={runsRegion}
        title="同步记录" loading={runLoading} error={runError} onRetry={() => void loadRuns()} dataSource={(runs?.items ?? []).map(run => ({ ...run, id: run.runId }))}
        columns={[{ title: '来源', dataIndex: 'sourceCode' }, { title: '状态', key: 'status', render: (_, run) => syncStatusLabels[run.status] }, { title: '已处理', dataIndex: 'processedCount' }, { title: '提交时间', dataIndex: 'requestedAt', render: formatDateTime }, { title: '操作', key: 'actions', render: (_, run) => <Button
            ref={node => { if (node) runButtons.current.set(run.runId, node); else runButtons.current.delete(run.runId); }}
            disabled={lock.pending}
            onClick={() => { returnTo.current = run.runId; setDetail(run.runId); }}
          >查看详情</Button> }]}
        pagination={{ ...runQuery, total: runs?.total ?? 0, onChange: (pageNo, pageSize) => setRunQuery({ pageNo, pageSize }) }} />
      {bindingNotice && <Alert type="warning" showIcon message={bindingNotice} />}
      <DataTableShell
        recordLayout={{ title: 'externalUuid', status: 'status' }}
        regionRef={identitiesRegion}
        title="来源身份与本地用户" loading={identityLoading} error={identityError} onRetry={() => void loadIdentities()} emptyText={!source ? '请先选择来源' : filter.trim() ? '未找到匹配的来源身份' : '暂无来源身份，请先执行同步'}
        toolbar={<Space wrap>
          <Input aria-label="搜索来源身份" placeholder="搜索来源 UUID" value={keyword}
            onChange={e => setKeyword(e.target.value)}
            onPressEnter={event => { if (!event.nativeEvent.isComposing) searchIdentities(); }} />
          <Button disabled={!source} onClick={searchIdentities}>查询</Button>
        </Space>}
        dataSource={(identities?.items ?? []).map(identity => ({ ...identity, id: identity.identityId }))}
        columns={[{ title: '来源 UUID', dataIndex: 'externalUuid' }, { title: '本地用户', key: 'user', render: (_, identity) => identity.displayName ?? identity.username ?? '尚未绑定' },
          { title: '来源状态', key: 'status', render: (_, identity) => identity.status === 'ACTIVE' ? '在职' : '已离职' }, { title: '维护方式', key: 'maintenance', render: (_, identity) => identity.maintenanceMode === 'DIRECTORY_MANAGED' ? '目录管理用户' : '仅登录身份关联' },
          { title: '操作', key: 'actions', render: (_, identity) => identity.bindingStatus === 'UNBOUND' ? canBind && identity.status === 'ACTIVE' && <Button disabled={lock.pending} onClick={() => binding.show(identity)}>绑定用户</Button> : canUnbind && <ActionPopconfirm title="解绑后，该来源的登录会话将失效，是否继续？" onConfirm={() => unbind(identity)}><Button disabled={lock.pending} danger>解绑</Button></ActionPopconfirm> }]}
        pagination={{ ...identityQuery, total: identities?.total ?? 0, onChange: (pageNo, pageSize) => setIdentityQuery({ pageNo, pageSize }) }} />
    </>}
    {binding.value && (
      <IdentityBindingDialog key={binding.value.identityId} identity={binding.value}
        open={binding.open} onClose={binding.close} focusTriggerAfterClose={binding.focusTriggerAfterClose}
        afterClose={() => {
          binding.afterClose();
          if (!binding.focusTriggerAfterClose) {
            // The former binding button becomes an unbind action. Wait for the closing portal to release focus.
            window.requestAnimationFrame(() => {
              if (document.activeElement === document.body) restoreOverlayFocus(() => identitiesRegion.current);
            });
          }
        }}
        onBindingFailure={checkBinding}
        onBound={() => { binding.handoff(); void loadIdentities(); }}
      />
    )}
  </Space>;
}
