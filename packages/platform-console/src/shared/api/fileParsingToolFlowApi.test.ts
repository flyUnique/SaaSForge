import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession, setAuthSession } from './authSessionStorage';
import {
  listFileParseTools,
  listFileParseFlowStageSchemas,
  parseFileParseExpressionProvider,
  parseFileParseToolOption,
  previewFileParseToolFlow
} from './fileParsingToolFlowApi';
import { parseFileParseFlowDefinition } from './fileParsingToolFlowContract';
const descriptor = {
  code: 'projection.clean',
  version: '1',
  implementationDigest: 'a'.repeat(64),
  allowedStages: ['CLEAN'],
  supportedTargets: ['IN_PROCESS'],
  inputSchema: { type: 'object' },
  parameterSchema: { type: 'object' },
  outputSchema: { type: 'object' },
  effectClass: 'PURE',
  resourceLimits: {
    maximumInputBytes: 100,
    maximumOutputBytes: 100,
    maximumArtifactBytes: 100,
    maximumPixels: 100,
    timeoutSeconds: 1
  },
  supportedContentFailures: [],
  replayContract: 'PURE_RECOMPUTE',
  debugSupport: ['RULE_REPLAY'],
  outputRoles: [],
  provenanceContract: 'v1',
  retryContract: {
    retryableFailures: [],
    maximumAttempts: 1,
    nativeQuerySupported: false,
    nativeIdempotencySupported: false
  },
  portGrants: []
};
const flowText =
  '{"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"read","tool":{"code":"test.read","version":"1"},"inputs":{"amount":{"type":"CONSTANT","value":9007199254740993}},"parameters":{},"retry":{"maxAttempts":1}}}';
function auth() {
  setAuthSession({
    accessToken: 'controlled',
    accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture',
    refreshTokenExpiresAt: '2099-02-01T00:00:00Z',
    sessionId: '9001'
  });
}
afterEach(() => {
  clearAuthSession();
  vi.unstubAllGlobals();
});
describe('Flow HTTP contract', () => {
  it('sends tool dependency filters and the requested server page size', async () => {
    auth();
    const fetch = vi.fn().mockResolvedValue(new Response(JSON.stringify({ success: true, data: {
      items: [], total: '0', pageNo: 2, pageSize: 20, totalPages: '0', hasNext: false
    } }), { status: 200 }));
    vi.stubGlobal('fetch', fetch);
    await listFileParseTools('EXTRACT', 2, undefined, 'OCR', 20);
    expect(String(fetch.mock.calls[0]![0])).toContain('pageSize=20');
    expect(String(fetch.mock.calls[0]![0])).toContain('stageCode=EXTRACT');
    expect(String(fetch.mock.calls[0]![0])).toContain('capability=OCR');
  });
  it('rejects unknown enums and numeric versions instead of coercing catalog entries', () => {
    expect(
      parseFileParseToolOption({ descriptor, requiresTargetBinding: false })
        .descriptor.code
    ).toBe('projection.clean');
    expect(() =>
      parseFileParseToolOption({
        descriptor: { ...descriptor, version: 1 },
        requiresTargetBinding: false
      })
    ).toThrow();
    expect(() =>
      parseFileParseToolOption({
        descriptor: { ...descriptor, supportedTargets: ['FAKE'] },
        requiresTargetBinding: false
      })
    ).toThrow();
    expect(() =>
      parseFileParseToolOption({
        descriptor: { ...descriptor, outputRoles: ['MADE_UP'] },
        requiresTargetBinding: false
      })
    ).toThrow();
    expect(() =>
      parseFileParseExpressionProvider({
        coordinates: {
          providerCode: 'AVIATOR',
          providerContractVersion: '1',
          dialectVersion: 'SAFE_V1'
        },
        securityProfileVersion: '1',
        engineArtifactVersion: '1',
        authoringProfile: {},
        capabilities: {
          supportedResultTypes: ['OBJECT'],
          deterministic: true,
          functions: [],
          implementation: {}
        }
      })
    ).toThrow();
  });
  it('uses bounded actual catalog pages and no caller App or tenant overrides', async () => {
    auth();
    const fetch = vi.fn().mockResolvedValue({
      ok: true,
      text: async () =>
        JSON.stringify({
          success: true,
          data: {
            items: [{ descriptor, requiresTargetBinding: false }],
            total: '1',
            pageNo: 2,
            pageSize: 100,
            totalPages: '1',
            hasNext: false
          }
        })
    });
    vi.stubGlobal('fetch', fetch);
    const page = await listFileParseTools('CLEAN', 2);
    expect(page.items).toHaveLength(1);
    expect(String(fetch.mock.calls[0][0])).toContain(
      '/catalog/tools?pageNo=2&pageSize=100&stageCode=CLEAN'
    );
  });
  it('previews exact logical JSON and validates string IDs and Long costs', async () => {
    auth();
    const data = `{"profileVersionId":"9007199254740993","rowVersionNo":"2","preview":{"stageContract":{},"plan":{"definition":${flowText},"digest":"digest","cost":{"staticNodes":"1","dynamicNodes":"1","toolAttempts":"1","expressionEvaluations":"0","persistedOutputBytes":"100"}}}}`;
    const fetch = vi.fn().mockResolvedValue({
      ok: true,
      text: async () => `{"success":true,"data":${data}}`
    });
    vi.stubGlobal('fetch', fetch);
    const preview = await previewFileParseToolFlow(
      'test/profile',
      'MAP',
      parseFileParseFlowDefinition(flowText)
    );
    expect(preview.profileVersionId).toBe('9007199254740993');
    expect(fetch.mock.calls[0][1].body).toContain('9007199254740993');
    expect(fetch.mock.calls[0][1].body).not.toContain('literal');
    fetch.mockResolvedValue({
      ok: true,
      text: async () =>
        `{"success":true,"data":${data.replace('"profileVersionId":"9007199254740993"', '"profileVersionId":9007199254740993')}}`
    });
    await expect(
      previewFileParseToolFlow(
        'test',
        'MAP',
        parseFileParseFlowDefinition(flowText)
      )
    ).rejects.toThrow();
  });
});

it('loads server Stage Schemas with no client scope overrides and rejects malformed contracts', async () => {
  auth();
  const contract = {
    code: 'native.extract',
    version: '1',
    implementationDigest: 'a'.repeat(64),
    stage: 'EXTRACT',
    input: { schema: { type: 'object' } },
    output: { schema: { type: 'object' } }
  };
  const fetch = vi.fn().mockResolvedValue({
    ok: true,
    text: async () => JSON.stringify({ success: true, data: [contract] })
  });
  vi.stubGlobal('fetch', fetch);
  expect((await listFileParseFlowStageSchemas())[0].input.schema).toEqual({
    type: 'object'
  });
  expect(String(fetch.mock.calls[0][0])).toContain(
    '/catalog/flow-stage-schemas'
  );
  expect(String(fetch.mock.calls[0][0])).not.toMatch(/appId|tenantId/);
  fetch.mockResolvedValue({
    ok: true,
    text: async () =>
      JSON.stringify({
        success: true,
        data: [{ ...contract, stage: 'UNKNOWN' }]
      })
  });
  await expect(listFileParseFlowStageSchemas()).rejects.toThrow();
});

it('preserves original Schema enum and const source tokens from actual catalog transport', async () => {
  auth();
  const raw = JSON.stringify({
    success: true,
    data: {
      items: [{ descriptor, requiresTargetBinding: false }],
      total: '1',
      pageNo: 1,
      pageSize: 100,
      totalPages: '1',
      hasNext: false
    }
  }).replace(
    '"parameterSchema":{"type":"object"}',
    '"parameterSchema":{"type":"object","additionalProperties":false,"required":["amount","ratio"],"properties":{"amount":{"type":"integer","enum":[9007199254740993]},"ratio":{"type":"number","const":0.123456789012345678901}}}'
  );
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValue({
        ok: true,
        json: async () => JSON.parse(raw),
        text: async () => raw
      })
  );
  const { schemaEntryErrors, schemaProperties } = await import(
    '../ui/JsonEditor/jsonSchemaEditorModel'
  );
  const { sourceEditorEntry } = await import(
    '../ui/JsonEditor/jsonSourceEditorModel'
  );
  const option = (await listFileParseTools('CLEAN')).items[0];
  const fields = schemaProperties(option.descriptor.parameterSchema);
  expect(
    schemaEntryErrors(fields.amount, sourceEditorEntry('9007199254740993'))
  ).toEqual([]);
  expect(
    schemaEntryErrors(
      fields.ratio,
      sourceEditorEntry('0.123456789012345678901')
    )
  ).toEqual([]);
});
