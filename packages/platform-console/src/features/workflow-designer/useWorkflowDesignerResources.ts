import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { WorkflowTemplateScope } from '../../entities/workflow/types';
import type { WorkflowDesignerCatalog } from '../../entities/workflow/designerCatalogTypes';
import type {
  AgentCapability,
  AgentDefinitionSummary,
  AgentReleaseDetail
} from '../../entities/agent/types';
import { getWorkflowDesignerCatalog } from '../../shared/api/workflowDesignerCatalogApi';
import {
  getAgentDefinition,
  listAgentCapabilities,
  listAgentDefinitions
} from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import { useAuth } from '../auth/AuthProvider';
import { canReadAgentResource } from '../permissions/agentResourceAccess';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';

const EMPTY_DESIGNER_CATALOG: WorkflowDesignerCatalog = {
  sandboxTemplates: [],
  sandboxProfiles: [],
  sandboxProviderRoutes: [],
  loopReducerKeys: [],
  nodeCapabilities: [],
  toolCapabilities: []
};

type RemoteStatus =
  | 'idle'
  | 'loading'
  | 'ready'
  | 'unavailable'
  | 'auth-required'
  | 'error';

type RemoteFailureKind =
  | 'permission'
  | 'optional-feature'
  | 'auth-required'
  | 'not-found'
  | 'transient';

export type RemoteResource =
  | 'designer-catalog'
  | 'agent-definitions'
  | 'app-capabilities'
  | 'tenant-capabilities'
  | 'agent-releases';

export type RemoteState<T> = {
  status: RemoteStatus;
  data: T;
  error?: unknown;
  failureKind?: RemoteFailureKind;
};

type AgentCapabilityScope = 'APP' | 'TENANT';

/** Loads independently recoverable designer catalogs without owning the author's draft. */
export function useWorkflowDesignerResources({
  metadataScope,
  selectedAgentDefinitionId,
  loadGeneration,
  sessionVersion
}: {
  metadataScope?: WorkflowTemplateScope;
  selectedAgentDefinitionId?: string;
  loadGeneration: number;
  sessionVersion?: string | number | null;
}) {
  const requests = useRequestEpoch();
  const auth = useAuth();
  const canReadDefinitions = canReadAgentResource(auth, 'agent:definition');
  const canReadCapabilities = canReadAgentResource(auth, 'agent:capability');
  const owner = JSON.stringify([sessionVersion, auth.me?.app.appId, auth.me?.tenant.tenantId, auth.me?.principal.principalId]);
  const currentSession = useRef(owner);
  currentSession.current = owner;
  const [designerCatalog, setDesignerCatalog] = useState<
    RemoteState<WorkflowDesignerCatalog>
  >({
    status: 'idle',
    data: EMPTY_DESIGNER_CATALOG
  });
  const [designerCatalogLoading, setDesignerCatalogLoading] = useState(false);
  const [agentDefinitions, setAgentDefinitions] = useState<
    RemoteState<AgentDefinitionSummary[]>
  >({
    status: 'idle',
    data: []
  });
  const [agentCapabilities, setAgentCapabilities] = useState<
    Record<AgentCapabilityScope, RemoteState<AgentCapability[]>>
  >({
    APP: { status: 'idle', data: [] },
    TENANT: { status: 'idle', data: [] }
  });
  const [agentDefinitionsLoading, setAgentDefinitionsLoading] = useState(false);
  const [agentCapabilityLoading, setAgentCapabilityLoading] = useState<
    Record<AgentCapabilityScope, boolean>
  >({ APP: false, TENANT: false });
  const [agentReleases, setAgentReleases] = useState<
    Record<string, RemoteState<AgentReleaseDetail[]>>
  >({});
  const agentReleaseRequestSerialRef = useRef(0);
  const latestAgentReleaseRequestRef = useRef<Record<string, number>>({});

  const canReadReleases = canReadDefinitions && agentDefinitions.status === 'ready';
  const access = useRef({ canReadDefinitions, canReadCapabilities, canReadReleases });
  access.current = { canReadDefinitions, canReadCapabilities, canReadReleases };

  useLayoutEffect(() => {
    requests.invalidate('loadAgentDefinitions');
    setAgentDefinitionsLoading(false);
    setAgentDefinitions(initialAgentList(canReadDefinitions));
  }, [canReadDefinitions, owner, requests]);

  useLayoutEffect(() => {
    requests.invalidate('agentCapabilities:APP');
    requests.invalidate('agentCapabilities:TENANT');
    setAgentCapabilityLoading({ APP: false, TENANT: false });
    setAgentCapabilities({ APP: initialAgentList(canReadCapabilities), TENANT: initialAgentList(canReadCapabilities) });
  }, [canReadCapabilities, owner, requests]);

  useLayoutEffect(() => {
    latestAgentReleaseRequestRef.current = {};
    setAgentReleases(current => Object.keys(current).length ? {} : current);
    return () => {
      latestAgentReleaseRequestRef.current = {};
    };
  }, [loadGeneration, owner, canReadReleases]);

  const loadDesignerCatalog = useCallback(async () => {
    if (!metadataScope) return;
    const isLatest = requests.begin('loadDesignerCatalog');
    const isCurrent = () =>
      isLatest() && owner === currentSession.current;
    setDesignerCatalogLoading(true);
    setDesignerCatalog((current) =>
      current.status === 'idle' ? { ...current, status: 'loading' } : current
    );
    try {
      const nextCatalog = await getWorkflowDesignerCatalog(metadataScope);
      if (!isCurrent()) return;
      setDesignerCatalog({ status: 'ready', data: nextCatalog });
    } catch (error) {
      if (!isCurrent()) return;
      setDesignerCatalog((current) =>
        remoteFailure(error, current.data, 'designer-catalog', EMPTY_DESIGNER_CATALOG)
      );
    } finally {
      if (isCurrent()) {
        setDesignerCatalogLoading(false);
      }
    }
  }, [requests, metadataScope, owner]);

  const loadAgentDefinitions = useCallback(async () => {
    if (!canReadDefinitions || !access.current.canReadDefinitions || owner !== currentSession.current) return;
    const isLatest = requests.begin('loadAgentDefinitions');
    const isCurrent = () =>
      isLatest() && owner === currentSession.current;
    setAgentDefinitionsLoading(true);
    setAgentDefinitions((current) =>
      current.status === 'idle' ? { ...current, status: 'loading' } : current
    );
    try {
      const result = await listAgentDefinitions({ pageSize: 100 });
      if (!isCurrent()) return;
      setAgentDefinitions({ status: 'ready', data: result.items });
    } catch (error) {
      if (!isCurrent()) return;
      setAgentDefinitions((current) =>
        remoteFailure(error, current.data, 'agent-definitions', [])
      );
    } finally {
      if (isCurrent()) {
        setAgentDefinitionsLoading(false);
      }
    }
  }, [requests, owner, canReadDefinitions]);

  const loadAgentCapabilities = useCallback(
    async (metadataScope: AgentCapabilityScope) => {
      if (!canReadCapabilities || !access.current.canReadCapabilities || owner !== currentSession.current) return;
      const isLatest = requests.begin(`agentCapabilities:${metadataScope}`);
      const isCurrent = () =>
        isLatest() && owner === currentSession.current;
      const resource =
        metadataScope === 'APP' ? 'app-capabilities' : 'tenant-capabilities';
      setAgentCapabilityLoading((current) => ({
        ...current,
        [metadataScope]: true
      }));
      setAgentCapabilities((current) => ({
        ...current,
        [metadataScope]:
          current[metadataScope].status === 'idle'
            ? { ...current[metadataScope], status: 'loading' }
            : current[metadataScope]
      }));
      try {
        const result = await listAgentCapabilities({
          metadataScope,
          pageSize: 100
        });
        if (!isCurrent()) return;
        setAgentCapabilities((current) => ({
          ...current,
          [metadataScope]: { status: 'ready', data: result.items }
        }));
      } catch (error) {
        if (!isCurrent()) return;
        setAgentCapabilities((current) => ({
          ...current,
          [metadataScope]: remoteFailure(
            error,
            current[metadataScope].data,
            resource, []
          )
        }));
      } finally {
        if (isCurrent())
          setAgentCapabilityLoading((current) => ({
            ...current,
            [metadataScope]: false
          }));
      }
    },
    [requests, owner, canReadCapabilities]
  );

  useEffect(() => {
    void loadDesignerCatalog();
  }, [loadDesignerCatalog]);
  useEffect(() => {
    void loadAgentDefinitions();
  }, [loadAgentDefinitions]);
  useEffect(() => {
    void loadAgentCapabilities('APP');
    void loadAgentCapabilities('TENANT');
  }, [loadAgentCapabilities]);

  const loadAgentReleases = useCallback(async (definitionId: string) => {
    if (!canReadReleases || !access.current.canReadReleases || owner !== currentSession.current) return;
    const requestId = agentReleaseRequestSerialRef.current + 1;
    agentReleaseRequestSerialRef.current = requestId;
    latestAgentReleaseRequestRef.current[definitionId] = requestId;
    setAgentReleases((current) => ({
      ...current,
      [definitionId]: {
        status: 'loading',
        data: current[definitionId]?.data ?? []
      }
    }));
    try {
      const detail = await getAgentDefinition(definitionId);
      if (latestAgentReleaseRequestRef.current[definitionId] !== requestId) {
        return;
      }
      setAgentReleases((current) => ({
        ...current,
        [definitionId]: { status: 'ready', data: detail.releases }
      }));
    } catch (error) {
      if (latestAgentReleaseRequestRef.current[definitionId] !== requestId) {
        return;
      }
      setAgentReleases((current) => ({
        ...current,
        [definitionId]: remoteFailure(
          error,
          current[definitionId]?.data ?? [],
          'agent-releases', []
        )
      }));
    }
  }, [canReadReleases, owner]);

  useEffect(() => {
    if (
      !selectedAgentDefinitionId ||
      !canReadReleases ||
      agentReleases[selectedAgentDefinitionId] ||
      latestAgentReleaseRequestRef.current[selectedAgentDefinitionId]
    ) {
      return;
    }
    void loadAgentReleases(selectedAgentDefinitionId);
  }, [
    canReadReleases,
    agentReleases,
    loadAgentReleases,
    selectedAgentDefinitionId
  ]);

  const inspectorCatalog = useMemo(
    () => ({
      ...designerCatalog.data,
      agentDefinitions: agentDefinitions.data,
      agentCapabilities: [
        ...agentCapabilities.APP.data,
        ...(metadataScope === 'TENANT' ? agentCapabilities.TENANT.data : [])
      ],
      agentReleasesByDefinitionId: Object.fromEntries(
        Object.entries(agentReleases).map(([definitionId, state]) => [
          definitionId,
          state.data
        ])
      )
    }),
    [
      agentCapabilities,
      agentDefinitions.data,
      agentReleases,
      designerCatalog.data,
      metadataScope
    ]
  );

  return {
    designerCatalog,
    designerCatalogLoading,
    agentDefinitions,
    agentCapabilities,
    agentDefinitionsLoading,
    agentCapabilityLoading,
    agentReleases,
    inspectorCatalog,
    loadDesignerCatalog,
    loadAgentDefinitions,
    loadAgentCapabilities,
    loadAgentReleases
  };
}

function initialAgentList<T>(allowed: boolean): RemoteState<T[]> {
  return allowed ? { status: 'idle', data: [] } : { status: 'unavailable', failureKind: 'permission', data: [] };
}

function remoteFailure<T>(
  error: unknown,
  currentData: T,
  resource: RemoteResource,
  empty: T
): RemoteState<T> {
  const failureKind = classifyRemoteFailure(error, resource);
  return {
    status:
      failureKind === 'auth-required'
        ? 'auth-required'
        : failureKind === 'transient'
          ? 'error'
          : 'unavailable',
    data: failureKind === 'transient' ? currentData : empty,
    error,
    failureKind
  };
}

function classifyRemoteFailure(
  error: unknown,
  resource: RemoteResource
): RemoteFailureKind {
  if (
    error instanceof ApiError &&
    (error.kind === 'permission' || error.code === 'AUTH_FORBIDDEN')
  ) {
    return 'permission';
  }
  if (error instanceof ApiError && error.kind === 'auth') {
    return 'auth-required';
  }
  if (
    resource !== 'designer-catalog' &&
    error instanceof ApiError &&
    error.code === 'AGENT_MANAGEMENT_UNAVAILABLE'
  ) {
    return 'optional-feature';
  }
  if (
    resource === 'agent-releases' &&
    error instanceof ApiError &&
    error.code === 'AGENT_METADATA_NOT_FOUND'
  ) {
    return 'not-found';
  }
  return 'transient';
}
