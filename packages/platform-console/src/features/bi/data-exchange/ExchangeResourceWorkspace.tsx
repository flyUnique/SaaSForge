import { findWorkspaceQuery } from './exchangeWorkspaceQueryLookup';
export { findWorkspaceQuery } from './exchangeWorkspaceQueryLookup';
import { Alert, Button, Spin } from 'antd';
import { ManagementWorkspace } from '../../../shared/design/ManagementWorkspace';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import type { ExchangeDataSource, ExchangeQuery } from '../../../shared/api/dataExchangeApi';
import { getExchangeDataSource } from '../../../shared/api/dataExchangeApi';
import { getExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import type { ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import { useAuth } from '../../auth/AuthProvider';
import { usePermission } from '../../permissions/usePermission';
import { ExchangeWorkbench } from './ExchangeWorkbench';
import { ExchangeTemplateDrawer } from './ExchangeTemplateDrawer';
import { exchangeReturnPath } from './ExchangeWorkspaceNavigation';
import type { ExchangeWorkspaceKind } from './ExchangeWorkspaceNavigation';

export type ExchangeWorkspaceOwner = ({ kind: 'source'; resource: ExchangeDataSource } | { kind: 'query'; resource: ExchangeQuery }) & { versionId?: string };


export function ExchangeResourceWorkspace({ kind, id }: { kind: ExchangeWorkspaceKind; id: string }) {
  const auth = useAuth();
  // A trusted owner change destroys every editor and invalidates its pending reads.
  return <OwnedWorkspace key={`${auth.sessionVersion}:${auth.me?.app.appId}:${auth.me?.tenant.tenantId}:${kind}:${id}`} kind={kind} id={id} />;
}
function OwnedWorkspace({ kind, id }: { kind: ExchangeWorkspaceKind; id: string }) {
  const auth = useAuth();
  const tenantId = auth.me?.tenant?.tenantId;
  const location = useLocation();
  const navigate = useNavigate();
  const canRead = usePermission([`data-exchange:${kind === 'source' ? 'data-source' : kind}:read`]);
  const canApprove = usePermission(['data-exchange:query:approve']);
  const [resource, setResource] = useState<ExchangeDataSource | ExchangeQuery | ExchangeTemplate>();
  const [error, setError] = useState<string>();
  const [attempt, setAttempt] = useState(0);
  const search = new URLSearchParams(location.search);
  const versionId = search.get('version') || undefined;
  const validVersion = versionId === undefined || /^[1-9]\d*$/.test(versionId);
  const returnTo = exchangeReturnPath(search.get('returnTo'), kind);
  // Selecting a template version keeps the loaded owner and the list's current page.
  if (kind === 'template') search.delete('version');
  const resourceSearch = kind === 'template' ? search.toString() : location.search;
  const onBack = useCallback(() => navigate(returnTo, { state: { restoreListLink: true } }), [navigate, returnTo]);
  const pinVersion = useCallback((savedVersionId?: string) => {
    const search = new URLSearchParams(location.search);
    if ((search.get('version') || undefined) === savedVersionId) {
      if (kind === 'query') setAttempt(value => value + 1);
      return;
    }
    if (savedVersionId) search.set('version', savedVersionId);
    else search.delete('version');
    navigate({ pathname: location.pathname, search: search.toString(), hash: location.hash }, { replace: true, state: location.state });
  }, [kind, location.hash, location.pathname, location.search, location.state, navigate]);
  useEffect(() => {
    let active = true;
    setResource(undefined); setError(undefined);
    if (!canRead) { setError('没有读取此资源的权限'); return; }
    if (!/^[1-9]\d*$/.test(id) || !validVersion) { setError('资源 ID 无效'); return; }
    void (kind === 'source' ? getExchangeDataSource(id) : kind === 'template' ? getExchangeTemplate(id) : findWorkspaceQuery(id, canApprove, resourceSearch, () => active))
      .then(result => {
        if (!active) return;
        const scope = new URLSearchParams(resourceSearch).get('scope');
        if (result.metadataScope === 'TENANT' && result.tenantId !== tenantId) throw new Error('资源归属不属于当前租户，请返回列表重新打开。');
        if (result.id !== id || (scope && scope !== result.metadataScope)) throw new Error('资源归属或 ID 已变化，请返回列表重新打开。');
        setResource(result);
      }).catch(caught => { if (active) setError(caught instanceof Error ? caught.message : '工作区加载失败'); });
    return () => { active = false; };
  }, [canRead, canApprove, kind, id, resourceSearch, validVersion, tenantId, attempt]);
  const owner = useMemo<ExchangeWorkspaceOwner | undefined>(() => !resource || kind === 'template' ? undefined : kind === 'source'
    ? { kind: 'source', resource: resource as ExchangeDataSource, versionId }
    : { kind: 'query', resource: resource as ExchangeQuery, versionId }, [kind, resource, versionId]);
  if (!resource) {
    const title = { source: '数据源详情', query: '查询工作区', template: '模板工作区' }[kind];
    return (
      <ManagementWorkspace title={title} backLabel="返回数据接入" onBack={onBack}>
        {error ? (
          <Alert type="error" showIcon message={error} action={canRead && (
            <Button onClick={() => setAttempt(value => value + 1)}>重试</Button>
          )} />
        ) : <Spin aria-label="加载数据交换工作区" />}
      </ManagementWorkspace>
    );
  }
  if (kind === 'template') return <ExchangeTemplateDrawer template={resource as ExchangeTemplate} initialVersionId={versionId} onVersionChange={pinVersion} presentation="workspace" onClose={onBack} onChanged={() => undefined} />;
  return owner ? <ExchangeWorkbench key={attempt} workspace={owner} onBack={onBack} onQueryVersionSaved={pinVersion} /> : null;
}
