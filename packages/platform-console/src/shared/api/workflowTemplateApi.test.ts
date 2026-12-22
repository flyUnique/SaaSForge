import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  archiveWorkflowTemplate,
  createWorkflowTemplateDraft,
  getWorkflowTemplate,
  listWorkflowTemplateVersions,
  listWorkflowTemplates,
  publishWorkflowTemplate,
  updateWorkflowTemplateDraft,
  validateWorkflowTemplateDraft
} from './workflowTemplateApi';
import type { WorkflowTemplateDraftInput } from '../../entities/workflow/types';

describe('workflowTemplateApi', () => {
  afterEach(() => {
    clearAuthSession();
    vi.unstubAllGlobals();
  });

  it('preserves explicit node type and editor digests from published snapshots', async () => {
    const detail = templateDetail();
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...detail, authoringDigest: 'sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114', revisionDigest: 'sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828', nodes: [{ ...detail.nodes[0], nodeType: 'TOOL', extension: {} }] })));
    const result = await getWorkflowTemplate('agent-onboarding', 2, 'APP');
    expect(result.nodes[0].nodeType).toBe('TOOL');
    expect(result.authoringDigest).toBe('sha256:f55ff16f66f43360266b95db6f8fec01d76031054306ae4a4b380598f6cfd114');
    expect(result.revisionDigest).toBe('sha256:82f3e9c695dc6b8d1b11818d5701919e286de8d47f7c3eb3100c485f79e57828');
  });

  it('lists workflow templates with filters', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(page([templateSummary()])));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const result = await listWorkflowTemplates({
      pageNo: 1,
      pageSize: 20,
      keyword: 'agent',
      metadataScope: 'APP',
      flowMode: 'GRAPH',
      status: 'DRAFT'
    });

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflow/templates?pageNo=1&pageSize=20&metadataScope=APP&keyword=agent&flowMode=GRAPH&status=DRAFT',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(result.items[0].flowCode).toBe('agent-onboarding');
    expect(result.items[0].publishedVersion).toBe(1);
  });

  it('lists template versions by flow code', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response([templateVersion({ version: 2 })]));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const versions = await listWorkflowTemplateVersions('agent-onboarding', 'APP');

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflow/templates/agent-onboarding/versions?metadataScope=APP',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer access-token' })
      })
    );
    expect(versions[0].version).toBe(2);
  });

  it('loads and updates a graph template draft', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(templateDetail()))
      .mockResolvedValueOnce(response(templateDetail({ flowName: 'Agent onboarding updated' })));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const detail = await getWorkflowTemplate('agent-onboarding', 1, 'APP');
    const updated = await updateWorkflowTemplateDraft('agent-onboarding', 1, {
      expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64), expectedRevisionDigest: 'sha256:' + 'b'.repeat(64),
      flowName: 'Agent onboarding updated',
      metadataScope: 'APP',
      flowMode: 'GRAPH',
      nodes: detail.nodes,
      graphDefinition: detail.graphDefinition
    });

    expect(detail.graphDefinition.edges[0].edgeKey).toBe('start_to_collect');
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/workflow/templates/agent-onboarding/versions/1',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64), expectedRevisionDigest: 'sha256:' + 'b'.repeat(64),
      flowName: 'Agent onboarding updated',
          metadataScope: 'APP',
          flowMode: 'GRAPH',
          nodes: detail.nodes,
          graphDefinition: detail.graphDefinition
        })
      })
    );
    expect(updated.flowName).toBe('Agent onboarding updated');
  });

  it('creates a graph template draft', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response(templateDetail()));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const created = await createWorkflowTemplateDraft('agent-onboarding', draftInput());

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflow/templates/agent-onboarding/drafts',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify(draftInput())
      })
    );
    expect(created.flowMode).toBe('GRAPH');
  });

  it('validates a graph draft without saving', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({ valid: true, errors: [] }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const result = await validateWorkflowTemplateDraft(draftInput());

    expect(result.valid).toBe(true);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/workflow/templates/validate',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify(draftInput())
      })
    );
  });

  it('publishes and archives template versions', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(response(templateDetail({ status: 'PUBLISHED' })))
      .mockResolvedValueOnce(response(templateDetail({ status: 'ARCHIVED' })));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    const published = await publishWorkflowTemplate('agent-onboarding', 1, 'APP', { expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64), expectedRevisionDigest: 'sha256:' + 'b'.repeat(64) });
    const archived = await archiveWorkflowTemplate('agent-onboarding', 1, 'APP');

    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/v1/workflow/templates/agent-onboarding/versions/1/publish?metadataScope=APP',
      expect.objectContaining({ method: 'POST' })
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/v1/workflow/templates/agent-onboarding/versions/1/archive?metadataScope=APP',
      expect.objectContaining({ method: 'POST' })
    );
    expect(published.status).toBe('PUBLISHED');
    expect(archived.status).toBe('ARCHIVED');
  });

  it('rejects malformed workflow template responses', async () => {
    const fetchMock = vi.fn().mockResolvedValue(response({
      flowCode: '',
      flowName: 'Broken',
      version: 1
    }));
    vi.stubGlobal('fetch', fetchMock);
    setAuthSession({ accessToken: 'access-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });

    await expect(getWorkflowTemplate('agent-onboarding', 1, 'APP')).rejects.toThrow('Invalid metadata ownership scope');
  });
});

function response(data: unknown) {
  return {
    ok: true,
    json: async () => ({ success: true, data })
  };
}

function page(items: unknown[]) {
  return {
    items,
    total: '1',
    pageNo: 1,
    pageSize: 20,
    totalPages: '1',
    hasNext: false
  };
}

function templateSummary(overrides: Record<string, unknown> = {}) {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    latestVersion: 2,
    latestStatus: 'DRAFT',
    publishedVersion: 1,
    publishedAt: '2026-08-26T08:00:00Z',
    updatedAt: '2026-08-26T09:00:00Z',
    ...overrides
  };
}

function templateVersion(overrides: Record<string, unknown> = {}) {
  return {
    flowCode: 'agent-onboarding',
    version: 1,
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    status: 'PUBLISHED',
    publishedAt: '2026-08-26T08:00:00Z',
    updatedAt: '2026-08-26T09:00:00Z',
    ...overrides
  };
}

function templateDetail(overrides: Record<string, unknown> = {}) {
  return {
    authoringDigest: 'sha256:' + 'a'.repeat(64), revisionDigest: 'sha256:' + 'b'.repeat(64),
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      {
        nodeKey: 'start',
        nodeType: 'START',
        nodeName: 'Start',
        ownerType: 'SYSTEM',
        viewCode: 'start',
        sortNo: 10,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {}
      },
      {
        nodeKey: 'collect',
        nodeType: 'FORM',
        nodeName: 'Collect',
        ownerType: 'CUSTOMER',
        viewCode: 'collection-form',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {}
      }
    ],
    graphDefinition: {
      edges: [
        {
          edgeKey: 'start_to_collect',
          sourceNodeKey: 'start',
          sourcePort: 'success',
          targetNodeKey: 'collect',
          inputMapping: {}
        }
      ],
      limits: { maxNodeExecutions: 20 },
      designerPayload: {
        nodes: {
          start: { x: 80, y: 120 },
          collect: { x: 360, y: 120 }
        }
      }
    },
    publishedAt: null,
    ...overrides
  };
}

function draftInput(): WorkflowTemplateDraftInput {
  const detail = templateDetail();
  return {
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    nodes: detail.nodes as WorkflowTemplateDraftInput['nodes'],
    graphDefinition: detail.graphDefinition as WorkflowTemplateDraftInput['graphDefinition']
  };
}

 describe('current graph contract', () => {
  it.each(['flowMode', 'graphDefinition'])('rejects missing %s', async field => {
    const api = await import('./workflowTemplateApi');
    const raw = { metadataScope: 'APP', flowCode: 'x', flowName: 'X', flowMode: 'GRAPH', version: 1, status: 'DRAFT', nodes: [], graphDefinition: { edges: [], limits: {}, designerPayload: {} } } as Record<string, unknown>;
    delete raw[field];
    expect(() => api.parseWorkflowTemplateDetail(raw)).toThrow();
  });
  it('rejects missing explicit node type', async () => {
    const api = await import('./workflowTemplateApi');
    expect(() => api.parseWorkflowTemplateDetail({ metadataScope: 'APP', flowCode: 'x', flowName: 'X', flowMode: 'GRAPH', version: 1, status: 'DRAFT', nodes: [{ nodeKey: 'a', nodeName: 'A', ownerType: 'SYSTEM', viewCode: 'a', sortNo: 1, required: true }], graphDefinition: { edges: [] } })).toThrow();
  });
});

 it('rejects sequential template responses', async () => {
 const api = await import('./workflowTemplateApi');
 expect(() => api.parseWorkflowTemplateDetail({ metadataScope: 'APP', flowCode: 'x', flowName: 'X', flowMode: 'SEQUENTIAL', version: 1, status: 'DRAFT', nodes: [], graphDefinition: { edges: [] } })).toThrow();
 });


describe('explicit workflow author owner', () => {
  afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
  it.each(['APP', 'TENANT'] as const)('parses %s ownership in template and version lists', async metadataScope => {
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response(page([templateSummary({ metadataScope })])))
      .mockResolvedValueOnce(response([templateVersion({ metadataScope })])));

    const catalog = await listWorkflowTemplates({ metadataScope, pageNo: 1, pageSize: 20 });
    const versions = await listWorkflowTemplateVersions('agent-onboarding', metadataScope);

    expect(catalog.items[0].metadataScope).toBe(metadataScope);
    expect(versions[0].metadataScope).toBe(metadataScope);
  });

  it.each(['scope', 'resourceScope'])('rejects legacy %s in template and version lists', async field => {
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response(page([templateSummary({ [field]: 'APP' })])))
      .mockResolvedValueOnce(response([templateVersion({ [field]: 'APP' })])));

    await expect(listWorkflowTemplates({ metadataScope: 'APP', pageNo: 1, pageSize: 20 }))
      .rejects.toThrow('Use metadataScope for metadata ownership');
    await expect(listWorkflowTemplateVersions('agent-onboarding', 'APP'))
      .rejects.toThrow('Use metadataScope for metadata ownership');
  });

  it('rejects missing metadataScope in template and version lists', async () => {
    const summary = templateSummary();
    const version = templateVersion();
    delete (summary as Record<string, unknown>).metadataScope;
    delete (version as Record<string, unknown>).metadataScope;
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(response(page([summary])))
      .mockResolvedValueOnce(response([version])));

    await expect(listWorkflowTemplates({ metadataScope: 'APP', pageNo: 1, pageSize: 20 }))
      .rejects.toThrow('Invalid metadata ownership scope');
    await expect(listWorkflowTemplateVersions('agent-onboarding', 'APP'))
      .rejects.toThrow('Invalid metadata ownership scope');
  });

  it('keeps same code and version in App and tenant requests separate', async () => {
    const fetchMock = vi.fn().mockImplementation(async (url: string) => response({ ...templateDetail(), metadataScope: url.endsWith('metadataScope=APP') ? 'APP' : 'TENANT' }));
    vi.stubGlobal('fetch', fetchMock);
    const app = await getWorkflowTemplate('same-code', 1, 'APP');
    const tenant = await getWorkflowTemplate('same-code', 1, 'TENANT');
    expect(app.metadataScope).toBe('APP');
    expect(tenant.metadataScope).toBe('TENANT');
    expect(fetchMock.mock.calls.map(call => call[0])).toEqual([
      '/api/v1/workflow/templates/same-code/versions/1?metadataScope=APP',
      '/api/v1/workflow/templates/same-code/versions/1?metadataScope=TENANT'
    ]);
  });
  it('rejects a tenant row returned for an App author request', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response({ ...templateDetail(), metadataScope: 'TENANT' })));
    await expect(getWorkflowTemplate('same-code', 1, 'APP')).rejects.toThrow('owner metadataScope');
  });
  it('rejects a template response without an explicit author metadataScope', async () => {
    const unowned = { ...templateDetail() } as Record<string, unknown>;
    delete unowned.metadataScope;
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(response(unowned)));
    await expect(getWorkflowTemplate('same-code', 1, 'APP')).rejects.toThrow('Invalid metadata ownership scope');
  });
});
