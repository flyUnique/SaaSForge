import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  createReleaseBundle,
  createReleaseTarget,
  replaceReleaseTargetCredential,
  createReportBundle,
  getInstallation,
  getReleaseSourceVersion,
  getActivationContext,
  installRelease,
  listEnvironmentBindings,
  listReleaseBundles,
  listInstallations,
  listReleaseTargets,
  preflightInstallation,
  pushReportBundle,
  saveEnvironmentBinding,
} from './metadataReleaseApi';

const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });

describe('metadataReleaseApi', () => {
  it.each([
    'REPORT_VERSION', 'BI_DATASET_VERSION', 'BI_DIMENSION', 'BI_METRIC_VERSION', 'BI_CHART', 'BI_DASHBOARD',
    'EXCHANGE_DATA_SOURCE', 'EXCHANGE_QUERY_VERSION', 'EXCHANGE_TEMPLATE', 'CACHE_POLICY',
    'MESSAGE_TEMPLATE', 'MESSAGE_EVENT_RULE', 'WORKFLOW_TEMPLATE', 'FILE_PARSE_PROFILE', 'DOCUMENT_TEMPLATE',
    'CONTRACT_TEMPLATE', 'IAM_INITIALIZATION_TEMPLATE', 'AI_PROMPT', 'AGENT_RELEASE', 'AGENT_SKILL_RELEASE',
    'AGENT_CAPABILITY', 'AGENT_POLICY', 'SANDBOX_TEMPLATE', 'SANDBOX_PROFILE', 'SANDBOX_PROVIDER_ROUTE',
    'CUSTOM_EXTENSION'
  ])('reads installation and activation roots for registered type %s', async (resourceType) => {
    const roots = [{ resourceType, resourceCode: 'resource', originDomain: 'source', version: '1' }];
    const installation = { installationId: '9007199254740993', bundleId: '9007199254740994', state: 'RECEIVED',
      planRevision: '0', planDigest: null, bindingSetDigest: 'a'.repeat(64), contentDigest: 'b'.repeat(64),
      versionNo: '0', roots, publicationStatus: 'NOT_INSTALLED', pendingPublicationRevision: false };
    const fetcher = vi.fn().mockResolvedValueOnce(reply(installation))
      .mockResolvedValueOnce(reply({ installation, roots, environmentRequirements: [], routes: [], releaseCompleted: false }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    expect((await getInstallation(installation.installationId)).roots).toEqual(roots);
    expect((await getActivationContext(installation.installationId)).roots).toEqual(roots);
  });

  it('refuses records and activation data for any installation other than the requested one', async () => {
    const installation = { installationId: '9007199254740993', bundleId: '703', state: 'READY',
      planRevision: '4', planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64),
      versionNo: '5' };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(reply(installation))
      .mockResolvedValueOnce(reply({ installation, roots: [], environmentRequirements: [], routes: [], releaseCompleted: false })));
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(getInstallation('9007199254740992')).rejects.toThrow('Invalid metadata release response');
    await expect(getActivationContext('9007199254740992')).rejects.toThrow('Invalid metadata release response');
  });

  it('rejects another published version returned by an exact version lookup', async () => {
    const version = { id: '9223372036854775806', label: '修订 2', lifecycle: 'PUBLISHED', exportable: true };
    const resource = { id: '456', code: 'report-a', label: '报表 A', metadataScope: 'APP' as const };
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(reply(version)).mockResolvedValueOnce(reply(version)));
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
    await expect(getReleaseSourceVersion('REPORT_VERSION', resource, '9223372036854775805'))
      .rejects.toThrow('Invalid metadata release response');
    await expect(getReleaseSourceVersion('REPORT_VERSION', resource, version.id)).resolves.toEqual(version);
  });

  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('lists saved bundles with lossless IDs and a cursor', async () => {
    const fetcher = vi.fn().mockResolvedValue(reply({
      items: [{ bundleId: '9007199254740993', roots: [{
        key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode: 'platform', resourceCode: 'sales' },
        originDomain: 'reporting', version: '2', portableDigest: 'a'.repeat(64)
      }], bundleDigest: 'b'.repeat(64), artifactCount: 2,
      createdAt: '2026-09-24T02:22:08Z', pushCount: '0', receivedCount: '0' }],
      nextBeforeId: '9007199254740993'
    }));
    vi.stubGlobal('fetch', fetcher);
    const page = await listReleaseBundles();
    expect(page.items[0]?.bundleId).toBe('9007199254740993');
    expect(page.nextBeforeId).toBe('9007199254740993');
    expect(fetcher).toHaveBeenCalledWith('/api/v1/metadata-releases/bundles?limit=20', expect.anything());
  });

  it('requests bounded target and installation pages with lossless IDs', async () => {
    const target = { targetId: '9007199254740993', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'https://target.example.test',
      status: 'ACTIVE', versionNo: '0' };
    const installation = { installationId: '9007199254740994', bundleId: '9007199254740995',
      state: 'RECEIVED', planRevision: '0', bindingSetDigest: 'a'.repeat(64),
      contentDigest: 'b'.repeat(64), versionNo: '0', publicationStatus: 'NOT_INSTALLED', pendingPublicationRevision: false,
      roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'reporting', version: '2' }] };
    const fetcher = vi.fn().mockResolvedValueOnce(reply({ items: [target], total: '21',
      pageNo: 2, pageSize: 10, totalPages: '3', hasNext: true }))
      .mockResolvedValueOnce(reply({ items: [installation], total: '11',
        pageNo: 2, pageSize: 10, totalPages: '2', hasNext: false }));
    vi.stubGlobal('fetch', fetcher);

    const targets = await listReleaseTargets(2, 10);
    const installations = await listInstallations(2, 10);

    expect(targets.items[0]?.targetId).toBe(target.targetId);
    expect(targets.items[0]?.versionNo).toBe('0');
    expect(targets.total).toBe(21);
    expect(installations.items[0]?.installationId).toBe(installation.installationId);
    expect(installations.items[0]?.planRevision).toBe('0');
    expect(installations.items[0]?.publicationStatus).toBe('NOT_INSTALLED');
    expect(installations.items[0]?.roots).toEqual(installation.roots);
    expect(installations.items[0]?.pendingPublicationRevision).toBe(false);
    expect(fetcher).toHaveBeenNthCalledWith(1,
      '/api/v1/metadata-releases/targets?pageNo=2&pageSize=10', expect.anything());
    expect(fetcher).toHaveBeenNthCalledWith(2,
      '/api/v1/metadata-releases/installations?pageNo=2&pageSize=10', expect.anything());
  });

  it('registers a target using an API key and keeps the returned ID lossless without echoing the key', async () => {
    const fetcher = vi.fn().mockResolvedValue(reply({
      targetId: '9007199254740993', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'http://127.0.0.1:8081',
      status: 'ACTIVE', versionNo: '0'
    }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const target = await createReleaseTarget({
      targetCode: 'local-b', targetEnvironmentId: 'local-b',
      serviceBaseUrl: 'http://127.0.0.1:8081', credentialId: '901'
    });

    expect(target.targetId).toBe('9007199254740993');
    expect(target).not.toHaveProperty('apiKey');
    expect(fetcher).toHaveBeenCalledWith('/api/v1/metadata-releases/targets', expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({
        targetCode: 'local-b', targetEnvironmentId: 'local-b',
        serviceBaseUrl: 'http://127.0.0.1:8081', credentialId: '901'
      })
    }));
  });

  it('replaces a stored target API key without returning it', async () => {
    const fetcher = vi.fn().mockResolvedValue(reply({
      targetId: '601', targetCode: 'local-b', targetEnvironmentId: 'local-b',
      targetAppCode: 'app-a', serviceBaseUrl: 'https://target.example.test',
      status: 'ACTIVE', versionNo: '1'
    }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const target = await replaceReleaseTargetCredential('601', '0', '901');

    expect(target).not.toHaveProperty('credentialMode');
    expect(target).not.toHaveProperty('apiKey');
    expect(fetcher).toHaveBeenCalledWith('/api/v1/metadata-releases/targets/601/credential', expect.objectContaining({
      method: 'PUT', body: JSON.stringify({ credentialId: '901', expectedVersion: '0' })
    }));
  });

  it.each([false, true])('reads target-scoped activation choices and completion %s with lossless IDs', async (releaseCompleted) => {
    const fetcher = vi.fn().mockResolvedValue(reply({
      installation: {
        installationId: '701', bundleId: '703', state: 'READY', planRevision: '4',
        planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64),
        contentDigest: 'c'.repeat(64), versionNo: '5'
      },
      releaseCompleted,
      roots: [{ resourceType: 'REPORT_VERSION', resourceCode: 'sales', originDomain: 'dev', version: 'v2' }],
      environmentRequirements: [{ logicalKey: 'configuration:opaque', kind: 'EXCHANGE_DATA_SOURCE', sourceResourceCode: 'finance-db' }],
      routes: [{ identity: { scope: 'APP', appId: '2', tenantId: null, resourceType: 'REPORT_VERSION', resourceKey: 'sales' }, candidate: { origin: 'NATIVE', version: '9007199254740993', preparation: null } }]
    }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const choices = await getActivationContext('701');

    expect(choices.releaseCompleted).toBe(releaseCompleted);
    expect(choices.environmentRequirements).toEqual([{ logicalKey: 'configuration:opaque', kind: 'EXCHANGE_DATA_SOURCE', sourceResourceCode: 'finance-db' }]);
    expect(choices.routes[0]?.candidate?.version).toBe('9007199254740993');
    expect(choices.routes[0]?.identity).toMatchObject({scope: 'APP', appId: '2'});
    expect(fetcher).toHaveBeenCalledWith(
      '/api/v1/metadata-releases/installations/701/activation-context',
      expect.not.objectContaining({ method: 'POST' })
    );
  });

  it('creates and pushes an exact published report version using string IDs', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(reply(bundleResponse()))
      .mockResolvedValueOnce(reply({ targetEnvironmentId: 'prod-hk', installationId: '9007199254740993', state: 'RECEIVED' }));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const bundle = await createReportBundle({
      reportCode: 'monthly-sales', reportVersionId: '9007199254740992', appCode: 'platform', originDomain: 'reporting'
    });
    const receipt = await pushReportBundle(bundle.bundleId, '7201', 'promotion-1');

    expect(bundle.bundle.artifacts[0]?.ref.version).toBe('7');
    expect(receipt.installationId).toBe('9007199254740993');
    expect(fetcher).toHaveBeenNthCalledWith(1, '/api/v1/metadata-releases/bundles', expect.objectContaining({
      method: 'POST',
      body: JSON.stringify({ roots: [{
        resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode: 'platform',
        resourceCode: 'monthly-sales', localVersionId: '9007199254740992', originDomain: 'reporting'
      }] })
    }));
    expect(fetcher).toHaveBeenNthCalledWith(2, '/api/v1/metadata-releases/bundles/701/push', expect.objectContaining({
      method: 'POST', body: JSON.stringify({ targetId: '7201' }),
      headers: expect.objectContaining({ 'idempotency-key': 'promotion-1' })
    }));
  });

  it('creates a package for a supported non-report root without converting the version ID', async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(reply(bundleResponse()));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await createReleaseBundle([{
      resourceType: 'BI_DATASET_VERSION', metadataScope: 'APP', appCode: 'platform',
      resourceCode: 'sales', localVersionId: '9007199254740993', originDomain: 'bi'
    }]);

    expect(fetcher).toHaveBeenCalledWith('/api/v1/metadata-releases/bundles', expect.objectContaining({
      method: 'POST', body: JSON.stringify({ roots: [{
        resourceType: 'BI_DATASET_VERSION', metadataScope: 'APP', appCode: 'platform',
        resourceCode: 'sales', localVersionId: '9007199254740993', originDomain: 'bi'
      }] })
    }));
  });

  it('keeps preflight revision and target binding IDs lossless and sends the expected revision', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(reply(preflightResponse()))
      .mockResolvedValueOnce(reply(bindingResponse()))
      .mockResolvedValueOnce(reply({ jobId: '991', installationId: '9007199254740993', status: 'PENDING' }));
    vi.stubGlobal('fetch', fetcher);

    const preflight = await preflightInstallation('9007199254740993');
    const binding = await saveEnvironmentBinding('9007199254740993', {
      logicalKey: 'finance-db', value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '9007199254740995', configRevisionId: '9007199254740996' }, expectedRevision: '4'
    });
    await installRelease('9007199254740993', preflight.planRevision, 'install-1');

    expect(preflight.validationReport.issues[0]?.resourceKey).toBe('finance-db');
    expect(binding.value).toEqual({ kind: 'EXCHANGE_DATA_SOURCE', versionId: '9007199254740995', configRevisionId: '9007199254740996' });
    expect(fetcher).toHaveBeenNthCalledWith(3, '/api/v1/metadata-releases/installations/9007199254740993/install', expect.objectContaining({
      body: JSON.stringify({ planRevision: '5', idempotencyKey: 'install-1' })
    }));
  });

  it('keeps retries within one session idempotent and starts a new task for a new session', async () => {
    const fetcher = vi.fn().mockImplementation(() => Promise.resolve(reply({
      jobId: '991', installationId: '701', status: 'PENDING'
    })));
    vi.stubGlobal('fetch', fetcher);
    setAuthSession({ accessToken: 'first-token', sessionId: '801', version: 'first-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    await installRelease('701', '4');
    await installRelease('701', '4');
    setAuthSession({ accessToken: 'second-token', sessionId: '802', version: 'second-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z' });
    await installRelease('701', '4');
    const keys = fetcher.mock.calls.map(([, options]) => JSON.parse(options.body).idempotencyKey);
    expect(keys[0]).toEqual(keys[1]);
    expect(keys[2]).not.toEqual(keys[0]);
    expect(keys.join()).not.toContain('token');
  });

  it('loads registered targets and restores persisted installation and environment binding scope', async () => {
    const fetcher = vi.fn()
      .mockResolvedValueOnce(reply({ items: [{
        targetId: '601', targetCode: 'prod-hk', targetEnvironmentId: 'prod-hk', targetAppCode: 'platform',
        serviceBaseUrl: 'https://target.example.test', status: 'ACTIVE', versionNo: '0'
      }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }))
      .mockResolvedValueOnce(reply({
        installationId: '701', bundleId: '702', state: 'BINDING_REQUIRED', planRevision: '1',
        planDigest: 'a'.repeat(64), bindingSetDigest: 'b'.repeat(64), contentDigest: 'c'.repeat(64), versionNo: '2'
      }))
      .mockResolvedValueOnce(reply([{
        installationId: '701', newVariant: false, bindingId: '711', revision: '3',
        logicalKey: 'warehouse', value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '721', configRevisionId: '731' }, targetConfigRevision: '731', targetEvidenceDigest: 'a'.repeat(64),
        bindingDigest: 'd'.repeat(64)
      }]));
    vi.stubGlobal('fetch', fetcher);

    const targets = await listReleaseTargets();
    const installation = await getInstallation('701');
    const bindings = await listEnvironmentBindings('701');

    expect(targets.items[0]?.targetCode).toBe('prod-hk');
    expect(installation.state).toBe('BINDING_REQUIRED');
    expect(bindings[0]).toMatchObject({ logicalKey: 'warehouse', revision: '3', targetConfigRevision: '731' });
  });

  it('rejects malformed responses and unsafe numeric IDs', async () => {
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(reply({ ...preflightResponse(), planRevision: '05' }))
      .mockResolvedValueOnce(reply({ targetEnvironmentId: 'prod-hk', installationId: 9007199254740992, state: 'RECEIVED' })));

    await expect(preflightInstallation('701')).rejects.toThrow();
    await expect(pushReportBundle('701', '702', 'push-2')).rejects.toThrow();
  });
});

function bundleResponse() {
  const ref = {
    key: { resourceType: 'REPORT_VERSION', metadataScope: 'APP', appCode: 'platform', resourceCode: 'monthly-sales' },
    originDomain: 'reporting', version: '7', portableDigest: 'a'.repeat(64)
  };
  return {
    bundleId: '701',
    bundle: {
      schemaVersion: 1, originBundleKey: 'reporting:monthly-sales:7', roots: [ref],
      artifacts: [{ ref, schemaVersion: 1, payloadJson: '{}', dependencies: [], environmentRequirements: [], capabilities: [] }],
      bundleDigest: 'b'.repeat(64)
    }
  };
}

function preflightResponse() {
  return {
    state: 'BINDING_REQUIRED', planRevision: '5', planDigest: 'c'.repeat(64),
    validationReport: { issues: [{ code: 'BINDING_REQUIRED', resourceKey: 'finance-db', fieldPath: 'environmentRequirements' }], evidenceDigest: 'd'.repeat(64) }
  };
}

function bindingResponse() {
  return {
    installationId: '9007199254740993', newVariant: true, bindingId: '710', revision: '5',
    logicalKey: 'finance-db', value: { kind: 'EXCHANGE_DATA_SOURCE', versionId: '9007199254740995', configRevisionId: '9007199254740996' },
    targetConfigRevision: '9007199254740996', targetEvidenceDigest: 'a'.repeat(64), bindingDigest: 'e'.repeat(64)
  };
}
