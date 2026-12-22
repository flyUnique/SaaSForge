import {
  createContext,
  useCallback,
  useContext,
  useState,
  useSyncExternalStore,
  type ReactNode
} from 'react';
import {
  getAuthSessionRevision,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import {
  listFileParseExpressionProviders,
  listFileParseFlowStageSchemas
} from '../../../shared/api/fileParsingToolFlowApi';
import { useGoldenQuery } from '../golden/useGoldenQuery';

const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
const ResourcesContext = createContext<ReturnType<typeof useResources> | null>(null);

/**
 * One mounted editor owns these resources. Its authenticated page/Golden owner key
 * remounts it on App, tenant, principal, permission or role changes; session storage
 * invalidation also protects editors mounted outside those page owners.
 */
export function FileParseFlowAuthoringResourcesProvider({ children }: { children: ReactNode }) {
  const session = useSyncExternalStore(subscribe, getAuthSessionRevision, getAuthSessionRevision);
  return <ResourcesOwner key={session}>{children}</ResourcesOwner>;
}

function ResourcesOwner({ children }: { children: ReactNode }) {
  const resources = useResources();
  return <ResourcesContext.Provider value={resources}>{children}</ResourcesContext.Provider>;
}

function useResources() {
  const [requested, setRequested] = useState(false);
  const request = useCallback(() => setRequested(true), []);
  const schemas = useGoldenQuery(
    requested ? 'stage-schemas' : null,
    useCallback((signal) => listFileParseFlowStageSchemas(signal), [])
  );
  const providers = useGoldenQuery(
    requested ? 'expression-providers' : null,
    useCallback((signal) => listFileParseExpressionProviders(signal), [])
  );
  return { request, schemas, providers };
}

export function useFileParseFlowAuthoringResources() {
  return useContext(ResourcesContext);
}
