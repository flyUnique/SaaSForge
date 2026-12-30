import { describe, expect, it } from 'vitest';

import type { AuthMeResponse, TenantContext } from '../../shared/api/authTypes';
import { resolvePostLoginPath, resolveTenantSwitchLandingPath } from './tenantSwitchLanding';

describe('resolveTenantSwitchLandingPath', () => {
  it('keeps a business page the next tenant can still open', () => {
    expect(resolveTenantSwitchLandingPath('/dashboard', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['bi:dashboard:view']
    }))).toBe('/dashboard');
  });

  it('sends a non-ADMIN tenant off platform config pages to the first runtime center page it can open', () => {
    expect(resolveTenantSwitchLandingPath('/platform/tenants', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['async-task:job:read', 'contract:instance:read', 'bi:dashboard:view']
    }))).toBe('/platform/async-jobs');
  });

  it('sends a non-ADMIN tenant with external site account permission to its runtime center page', () => {
    expect(resolveTenantSwitchLandingPath('/platform/tenants', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['external-automation:account:read']
    }))).toBe('/platform/credentials');
  });

  it('does not retain the unified route if the next session has only a platform grant without SUPER_ADMIN', () => {
    expect(resolveTenantSwitchLandingPath('/platform/credentials', authMe({
      tenantType: 'ADMIN',
      permissions: ['credential:platform-record:read']
    }))).toBe('/forbidden');
  });

  it('keeps a runtime center page the next non-ADMIN tenant can still open', () => {
    expect(resolveTenantSwitchLandingPath('/platform/async-jobs?status=FAILED#job-list', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['async-task:job:read', 'bi:dashboard:view']
    }))).toBe('/platform/async-jobs?status=FAILED#job-list');
  });

  it('falls back from platform config pages to a business page when runtime center is not available', () => {
    expect(resolveTenantSwitchLandingPath('/platform/tenants', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['bi:dashboard:view']
    }))).toBe('/dashboard');
  });

  it('leaves unregistered links after switching tenants', () => {
    expect(resolveTenantSwitchLandingPath('/platform/not-a-route?view=1', authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['async-task:job:read']
    }))).toBe('/platform/async-jobs');
  });

  it('falls back to forbidden when the next tenant has no business console permission', () => {
    expect(resolveTenantSwitchLandingPath('/platform/tenants', authMe({
      tenantType: 'ORGANIZATION'
    }))).toBe('/forbidden');
  });

  it.each([
    ['/platform/agents?thread=991&tab=runs', '/platform/agents?tab=runs'],
    ['/platform/agents?tab=capabilities&metadataScope=APP', '/platform/agents?tab=capabilities'],
    ['/platform/messages?metadataScope=APP&tab=rules&metadataScope=APP#list', '/platform/messages?tab=rules#list'],
    ['/platform/messages?tab=templates&metadataScope=APP', '/platform/messages?tab=templates'],
    ['/platform/async-jobs?jobId=991&status=FAILED&jobId=992#job-list', '/platform/async-jobs?status=FAILED#job-list'],
    ['/platform/sandboxes?sandboxId=991&operationId=992', '/platform/sandboxes'],
    ['/platform/ai/invocations?invocationId=991', '/platform/ai/invocations'],
    ['/platform/workflow-runs?runId=991&status=ACTIVE', '/platform/workflow-runs?status=ACTIVE'],
    ['/platform/reports?executionRequesterId=991&executionTraceId=old&executionStatus=FAILED', '/platform/reports?executionStatus=FAILED'],
    ['/platform/reports?snapshotReportDefinitionId=11&snapshotReportVersionId=22&snapshotShared=true', '/platform/reports?snapshotShared=true'],
    ['/platform/file-parsing/debug?profileVersionId=91&profileCode=abc&profileContentHash=hash&profileRowVersion=2', '/platform/file-parsing/debug'],
    ['/platform/workflow-runs/991/runtime?tab=tasks', '/platform/workflow-runs'],
    ['/PLATFORM/Workflow-Runs/991/Runtime/', '/platform/workflow-runs'],
    ['/platform/reports/snapshots/991/viewer', '/platform/reports'],
    ['/platform/bi/data-exchange/queries/991?returnTo=%2Fprevious', '/platform/bi/data-exchange'],
    ['/platform/metadata-releases/installations/991', '/platform/metadata-releases'],
    ['/platform/agents/991/studio', '/platform/agents'],
    ['/dashboard/regional?f=previous', '/dashboard'],
    ['/platform/account/security', '/platform/account/security'],
    ['/account/security', '/account/security'],
    ['/platform/messaging/subscriptions', '/platform/messaging/subscriptions']
  ])('leaves the previous tenant context at %s and opens %s', (source, expected) => {
    const me = authMe({ tenantType: 'ADMIN', roles: ['SUPER_ADMIN'] });

    expect(resolveTenantSwitchLandingPath(source, me)).toBe(expected);
    expect(resolvePostLoginPath(me, source)).toBe(source);
  });

  it.each([
    ['ADMIN', 'platform', 'credential:record:read'],
    ['ORGANIZATION', 'app', 'credential:record:read'],
    ['PLATFORM', 'app', 'external-automation:account:read']
  ] as const)('opens the visible credentials workspace when %s cannot keep tab %s', (tenantType, tab, permission) => {
    const me = authMe({ tenantType, permissions: [permission] });

    expect(resolveTenantSwitchLandingPath(`/platform/credentials?tab=${tab}`, me)).toBe('/platform/credentials');
  });

  it('keeps an authorized credentials tab without reopening the previous tenant’s account', () => {
    const me = authMe({
      tenantType: 'ORGANIZATION',
      permissions: ['credential:record:read', 'external-automation:account:read']
    });
    const source = '/platform/credentials?accountId=991&tab=site&tab=app';

    expect(resolveTenantSwitchLandingPath(source, me)).toBe('/platform/credentials?tab=site');
    expect(resolvePostLoginPath(me, source)).toBe(source);
  });

  it('keeps the messaging workspace but skips an unavailable tab', () => {
    const me = authMe({ tenantType: 'ADMIN', permissions: ['messaging:binding:read'] });

    expect(resolveTenantSwitchLandingPath('/platform/messaging/connections', me)).toBe('/platform/messaging');
    expect(resolveTenantSwitchLandingPath('/platform/messaging/bindings#list', me)).toBe('/platform/messaging/bindings#list');
  });

  it('preserves unrelated filters while discarding an inaccessible tab and a stale account selection', () => {
    const me = authMe({ tenantType: 'ORGANIZATION', permissions: ['credential:record:read'] });

    expect(resolveTenantSwitchLandingPath('/platform/credentials?tab=app&accountId=991&status=ACTIVE#list', me))
      .toBe('/platform/credentials?status=ACTIVE#list');
  });

  it('uses a permitted fallback if the new tenant cannot open the parent list', () => {
    const me = authMe({
      tenantType: 'ADMIN',
      permissions: ['report:snapshot:view', 'async-task:job:read']
    });

    expect(resolveTenantSwitchLandingPath('/platform/reports/snapshots/991/viewer', me)).toBe('/platform/async-jobs');
  });

  it('never promotes unregistered or malformed links to menu entries', () => {
    const me = authMe({ tenantType: 'ADMIN', permissions: ['bi:dashboard:view'] });

    for (const path of ['//invalid.invalid', '/platform/%zz?jobId=1', '/platform/unknown#item']) {
      expect(resolveTenantSwitchLandingPath(path, me)).toBe('/dashboard');
    }
  });
});

function authMe(options: {
  tenantType: TenantContext['tenantType'];
  permissions?: string[];
  roles?: string[];
}): AuthMeResponse {
  return { dataScopes: [], tenant: { tenantId: '2', tenantCode: 'organization', tenantType: options.tenantType, tenantName: '组织租户', tenantVersion: '0' }, principal: { principalType: 'SYS_USER' as const, principalId: '1001', displayName: 'Admin', userType: 'INTERNAL' }, roleCodes: options.roles ?? [], permissionCodes: options.permissions ?? [], app: { appId: '10', appCode: 'platform', appName: 'Platform', appVersion: '0' }, primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const };
}
