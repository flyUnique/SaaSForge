import { CopyableText } from '../../shared/design/CopyableText';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Card, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, useState, type MouseEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';

import { installationListOwner, readInstallationListSource, releaseTargetSectionId } from '../../features/metadata-release/installationListNavigation';
import { captureListSource } from '../../shared/utils/listReturn';
import { useActionGroupFocus } from '../../shared/hooks/useActionGroupFocus';
import { useListScrollRestore } from '../../shared/hooks/useListScrollRestore';
import { ReleasePromotionWizard } from '../../features/metadata-release/ReleasePromotionWizard';
import { ReleaseBundleHistoryDrawer } from '../../features/metadata-release/ReleaseBundleHistoryDrawer';
import { ReleaseTargetCreateModal } from '../../features/metadata-release/ReleaseTargetCreateModal';
import { ReleasePublicationStatus } from '../../features/metadata-release/ReleasePublicationStatus';
import { ReleaseTypeCatalog } from '../../features/metadata-release/ReleaseTypeCatalog';
import { releaseDisplayCode, releaseRootSummary } from '../../features/metadata-release/releaseResourceAdapters';
import { ReleaseTargetCredentialModal } from '../../features/metadata-release/ReleaseTargetCredentialModal';
import { useReleaseScopes } from '../../features/metadata-release/useReleaseScopes';
import { useCredentialSelectionAccess } from '../../features/credentials/useCredentialSelectionAccess';
import { useAuth } from '../../features/auth/AuthProvider';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { usePermission } from '../../features/permissions/usePermission';
import { listInstallations, listReleaseBundles, listReleaseTargets } from '../../shared/api/metadataReleaseApi';
import type { InstallationView, ReleaseBundleHistoryItem, ReleaseTargetView } from '../../shared/api/metadataReleaseApi';
import { CREDENTIAL_WORKSPACE_PATH } from '../../menu';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';

export function MetadataReleasesPage() {
  const { me, sessionVersion, isSwitchingTenant } = useAuth();
  const epoch = installationListOwner(me?.app?.appId, me?.tenant.tenantId, sessionVersion);
  return isSwitchingTenant ? <Alert type="info" showIcon message="正在切换租户…" /> : <MetadataReleasesContent key={epoch} owner={epoch} />;
}

function MetadataReleasesContent({ owner }: { owner: string }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [source] = useState(() => readInstallationListSource(location.state?.listRestore, owner));
  const listHref = location.pathname + location.search;
  const { me } = useAuth();
  const scopes = useReleaseScopes();
  const credentials = useCredentialSelectionAccess('app');
  const canReadTargets = usePermission(['metadata-release:target:read']) && scopes.targets;
  const canReadAppCredentials = credentials.canRead;
  const canWriteTargets = usePermission(['metadata-release:target:write']) && scopes.targets && credentials.canSelect;
  const canReadBundles = usePermission(['metadata-release:bundle:read']) && scopes.bundles;
  const canReadInstallations = usePermission(['metadata-release:installation:read']) && scopes.installations;
  const [installations, setInstallations] = useState<InstallationView[]>([]);
  const [targets, setTargets] = useState<ReleaseTargetView[]>([]);
  const [bundles, setBundles] = useState<ReleaseBundleHistoryItem[]>([]);
  const [nextBeforeId, setNextBeforeId] = useState<string | null>(null);
  const [bundleCursors, setBundleCursors] = useState<string[]>(source?.bundleCursors ?? []);
  const bundlePageNo = bundleCursors.length + 1;
  const [historyLoading, setHistoryLoading] = useState(canReadBundles);
  const [bundleFailure, setBundleFailure] = useState<{ message: string; cursor?: string; page: number }>();
  const [targetFailure, setTargetFailure] = useState<string>();
  const [installationFailure, setInstallationFailure] = useState<string>();
  const historySequence = useRef(0);
  const historyFocus = useActionGroupFocus(historyLoading);
  const bundleResults = useRef<HTMLDivElement>(null);
  const bundleSteps = useRef<HTMLDivElement>(null);
  const bundleRetry = useRef<HTMLButtonElement>(null);
  const [selectedBundleId, setSelectedBundleId] = useState<string>();
  const [installationPageNo, setInstallationPageNo] = useState(source?.pageNo ?? 1);
  const [installationTotal, setInstallationTotal] = useState(0);
  const [installationLoading, setInstallationLoading] = useState(canReadInstallations);
  const [installationLoaded, setInstallationLoaded] = useState(false);
  const [installationRefresh, setInstallationRefresh] = useState(0);
  const [targetPageNo, setTargetPageNo] = useState(source?.targetPageNo ?? 1);
  const [targetTotal, setTargetTotal] = useState(0);
  const [targetLoading, setTargetLoading] = useState(canReadTargets);
  const [targetRefresh, setTargetRefresh] = useState(0);
  useListScrollRestore(source?.scrollY, installationLoaded && !installationLoading && !historyLoading && !targetLoading);
  const targetFocus = useActionGroupFocus(targetLoading);
  const targetSection = targetFocus.group.ref;
  const targetRetry = useRef<HTMLButtonElement>(null);
  const installationFocus = useActionGroupFocus(installationLoading);
  const installationRetry = useRef<HTMLButtonElement>(null);
  const installationRefreshButton = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (source?.pageNo || !canReadTargets || location.hash !== `#${releaseTargetSectionId}`) return;
    const section = targetSection.current;
    if (!section) return;
    section.focus({ preventScroll: true });
    section.scrollIntoView?.({ block: 'start' });
  }, [canReadTargets, location.hash, location.key, source?.pageNo, targetSection]);
  const [promotionOpen, setPromotionOpen] = useState(false);
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(promotionOpen);
  const [targetCreateOpen, setTargetCreateOpen] = useState(false);
  const [keyTarget, setKeyTarget] = useState<{ target: ReleaseTargetView; opener: HTMLElement }>();
  useEffect(() => {
    if (!canWriteTargets) setTargetCreateOpen(false);
    if (!canWriteTargets || !canReadTargets) setKeyTarget(undefined);
  }, [canWriteTargets, canReadTargets]);

  async function loadBundles(beforeId?: string, nextPageNo = 1) {
    const sequence = ++historySequence.current;
    setHistoryLoading(true);
    setBundleFailure(undefined);
    try {
      const page = await listReleaseBundles(beforeId);
      if (historySequence.current !== sequence) return;
      setBundles(page.items);
      setNextBeforeId(page.nextBeforeId);
      setBundleCursors(current => beforeId ? [...current.slice(0, nextPageNo - 2), beforeId] : []);
    } catch (caught) {
      if (historySequence.current === sequence) setBundleFailure({
        message: caught instanceof Error ? caught.message : '发布包历史加载失败', cursor: beforeId, page: nextPageNo
      });
    } finally { if (historySequence.current === sequence) setHistoryLoading(false); }
  }

  useEffect(() => {
    setBundles([]);
    setNextBeforeId(null);
    setSelectedBundleId(undefined);
    const cursors = source?.bundleCursors ?? [];
    if (canReadBundles) void loadBundles(cursors[cursors.length - 1], cursors.length + 1);
    return () => { historySequence.current += 1; };
  }, [canReadBundles, me?.app?.appId, source]);

  useEffect(() => {
    setInstallations([]);
    setInstallationLoaded(false);
    if (!canReadInstallations) return undefined;
    let active = true;
    setInstallationLoading(true);
    setInstallationFailure(undefined);
    void listInstallations(installationPageNo, 10).then((page) => {
      if (active) {
        setInstallations(page.items);
        setInstallationTotal(page.total);
        setInstallationLoaded(true);
      }
    })
      .catch((caught) => { if (active) setInstallationFailure(caught instanceof Error ? caught.message : '安装记录加载失败'); })
      .finally(() => { if (active) setInstallationLoading(false); });
    return () => { active = false; };
  }, [canReadInstallations, me?.app?.appId, installationPageNo, installationRefresh]);

  // Keep the keyed opener mounted while reconciling a write on this page.
  useEffect(() => { setTargets([]); }, [canReadTargets, targetPageNo]);

  useEffect(() => {
    if (!canReadTargets) return undefined;
    let active = true;
    setTargetLoading(true);
    setTargetFailure(undefined);
    void listReleaseTargets(targetPageNo, 10).then((page) => {
      if (active) { setTargets(page.items); setTargetTotal(page.total); }
    })
      .catch((caught) => { if (active) setTargetFailure(caught instanceof Error ? caught.message : '目标环境加载失败'); })
      .finally(() => { if (active) setTargetLoading(false); });
    return () => { active = false; };
  }, [canReadTargets, me?.app?.appId, targetPageNo, targetRefresh]);

  function refreshInstallations(event: MouseEvent<HTMLElement>) {
    installationFocus.remember(event.currentTarget);
    installationFocus.focusResult(() => installationRetry.current ?? installationRefreshButton.current);
    setInstallationLoading(true);
    setInstallationRefresh(value => value + 1);
  }

  function followTargetAction(trigger: HTMLElement) {
    targetFocus.remember(trigger);
    targetFocus.focusResult(() => targetRetry.current ?? (trigger.isConnected ? trigger : targetSection.current));
  }

  function recheckTargets() {
    setTargetLoading(true);
    setTargetRefresh(value => value + 1);
  }

  function refreshNewestTargets() {
    setTargetPageNo(1);
    setTargetRefresh(value => value + 1);
  }

  function openInstallation(path: string) {
    const listSource = {
      ...captureListSource(location), owner, pageNo: installationPageNo, targetPageNo, bundleCursors
    };
    // The browser restores the current entry. The detail's own return button uses the same snapshot.
    navigate(listSource.href, { replace: true, state: { ...location.state, listRestore: listSource } });
    navigate(path, { state: { returnTo: listHref, listSource } });
  }

  function followBundlePage(event: MouseEvent<HTMLElement>) {
    const control = event.currentTarget;
    const keepStep = event.detail === 0 && bundleSteps.current?.contains(control);
    historyFocus.remember(control);
    historyFocus.focusResult(() => {
      if (bundleRetry.current) return bundleRetry.current;
      if (!keepStep) return bundleResults.current;
      return control.isConnected && control.matches(':enabled') ? control
        : bundleSteps.current?.querySelector<HTMLButtonElement>('button:enabled') ?? bundleResults.current;
    });
  }

  function changeBundlePage(event: MouseEvent<HTMLElement>, nextPageNo: number) {
    const cursor = nextPageNo > bundlePageNo ? nextBeforeId ?? undefined : bundleCursors[nextPageNo - 2];
    if (nextPageNo > bundlePageNo && !cursor) return;
    followBundlePage(event);
    void loadBundles(cursor, nextPageNo);
  }

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader title="跨环境元数据发布"
        description="选择已发布的元数据版本，检查依赖并推送至已登记目标；目标环境完成配置、预检和安装。"
        primaryAction={<PermissionGate permissions={['metadata-release:bundle:read', 'metadata-release:bundle:write']} mode="all" fallback="disabled">
          {(allowed) => <Button type="primary" disabled={!allowed || !canReadBundles} onClick={(event) => {
            captureOpener(event.currentTarget); setPromotionOpen(true);
          }}>创建跨环境发布</Button>}
        </PermissionGate>} />
      {canReadBundles && <Card {...historyFocus.group} title="源环境发布包" extra={<Button onClick={() => {
        void loadBundles();
      }} loading={historyLoading}>刷新</Button>}>
        <Typography.Paragraph type="secondary">生成的发布包会保留在源环境。未推送的包可直接打开并选择目标，无需重新生成。</Typography.Paragraph>
        {bundleFailure ? <Alert type="error" showIcon message={bundleFailure.message}
          action={<Button ref={bundleRetry} onClick={event => {
            followBundlePage(event);
            void loadBundles(bundleFailure.cursor, bundleFailure.page);
          }}>重试加载发布包</Button>} /> : <>
        <div ref={bundleResults} role="region" tabIndex={-1} aria-label={`发布包第 ${bundlePageNo} 页`}>
          <ResponsiveTable
            recordLayout={{ title: 'roots', status: 'status', fields: ['bundleId', 'createdAt'] }}
            size="small" scroll={{ x: 'max-content' }} rowKey="bundleId" pagination={false} dataSource={bundles} loading={historyLoading}
            locale={{ emptyText: historyLoading ? null : '暂无已生成的发布包' }} columns={[
              { title: '资源', dataIndex: 'roots', render: (roots: ReleaseBundleHistoryItem['roots']) =>
                roots.length === 0 ? '未识别根资源' : roots.map((root) => <div key={`${root.key.resourceType}:${root.key.resourceCode}:${root.version}`}>
                  {releaseDisplayCode(root.key)}<Typography.Text type="secondary"> · {root.version}</Typography.Text>
                </div>) },
              { title: '发布包 ID', dataIndex: 'bundleId', render: (value: string) => <CopyableText label="发布包 ID" value={value} /> },
              { title: '打包资源数', dataIndex: 'artifactCount' },
              { title: '生成时间', dataIndex: 'createdAt', render: (value: string) => new Date(value).toLocaleString() },
              { title: '推送状态', key: 'status', render: (_: unknown, row: ReleaseBundleHistoryItem) =>
                <Tag color={row.receivedCount !== '0' ? 'green' : row.pushCount !== '0' ? 'blue' : 'default'}>
                  {row.receivedCount !== '0' ? '已接收' : row.pushCount !== '0' ? '推送待确认' : '未推送'}
                </Tag> },
              { title: '操作', key: 'actions', render: (_: unknown, row: ReleaseBundleHistoryItem) =>
                <Button type="link" onClick={() => setSelectedBundleId(row.bundleId)}>查看并推送</Button> }
            ]} />
        </div>
        <Space ref={bundleSteps} wrap style={{ marginTop: 12 }}>
          <Button disabled={bundlePageNo === 1 || historyLoading} onClick={event => changeBundlePage(event, bundlePageNo - 1)}>上一页</Button>
          <Typography.Text role="status">第 {bundlePageNo} 页</Typography.Text>
          <Button disabled={!nextBeforeId || historyLoading} onClick={event => changeBundlePage(event, bundlePageNo + 1)}>下一页</Button>
        </Space>
        </>}
      </Card>}
      {canReadBundles && <ReleaseTypeCatalog appId={me?.app?.appId ?? ''} />}
      {(canReadTargets || canWriteTargets) && <Card {...targetFocus.group} id={releaseTargetSectionId}
        role="region" aria-label="目标环境登记" className="console-responsive-card" title="目标环境登记" extra={canWriteTargets && (
        <Button disabled={!me?.app?.appCode} onClick={() => setTargetCreateOpen(true)}>登记目标环境</Button>
      )}>
        <Typography.Paragraph type="secondary">先在目标服务创建专用 API Key，再保存到当前 App 的通用凭据。登记时会核对目标环境和 App。</Typography.Paragraph>
        {canReadTargets && targetFailure && <Alert type="error" showIcon message={targetFailure}
          action={<Button ref={targetRetry} onClick={event => {
            followTargetAction(event.currentTarget);
            recheckTargets();
          }}>重试加载目标环境</Button>} />}
        {canReadTargets && !targetFailure && (
          <ResponsiveTable
            recordLayout={{ title: 'targetCode', status: 'status', fields: ['targetAppCode', 'serviceBaseUrl'] }}
            size="small" scroll={{ x: 'max-content' }} rowKey="targetId" loading={targetLoading} dataSource={targets}
          pagination={{ current: targetPageNo, pageSize: 10, total: targetTotal, showSizeChanger: false,
            onChange: setTargetPageNo }}
          locale={{ emptyText: targetLoading ? null : '当前 App 尚未登记目标环境' }} columns={[
            { title: '目标代码', dataIndex: 'targetCode' },
            { title: '目标 App', dataIndex: 'targetAppCode' },
            { title: '服务地址', dataIndex: 'serviceBaseUrl' },
            ...(canReadAppCredentials ? [{ title: 'App 凭据', key: 'credential', render: (_: unknown, row: ReleaseTargetView) =>
              row.credential ? <Link to={`${CREDENTIAL_WORKSPACE_PATH}?tab=app`}>{row.credential.name} · v{row.credential.materialVersion}</Link> : '—' }] : []),
            { title: '状态', dataIndex: 'status', render: (value: string) => <Tag color={value === 'ACTIVE' ? 'success' : 'default'} title={value}>
              {value === 'ACTIVE' ? '已启用' : value === 'DISABLED' ? '已停用' : value}
            </Tag> },
            ...(canWriteTargets ? [{ title: '操作', key: 'actions', render: (_: unknown, row: ReleaseTargetView) =>
              <Button type="link" disabled={row.status !== 'ACTIVE'} aria-disabled={targetLoading || undefined}
                onFocus={event => { if (targetLoading) followTargetAction(event.currentTarget); }}
                onClick={event => { if (!targetLoading) setKeyTarget({ target: row, opener: event.currentTarget }); }}>替换 API Key</Button> }] : [])
          ]} />
        )}
      </Card>}
      {canReadInstallations && <Card {...installationFocus.group} title="目标安装记录"
        extra={<Button ref={installationRefreshButton} onClick={refreshInstallations} loading={installationLoading}>刷新</Button>}>
        {installationFailure ? <Alert type="error" showIcon message={installationFailure}
          action={<Button ref={installationRetry} onClick={refreshInstallations}>重试加载安装记录</Button>} /> :
        <ResponsiveTable
          recordLayout={{ title: 'installationId', showTitleLabel: true, status: 'state', fields: ['roots', 'releaseStatus'] }}
          size="small" scroll={{ x: 'max-content' }}
          rowKey="installationId"
          loading={installationLoading}
          pagination={{ current: installationPageNo, pageSize: 10, total: installationTotal,
            showSizeChanger: false, onChange: setInstallationPageNo }}
          dataSource={installations}
          locale={{ emptyText: installationLoading ? null : '暂无目标安装记录；先从源环境创建并推送发布包' }}
          columns={[
            { title: '安装记录', dataIndex: 'installationId', render: (value: string) => <Typography.Text strong>{value}</Typography.Text> },
            { title: '发布资源', key: 'roots', render: (_: unknown, row: InstallationView) => row.roots?.map(releaseRootSummary).join('、') || '资源摘要暂不可用' },
            { title: '发布包', dataIndex: 'bundleId' },
            { title: '安装状态', dataIndex: 'state', render: (value: InstallationView['state']) =>
              <Tag color={value === 'READY' ? 'green' : value === 'FAILED' || value === 'BLOCKED' ? 'red' : 'blue'}>
                {stateLabel(value)}
              </Tag> },
            { title: '发布状态', key: 'releaseStatus', render: (_: unknown, row: InstallationView) =>
              <ReleasePublicationStatus status={row.publicationStatus} pendingRevision={row.pendingPublicationRevision} /> },
            { title: '操作', key: 'actions', render: (_, row) => {
              const path = `/platform/metadata-releases/installations/${row.installationId}`;
              return <Button type="link" data-list-entry={path} onClick={() => openInstallation(path)}>查看</Button>;
            } }
          ]}
        />}
      </Card>}
      <ReleasePromotionWizard open={promotionOpen} returnFocusTo={returnFocusTo} onClose={changes => {
        setPromotionOpen(false);
        if (canReadBundles && changes.requestedBundle) void loadBundles();
        if (changes.refreshTargets) refreshNewestTargets();
      }} />
      <ReleaseBundleHistoryDrawer bundleId={selectedBundleId} onClose={() => setSelectedBundleId(undefined)}
        onPushed={() => void loadBundles(bundleCursors[bundlePageNo - 2], bundlePageNo)} />
      {canWriteTargets && <ReleaseTargetCreateModal open={targetCreateOpen} appCode={me?.app?.appCode}
        onClose={refresh => {
          setTargetCreateOpen(false);
          if (refresh) refreshNewestTargets();
        }} onCreated={refreshNewestTargets} />}
      {canWriteTargets && canReadTargets && keyTarget &&
        <ReleaseTargetCredentialModal key={keyTarget.target.targetId} {...keyTarget}
          returnFocusTo={() => targetRetry.current ?? targetSection.current}
          onClose={refresh => {
            setKeyTarget(undefined);
            if (refresh) recheckTargets();
          }} onUpdated={updated =>
            setTargets(items => items.map(item => item.targetId === updated.targetId ? updated : item))} />}
    </Space>
  );
}

function stateLabel(state: InstallationView['state']) {
  return ({
    RECEIVED: '已接收 · 待预检', PREFLIGHTING: '预检中', BINDING_REQUIRED: '待配置依赖',
    READY_TO_INSTALL: '可安装', INSTALLING: '安装中', READY: '安装就绪',
    CHECK_REQUIRED: '等待目标校验', APPROVAL_REQUIRED: '等待独立审核', PREVIEW_REQUIRED: '等待目标预览',
    BLOCKED: '已阻断', FAILED: '失败'
  } satisfies Record<InstallationView['state'], string>)[state];
}
