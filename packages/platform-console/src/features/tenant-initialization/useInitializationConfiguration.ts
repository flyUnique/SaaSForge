import { useCallback, useEffect, useState } from 'react';
import {
  listDataScopes,
  listIamApps,
  listManagedTenants,
  listRoles,
  listTenantAppInitializationPermissions,
  listTenantAppInitializationTemplates,
  listTenantAppInitializationTemplateVersions
} from '../../shared/api/iamApi';
import type {
  IamAppCatalogItem,
  IamManagedTenant,
  IamTenantAppInitializationTemplate,
  IamTenantAppInitializationTemplateVersion
} from '../../shared/api/iamApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { initializationErrorMessage, sortDataScopes, sortRoles, sortTemplates, sortVersions } from './initializationModel';

async function readConfiguration(appId: string) {
  const [templates, permissions, roles, dataScopes] = await Promise.all([
    listTenantAppInitializationTemplates(appId),
    listTenantAppInitializationPermissions({ appId }),
    listRoles(),
    listDataScopes()
  ]);
  if (templates.some(template => template.appId !== appId)) throw new Error('配置归属与所选应用不一致');
  return {
    template: sortTemplates(templates.filter(template => template.status === 'ACTIVE'))[0],
    permissions,
    roles: sortRoles(roles),
    dataScopes: sortDataScopes(dataScopes)
  };
}

type ConfigurationResult = { appId: string } & (
  | { data: Awaited<ReturnType<typeof readConfiguration>>; error?: never }
  | { data?: never; error: string }
);

type VersionResult = {
  templateId: string;
  rows: IamTenantAppInitializationTemplateVersion[];
  error?: string;
};

/** Keep the configuration being inspected independent from the target of an execution. */
export function useInitializationConfiguration() {
  const requests = useRequestEpoch();
  const [apps, setApps] = useState<IamAppCatalogItem[]>([]);
  const [tenants, setTenants] = useState<IamManagedTenant[]>([]);
  const [selectedAppId, setSelectedAppId] = useState<string>();
  const [executionAppId, setExecutionAppId] = useState<string>();
  const [selectedTenantId, setSelectedTenantId] = useState<string>();
  const [catalogLoading, setCatalogLoading] = useState(true);
  const [catalogError, setCatalogError] = useState<string>();
  const [configuration, setConfiguration] = useState<ConfigurationResult>();
  const [history, setHistory] = useState<VersionResult>();

  const loadCatalogs = useCallback(async () => {
    const current = requests.begin('catalogs');
    setCatalogError(undefined);
    setCatalogLoading(true);
    try {
      const [nextApps, nextTenants] = await Promise.all([listIamApps(), listManagedTenants()]);
      if (!current()) return;
      const appId = nextApps.find(app => app.status === 'ACTIVE')?.appId ?? nextApps[0]?.appId;
      setApps(nextApps);
      setTenants(nextTenants);
      setSelectedAppId(value => value ?? appId);
      setExecutionAppId(value => value ?? appId);
      setSelectedTenantId(value => value ?? nextTenants.find(tenant => tenant.status === 'ACTIVE')?.tenantId ?? nextTenants[0]?.tenantId);
    } catch (error) {
      if (current()) setCatalogError(initializationErrorMessage(error, '应用和租户加载失败'));
    } finally {
      if (current()) setCatalogLoading(false);
    }
  }, [requests]);

  const loadVersions = useCallback(async ({ templateId, appId }: IamTenantAppInitializationTemplate) => {
    const current = requests.begin('versions');
    setHistory(undefined);
    try {
      const rows = sortVersions(await listTenantAppInitializationTemplateVersions(templateId));
      if (!current()) return;
      if (rows.some(version => version.templateId !== templateId || version.appId !== appId)) throw new Error('版本归属与所选配置不一致');
      setHistory({ templateId, rows });
      return rows;
    } catch (error) {
      if (current()) setHistory({ templateId, rows: [], error: initializationErrorMessage(error, '配置版本加载失败') });
    }
  }, [requests]);

  const refreshSelectedApp = useCallback(async (mode: 'reload' | 'background' = 'reload') => {
    if (!selectedAppId) return;
    const current = requests.begin('configuration');
    requests.invalidate('versions');
    // Keep the history drawer and its opener mounted while it refreshes the current version.
    if (mode === 'reload') {
      setConfiguration(undefined);
      setHistory(undefined);
    }
    try {
      const data = await readConfiguration(selectedAppId);
      if (!current()) return;
      setConfiguration({ appId: selectedAppId, data });
      if (data.template) return loadVersions(data.template);
    } catch (error) {
      if (current()) setConfiguration({ appId: selectedAppId, error: initializationErrorMessage(error, '初始化配置加载失败') });
    }
  }, [loadVersions, requests, selectedAppId]);

  useEffect(() => { void loadCatalogs(); }, [loadCatalogs]);
  useEffect(() => {
    void refreshSelectedApp();
    return () => {
      requests.invalidate('configuration');
      requests.invalidate('versions');
    };
  }, [refreshSelectedApp, requests]);

  const inspected = configuration?.appId === selectedAppId ? configuration : undefined;
  const selectedTemplate = inspected?.data?.template;
  const selectedTemplateId = selectedTemplate?.templateId;
  const versionList = history?.templateId === selectedTemplateId ? history : undefined;

  return {
    apps, tenants, selectedAppId, setSelectedAppId, executionAppId, setExecutionAppId, selectedTenantId, setSelectedTenantId,
    selectedApp: apps.find(app => app.appId === selectedAppId),
    catalogLoading, catalogError, loadCatalogs,
    refreshSelectedApp, selectedTemplate, selectedTemplateId,
    configurationLoading: Boolean(selectedAppId && !inspected),
    configurationError: inspected?.error,
    permissions: inspected?.data?.permissions ?? [],
    roles: inspected?.data?.roles ?? [],
    dataScopes: inspected?.data?.dataScopes ?? [],
    versions: versionList?.rows ?? [],
    versionLoading: Boolean(selectedTemplateId && !versionList),
    versionError: versionList?.error,
    loadVersions
  };
}
