import { createContext, useContext } from 'react';
import type { ReactNode } from 'react';
import { useInRouterContext, useLocation, useNavigate } from 'react-router-dom';
import type { ExchangeDataSource, ExchangeQuery } from '../../../shared/api/dataExchangeApi';
import type { ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';

export const exchangeListPath = '/platform/bi/data-exchange';
export type ExchangeWorkspaceKind = 'source' | 'query' | 'template';
export type ExchangeWorkspaceResource = ExchangeDataSource | ExchangeQuery | ExchangeTemplate;
const segments = { source: 'sources', query: 'queries', template: 'templates' };
type WorkspaceEntry = 'open' | 'edit' | 'detail';

export function exchangeListEntry(kind: ExchangeWorkspaceKind, resource: ExchangeWorkspaceResource, entry: WorkspaceEntry = 'open') {
  return {
    'data-list-entry': `${exchangeListPath}/${segments[kind]}/${encodeURIComponent(resource.id)}`,
    'data-list-entry-key': `${resource.metadataScope}:${entry}`
  };
}

type Navigation = {
  params: URLSearchParams;
  updateList: (values: Record<string, string | number>) => void;
  open: (kind: ExchangeWorkspaceKind, resource: ExchangeWorkspaceResource, versionId?: string, entry?: WorkspaceEntry) => void;
};
const Context = createContext<Navigation | undefined>(undefined);
export function useExchangeWorkspaceNavigation() { return useContext(Context); }
export function ExchangeWorkspaceNavigation({ children }: { children: ReactNode }) {
  const inRouter = useInRouterContext();
  return inRouter ? <ConnectedNavigation>{children}</ConnectedNavigation> : <>{children}</>;
}
function ConnectedNavigation({ children }: { children: ReactNode }) {
  const location = useLocation();
  const navigate = useNavigate();
  const params = new URLSearchParams(location.search);
  return <Context.Provider value={{ params,
    updateList: values => { const next = new URLSearchParams(location.search); Object.entries(values).forEach(([key, value]) => next.set(key, String(value))); navigate({ pathname: exchangeListPath, search: next.toString() }, { replace: true }); },
    open: (kind, resource, versionId, entry) => {
      const returnTo = location.pathname + location.search;
      const target = exchangeListEntry(kind, resource, entry);
      const next = new URLSearchParams({ returnTo, scope: resource.metadataScope });
      if (versionId) next.set('version', versionId);
      if ('queryCode' in resource) { next.set('code', resource.queryCode); next.set('page', params.get('queryPage') ?? '1'); }
      navigate(`${target['data-list-entry']}?${next}`, {
        state: { returnTo, returnByPath: true, returnEntryKey: target['data-list-entry-key'] }
      });
    }
  }}>{children}</Context.Provider>;
}
export function listPage(value: string | null) {
  const page = Number(value);
  return Number.isSafeInteger(page) && page > 0 ? page : 1;
}

export function exchangeReturnPath(value: string | null) {
  if (!value) return exchangeListPath;
  try { const target = new URL(value, 'https://saasforge.invalid'); return target.origin === 'https://saasforge.invalid' && target.pathname === exchangeListPath ? `${target.pathname}${target.search}` : exchangeListPath; }
  catch { return exchangeListPath; }
}
