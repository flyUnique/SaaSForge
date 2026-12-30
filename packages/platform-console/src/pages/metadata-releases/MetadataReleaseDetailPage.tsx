import { CopyableText } from '../../shared/design/CopyableText';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { RouteTenantSelect } from '../../features/metadata-release/RouteTenantSelect';
import { ArrowLeftOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Descriptions, Space, Steps, Tag, Typography, theme } from 'antd';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { CSSProperties } from 'react';
import { useLocation, useNavigate, useParams } from 'react-router-dom';

import { useAuth } from '../../features/auth/AuthProvider';
import { installationListOwner, installationListPath, readInstallationListSource } from '../../features/metadata-release/installationListNavigation';
import { EnvironmentBindingEditor } from '../../features/metadata-release/EnvironmentBindingEditor';
import { ExchangeInstallationReviewPanel } from '../../features/metadata-release/ExchangeInstallationReviewPanel';
import { InstallationTaskNotice, useInstallationTask } from '../../features/metadata-release/InstallationTaskNotice';
import { MetadataApplicationPanel } from '../../features/metadata-release/MetadataApplicationPanel';
import { MetadataRoutingPanel } from '../../features/metadata-change/MetadataRoutingPanel';
import { ReleasePublicationStatus } from '../../features/metadata-release/ReleasePublicationStatus';
import { releaseDisplayCode, releaseResourceLabel, releaseRootSummary } from '../../features/metadata-release/releaseResourceAdapters';
import { usePermission } from '../../features/permissions/usePermission';
import { useReleaseScopes } from '../../features/metadata-release/useReleaseScopes';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import {
  getActivationContext, getInstallation, installRelease
} from '../../shared/api/metadataReleaseApi';
import '../../features/metadata-release/metadataReleaseInstallation.css';
import type {
  ActivationContextView, InstallationView, PreflightView
} from '../../shared/api/metadataReleaseApi';

export function MetadataReleaseDetailPage() {
  const { installationId } = useParams<{ installationId: string }>();
  const { me, sessionVersion, isSwitchingTenant } = useAuth();
  const scopes = useReleaseScopes();
  const read = usePermission(['metadata-release:installation:read']);
  const navigate = useNavigate();
  if (!installationId || !/^[1-9]\d*$/.test(installationId)) {
    return <><ConsolePageHeader title="目标版本安装" /><Alert type="error" showIcon message="安装 ID 无效" /></>;
  }
  if (!read || !scopes.installations) {
    return <>
      <ConsolePageHeader title="目标版本安装" />
      <Alert type="info" showIcon message={isSwitchingTenant ? '正在切换租户…' : '当前账号没有安装记录查看权限。'}
        action={<Button onClick={() => navigate(installationListPath)}>返回发布列表</Button>} />
    </>;
  }
  const owner = JSON.stringify([installationId, me?.app?.appId, me?.tenant.tenantId,
    me?.principal.principalType, me?.principal.principalId, sessionVersion]);
  return <InstallationWorkspace key={owner} installationId={installationId} scopeKey={owner} />;
}

function InstallationWorkspace({ installationId, scopeKey }: { installationId: string; scopeKey: string }) {
  const scopes = useReleaseScopes();
  const navigate = useNavigate();
  const location = useLocation();
  const { me, sessionVersion } = useAuth();
  const listSource = readInstallationListSource(location.state?.listSource, installationListOwner(me?.app?.appId, me?.tenant.tenantId, sessionVersion));

  function returnToList() {
    if (listSource) navigate(listSource.href, { state: { listRestore: listSource, restoreListLink: true } });
    else navigate(installationListPath);
  }
  const { token } = theme.useToken();
  const compact = useMediaQuery('(max-width: 640px)');
  const canInstall = usePermission(['metadata-release:installation:install']);
  const canReadRoute = usePermission(['metadata:version-route:read']) && scopes.routes;
  const canWriteRoute=usePermission(['metadata:version-route:write']);
  const canActivateRoute=usePermission(['metadata:version-route:activate']);
  const canPauseRoute=usePermission(['metadata:version-route:pause']);
  const canRollbackRoute=usePermission(['metadata:version-route:rollback']);
  const canReadApplication = usePermission(['metadata-release:application:read']) && scopes.applications;
  const canRevertApplication = usePermission(['metadata-release:application:revert']);
  const [record, setInstallation] = useState<InstallationView>();
  const [checked, setChecked] = useState<{ source: InstallationView; plan?: PreflightView }>();
  // Keep the binding editor mounted while it checks a new plan. The next server read supersedes it.
  const installation: InstallationView | undefined = record && checked?.source === record ? {
    ...record, state: checked.plan?.state ?? 'RECEIVED', planRevision: checked.plan?.planRevision ?? record.planRevision, planDigest: checked.plan?.planDigest
  } : record;
  const [context, setContext] = useState<ActivationContextView>();
  const [contextAttempt, setContextAttempt] = useState(0);
  const [publicationChange, setPublicationChange] = useState(0);
  const [installPending, setInstallPending] = useState(false);
  const [continuation, setContinuation] = useState<{ jobId: string; versionNo: string }>();
  const [recordAttempt, setRecordAttempt] = useState(0);
  const [recordError, setRecordError] = useState<string>();
  const [contextError, setContextError] = useState<string>();
  const [refreshError, setRefreshError] = useState<string>();
  const [publicationError, setPublicationError] = useState<string>();
  const [selectedTab, setSelectedTab] = useState<{ installationId: string; completed: boolean; key: string }>();
  const currentScope = useRef<string>();
  const workspace = useRef<HTMLDivElement>(null);
  const taskAction = useRef<HTMLButtonElement>(null);
  const pendingStatus = useRef<HTMLDivElement>(null);
  const outcome = useRef<HTMLSpanElement>(null);
  const focusAfterRefresh = useRef<boolean | HTMLElement>(false);
  useLayoutEffect(() => {
    currentScope.current = scopeKey;
    return () => { currentScope.current = undefined; };
  }, [scopeKey]);
  const continuationKey = useRef<string>();
  const installationState = installation?.state;
  const recordState = record?.state;
  const waitingForPreparation = installationState === 'APPROVAL_REQUIRED' || installationState === 'CHECK_REQUIRED' || installationState === 'PREVIEW_REQUIRED';
  // A freshly checked plan cannot have a task until the operator starts installation.
  const taskPlan = installation === record || installPending ? installation : undefined;
  const installTask = useInstallationTask(installationId, taskPlan, installPending, continuation?.jobId);
  const installationStarted = installPending || (!waitingForPreparation && Boolean(installTask.job)) || installationState === 'INSTALLING';
  const awaitingInstallation = installPending || (installationStarted
    && (installationState === 'READY_TO_INSTALL' || installationState === 'INSTALLING'));

  useEffect(() => {
    const controller = new AbortController();
    setInstallation(undefined);
    setContext(undefined);
    setInstallPending(false);
    setContinuation(undefined);
    continuationKey.current = undefined;
    setRecordError(undefined);
    setContextError(undefined);
    setRefreshError(undefined);
    setPublicationError(undefined);
    void getInstallation(installationId, controller.signal).then((value) => {
      if (!controller.signal.aborted) setInstallation(value);
    }).catch((caught) => {
      if (!controller.signal.aborted) setRecordError(messageOf(caught, '安装记录加载失败'));
    });
    return () => controller.abort();
  }, [installationId, me?.app?.appId, me?.tenant?.tenantId, sessionVersion, recordAttempt]);

  useEffect(() => {
    if (!recordState) return;
    const controller = new AbortController();
    setContext(undefined);
    setContextError(undefined);
    void getActivationContext(installationId, controller.signal).then((value) => {
      if (!controller.signal.aborted) setContext(value);
    }).catch((caught) => {
      if (!controller.signal.aborted) setContextError(messageOf(caught, '安装资源加载失败'));
    });
    return () => controller.abort();
  }, [canReadRoute, recordState, installationId, contextAttempt, me?.app?.appId, me?.tenant?.tenantId, sessionVersion]);

  useEffect(() => {
    if (installTask.failed || !awaitingInstallation) return;
    const controller = new AbortController();
    const { signal } = controller;
    let timer = window.setTimeout(refresh, 3000);
    async function refresh() {
      try {
        const value = await getInstallation(installationId, signal);
        if (signal.aborted) return;
        setInstallation(value);
        setRefreshError(undefined);
        const waitingForReview = value.state === 'APPROVAL_REQUIRED' || value.state === 'CHECK_REQUIRED' || value.state === 'PREVIEW_REQUIRED';
        if (value.state === 'READY' || value.state === 'FAILED' || value.state === 'BLOCKED'
            || (waitingForReview && value.versionNo !== continuation?.versionNo)) {
          setInstallPending(false);
          setContinuation(undefined);
          return;
        }
      } catch (caught) {
        if (!signal.aborted) setRefreshError(messageOf(caught, '安装状态刷新失败'));
      }
      if (!signal.aborted) timer = window.setTimeout(refresh, 3000);
    }
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [awaitingInstallation, installTask.failed, installationId, scopeKey, continuation]);

  useEffect(() => {
    if (!publicationChange) return;
    let active = true;
    setPublicationError(undefined);
    void getActivationContext(installationId).then((updated) => {
      if (active) setContext((current) => current && !(current.releaseCompleted && !updated.releaseCompleted) ? { ...current,
        installation: updated.installation, releaseCompleted: updated.releaseCompleted, routes:updated.routes } : current);
    }).catch(() => {
      if (active) setPublicationError('发布操作已完成，状态刷新失败。');
    });
    return () => { active = false; };
  }, [installationId, publicationChange, me?.app?.appId, me?.tenant?.tenantId, sessionVersion]);

  function refreshAfterReview() {
    const scope = scopeKey;
    setRefreshError(undefined);
    void getInstallation(installationId).then(value => {
      if (currentScope.current === scope) setInstallation(value);
    }).catch(caught => {
      if (currentScope.current === scope) setRefreshError(messageOf(caught, '审核已记录，但安装状态刷新失败'));
    });
  }

  const taskStep = installTask.job ? 'refresh' : installTask.error ? 'retry' : 'waiting';
  useLayoutEffect(() => {
    if (installPending) focusDrawerResult(taskAction.current ?? pendingStatus.current);
  }, [installPending, taskStep]);

  const ready = installation?.state === 'READY';
  const releaseCompleted = Boolean(context?.releaseCompleted);
  const reverted = context?.installation?.publicationStatus === 'FORMAL_REVERTED';
  const resultHint = !canReadApplication ? '' : reverted ? '可在发布结果中查看撤回记录。'
    : canRevertApplication ? '应用记录和撤回入口位于发布结果。' : '可在发布结果中查看应用记录。';
  useEffect(() => {
    if (!focusAfterRefresh.current) return;
    if (installTask.failed) {
      focusAfterRefresh.current = false;
      return;
    }
    if (installPending || taskStep !== 'waiting') return;
    if (waitingForPreparation || installationState === 'BLOCKED' || installationState === 'FAILED') {
      focusAfterRefresh.current = false;
      focusDrawerResult(outcome.current);
      return;
    }
    // Move focus once per completed operation, before any background refresh.
    if (!ready || context?.installation.state !== 'READY') return;
    const trigger = focusAfterRefresh.current;
    focusAfterRefresh.current = false;
    const result = workspace.current?.querySelector<HTMLElement>('.metadata-installation-workspace [role="tab"][aria-selected="true"]');
    focusDrawerResult(result ?? null, trigger === true ? undefined : trigger);
  }, [context, installPending, installTask.failed, installationState, ready, taskStep, waitingForPreparation]);

  const reportRoot = context?.roots.some((root) => root.resourceType === 'REPORT_VERSION') ?? false;
  const installationEditor = context && <EnvironmentBindingEditor
    key={installationId}
    installationId={installationId}
    installation={record}
    onPreflight={plan => { if (record) setChecked({ source: record, plan }); }}
    installTaskFailed={installTask.failed}
    installationStarted={installationStarted}
    requirements={context.environmentRequirements}
    onInstallSubmitted={() => { focusAfterRefresh.current = true; setInstallPending(true); }}
    onInstallationVariant={(nextInstallationId) => navigate(
      '/platform/metadata-releases/installations/' + nextInstallationId,
      { replace: true, state: { listSource, returnTo: listSource?.href.split('#')[0] } }
    )}
  />;
  const blockedAtPreflight = checked?.source === record && checked?.plan?.state === 'BLOCKED' && !installationStarted;
  const failed = installTask.failed || installationState === 'FAILED' || installationState === 'BLOCKED';
  const status = releaseCompleted ? '发布完成' : ready ? '安装成功'
    : installationState === 'BLOCKED' ? '已阻断' : failed ? '安装失败' : installationStarted ? '安装中'
    : installationState === 'APPROVAL_REQUIRED' ? '等待独立审核'
    : installationState === 'CHECK_REQUIRED' ? '等待目标校验'
    : installationState === 'PREVIEW_REQUIRED' ? '等待目标预览' : '准备安装';
  const installationDetails = installation && <div className="metadata-installation-detail-body">
    <Descriptions size="small" column={{ xs: 1, sm: 2 }}>
      <Descriptions.Item label="安装 ID"><CopyableText label="安装 ID" value={installationId} /></Descriptions.Item>
      <Descriptions.Item label="发布包 ID"><CopyableText label="发布包 ID" value={installation.bundleId} /></Descriptions.Item>
      <Descriptions.Item label="计划修订">{installation.planRevision}</Descriptions.Item>
      <Descriptions.Item label="记录状态">{installation.state}</Descriptions.Item>
    </Descriptions>
    <div className="metadata-installation-stack">
      <Space direction="vertical">{context?.roots.map((root) => <Typography.Text key={root.resourceType + ':' + root.resourceCode}>
        {releaseRootSummary(root)}
      </Typography.Text>)}</Space>
      <Typography.Text type="secondary">内容摘要</Typography.Text>
      <CopyableText className="metadata-installation-digest" code label="内容摘要" value={installation.contentDigest} />
      {(ready || installationStarted) && installationEditor}
    </div>
  </div>;
  const workspaceTabs = [
    ...(!releaseCompleted && ready && canReadRoute && context?.routes.length ? [{key:'route',label:'验证与放量',children:<Space direction="vertical" style={{width:'100%'}}>{context.routes.map(target=><MetadataRoutingPanel key={JSON.stringify(target.identity)} identity={{scope:target.identity.scope,resourceType:target.identity.resourceType,resourceKey:target.identity.resourceKey}} candidate={target.candidate} conditionValueEditor={target.identity.resourceType==='REPORT_VERSION' ? (condition,change,disabled)=>condition.dimension==='tenant' && (condition.operator==='EQ'||condition.operator==='IN') ? <RouteTenantSelect aria-label="匹配租户" value={condition.values} multiple={condition.operator==='IN'} disabled={disabled} onChange={values=>change({...condition,values})} /> : null : undefined} contextKey={scopeKey} permissions={{write:canWriteRoute,activate:canActivateRoute,pause:canPauseRoute,rollback:canRollbackRoute}} onChanged={()=>setPublicationChange(value=>value+1)}/>)}</Space>}] : []),
    ...(canReadApplication ? [{ key: 'application', label: releaseCompleted ? '发布结果' : '正式应用', children:
      <MetadataApplicationPanel installationId={installationId} onChanged={(operation) => {
        // Keep the result tab mounted while refreshing. The receipt already confirms the transition.
        focusAfterRefresh.current = workspace.current?.querySelector<HTMLElement>('.metadata-installation-workspace [role="tabpanel"] :focus') ?? true;
        setContext((current) => current && {
          ...current, releaseCompleted: true, routes: [],
          installation: { ...current.installation, pendingPublicationRevision: false,
            publicationStatus: operation === 'REVERT' ? 'FORMAL_REVERTED' : 'FORMAL_APPLIED' }
        });
        setPublicationChange((value) => value + 1);
      }} /> }] : []),
    { key: 'details', label: '安装详情', forceRender: true, children: installationDetails }
  ];
  const activeTab = selectedTab?.installationId === installationId && selectedTab.completed === releaseCompleted
    && workspaceTabs.some((tab) => tab.key === selectedTab.key) ? selectedTab.key : workspaceTabs[0].key;
  return (
    <div ref={workspace} className="metadata-installation" style={{
      '--installation-accent': token.colorPrimary,
      '--installation-accent-bg': token.colorPrimaryBg,
      '--installation-border': token.colorBorderSecondary,
      '--installation-muted': token.colorTextSecondary,
      '--installation-surface': token.colorBgContainer
    } as CSSProperties}>
      <Card size="small" className="metadata-installation-progress">
        <div className="metadata-installation-heading">
          <ConsolePageHeader title={context?.roots[0] ? releaseDisplayCode(context.roots[0]) : '目标版本安装'}
            description={context?.roots[0] && <>
              {releaseResourceLabel(context.roots[0].resourceType)} · {context.roots[0].version}
              {context.roots.length > 1 && ` · 共 ${context.roots.length} 项根资源`}
            </>} />
          <Space size={4} wrap>
            {!installation ? null : ready && context?.installation?.publicationStatus
              ? <ReleasePublicationStatus status={context.installation.publicationStatus} pendingRevision={context.installation.pendingPublicationRevision} />
              : <Tag ref={outcome} tabIndex={-1} color={ready ? 'success' : failed ? 'error' : 'gold'}>{status}</Tag>}
            <Button type="text" icon={<ArrowLeftOutlined aria-hidden="true" />}
              onClick={returnToList}>返回发布列表</Button>
          </Space>
        </div>
        {ready && <Typography.Paragraph className="metadata-installation-guidance" type="secondary">
          {releaseCompleted ? <><Typography.Text strong>{reverted ? '本次应用已撤回' : '本次发布已完成'}</Typography.Text>
            {' · '}{resultHint}后续版本请发起新的安装。</>
            : reportRoot ? '通过白名单或灰度验证；验收后正式应用为本地稳定版本。' : '安装已完成，验收后可正式应用为本地稳定版本。'}
        </Typography.Paragraph>}
        {installation && <Steps size="small" responsive={false} type={compact ? 'inline' : 'default'} status={failed ? 'error' : undefined}
          current={releaseCompleted ? 3 : ready ? 2 : blockedAtPreflight ? 0 : installationStarted || waitingForPreparation || failed ? 1 : 0} items={[
            { title: '检查环境依赖' }, { title: '安装版本' }, { title: reverted ? '已撤回' : releaseCompleted ? '正式应用' : '配置生效' }
          ]} />}
      </Card>
      {!installation && (recordError ? (
        <Alert type="error" showIcon message={recordError}
          action={<Button aria-label="重试读取安装记录" onClick={() => setRecordAttempt(value => value + 1)}>重试</Button>} />
      ) : <div role="status">正在读取安装记录…</div>)}
      {contextError && <Alert type="error" showIcon message={contextError}
        action={<Button aria-label="重试读取安装资源" onClick={() => setContextAttempt(value => value + 1)}>重试</Button>} />}
      {publicationError && <Alert type="error" showIcon message={publicationError}
        action={<Button aria-label="重试刷新发布状态" onClick={() => setPublicationChange(value => value + 1)}>重试</Button>} />}
      {refreshError && <Alert type="error" showIcon message={refreshError}
        action={!awaitingInstallation && <Button aria-label="重试刷新安装状态" onClick={refreshAfterReview}>重试</Button>} />}
      <InstallationTaskNotice {...installTask} actionRef={taskAction} />
      {waitingForPreparation && <ExchangeInstallationReviewPanel
        key={scopeKey} installationId={installationId} contextKey={scopeKey}
        onChanged={refreshAfterReview}
        onContinueInstallation={canInstall && installation && !installPending ? async () => {
          const scope = scopeKey;
          continuationKey.current ??= `metadata-install-review:${installationId}:${installation.planRevision}:${crypto.randomUUID()}`;
          const job = await installRelease(installationId, installation.planRevision, continuationKey.current);
          if (currentScope.current !== scope) return;
          continuationKey.current = undefined;
          setContinuation({ jobId: job.jobId, versionNo: installation.versionNo });
          focusAfterRefresh.current = true;
          setInstallPending(true);
        } : undefined}
      />}
      {installationStarted && !ready && taskStep === 'waiting' && (
        <div ref={pendingStatus} role="status" aria-label="正在安装版本" tabIndex={-1}>
          <Alert type="info" role="none" showIcon message="正在安装版本"
            description="系统将按依赖顺序执行，并自动更新安装结果。安装完成后可继续配置生效范围。" />
        </div>
      )}
      {!ready && !installationStarted && installationEditor}
      {installation && !context && !contextError && <Alert type="info" showIcon message="正在读取安装资源" />}
      {ready && !releaseCompleted && reportRoot && !canReadRoute && <Alert type="info" showIcon
        message="查看报表灰度需要相应权限" />}
      {ready && context && <ConsoleTabs tabListLabel="发布包详情" className="metadata-installation-workspace" activeKey={activeTab}
        onChange={(key) => setSelectedTab({ installationId, completed: releaseCompleted, key })} items={workspaceTabs} />}
      {installation && !ready && <details className="metadata-installation-details">
        <summary>安装详情</summary>
        {installationDetails}
      </details>}
    </div>
  );
}

function messageOf(value: unknown, fallback: string) {
  return value instanceof Error && value.message.trim() ? value.message : fallback;
}
