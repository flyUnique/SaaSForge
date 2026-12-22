import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { createFixtureState, fixtureResponse } from '../../../../../scripts/frontend-rollout-fixture.mjs';
import { setAuthSession, clearAuthSession } from './authSessionStorage';
import * as bi from './biApi';
import * as agent from './agentApi';
import * as workflow from './workflowRunApi';
import { getWorkflowTemplate } from './workflowTemplateApi';
import { getInstallation, getActivationContext } from './metadataReleaseApi';
import { reportingApi as report } from './reportingApi';

beforeEach(() => {
  const state = createFixtureState();
  setAuthSession({ accessToken: 'fixture-editor', refreshToken: 'fixture-refresh-editor', sessionId: '9001', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
  vi.stubGlobal('fetch', vi.fn(async (path: string, options?: RequestInit) => {
    const response = fixtureResponse(state, { path, method: options?.method, authorization: 'Bearer fixture-editor', body: options?.body ? JSON.parse(String(options.body)) : {} });
    return { ok: response.status < 400, status: response.status, headers: new Headers(), json: async () => response.status < 400 ? { success: true, data: response.data } : { success: false, code: response.code, message: response.message } };
  }));
});
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });

it.each([
  ['workflow runtime', () => workflow.getWorkflowRunSummary('9201')],
  ['workflow runtime template', () => workflow.getWorkflowRunTemplate('9201')],
  ['workflow form', () => workflow.getWorkflowRunForm('9201', '9301')],
  ['workflow designer', () => getWorkflowTemplate('designer-e2e', 1, 'APP')],
  ['agent definition', () => agent.getAgentDefinition('1001')],
  ['agent studio', () => agent.getAgentStudio('1001')],
  ['agent draft', () => agent.getAgentStudioDraft('1001')],
  ['agent resources', () => agent.listAgentStudioResources('1001')],
  ['dataset', () => bi.getDatasetVersion('201')],
  ['dataset query catalog', () => bi.listPublishedQueryCatalog()],
  ['dimension', () => bi.getDimensionVersion('211')],
  ['metric', () => bi.getMetricVersion('221')],
  ['chart', () => bi.getChartVersion('231')],
  ['dashboard design', () => bi.getDashboardVersion('241')],
  ['installation', () => getInstallation('701')],
  ['installation context', () => getActivationContext('701')],
  ['report draft', () => report.getDraft('101')],
  ['report published', () => report.getPublishedByCode('monthly-sales')],
  ['report runtime', () => report.getRuntimeDefinitionByCode('monthly-sales')],
  ['report snapshot', () => report.getSnapshotForViewer('401')],
  ['public report', () => report.getPublicShareForViewer('fixture-report')],
  ['public dashboard', () => bi.getSharedDashboard('fixture-dashboard')],
  ['dashboard viewer', () => bi.getPublishedDashboard('SALES')],
  ['dashboard query', () => bi.queryPublishedDashboard('SALES', { filters: {} })],
  ['public dashboard query', () => bi.querySharedDashboard('fixture-dashboard', { filters: {} })]
] as const)('validates %s fixtures through the unchanged production parser', async (_name, load) => {
  await expect(load()).resolves.toBeDefined();
});
