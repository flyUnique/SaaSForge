import { beforeEach, describe, expect, it, vi } from 'vitest';

import { requestJson } from './httpClient';
import { findWorkflowStart, previewWorkflowStart, submitWorkflowStart } from './workflowManualStartApi';
import { WireContractError } from './wire';

vi.mock('./httpClient', () => ({ requestJson: vi.fn() }));
const transport = vi.mocked(requestJson);
const command = {
  flowCode: 'demo', version: 1, confirmationDigest: 'sha256:' + 'a'.repeat(64),
  requestId: '5daebde8-ceb5-4024-8b12-de4ac5f909ae', input: { size: 0 }
};
const preview = {
  appId: '9007199254740993', appName: '示例', tenantId: '3', tenantName: null, tenantCode: 'demo',
  flowCode: 'demo', flowName: '示例', version: 1, metadataScope: 'TENANT',
  confirmationDigest: command.confirmationDigest, inputMode: 'DECLARED',
  fields: [{ path: 'size', type: 'NUMBER', elementType: null, nullable: false, required: true }], effects: ['HTTP']
};
const receipt = {
  flowCode: 'demo', version: 1, requestId: command.requestId, runId: '9007199254740993', startedAt: '2026-12-12 00:00:00'
};

describe('workflow manual start wire contract', () => {
  beforeEach(() => { transport.mockReset(); });

  it('uses caller-scoped paths and sends only the approved start request', async () => {
    transport.mockResolvedValueOnce(preview).mockResolvedValueOnce(receipt).mockResolvedValueOnce(receipt);
    await expect(previewWorkflowStart('demo')).resolves.toEqual(preview);
    await expect(submitWorkflowStart(command)).resolves.toEqual(receipt);
    await expect(findWorkflowStart(command)).resolves.toEqual(receipt);
    expect(transport.mock.calls).toEqual([
      ['/workflows/runs/manual/preview?flowCode=demo'],
      ['/workflows/runs/manual', { method: 'POST', body: JSON.stringify(command) }],
      ['/workflows/runs/manual/receipts/' + command.requestId]
    ]);
  });

  it.each([{ tenantId: 3 }, { flowCode: 'unrelated' }, { fields: [] }, { fields: [...preview.fields, ...preview.fields] },
    { effects: ['UNKNOWN'] }, { confirmationDigest: 'invalid' }])('rejects a malformed preview %j', async change => {
    transport.mockResolvedValueOnce({ ...preview, ...change });
    await expect(previewWorkflowStart('demo')).rejects.toBeInstanceOf(WireContractError);
  });

  it('rejects coordinates that cannot be submitted or recovered without truncation', async () => {
    const longCode = 'a'.repeat(257);
    await expect(previewWorkflowStart(longCode)).rejects.toBeInstanceOf(WireContractError);
    expect(transport).not.toHaveBeenCalled();
    transport.mockResolvedValueOnce({ ...preview, version: 2_147_483_648 });
    await expect(previewWorkflowStart('demo')).rejects.toBeInstanceOf(WireContractError);
  });

  it.each([
    ['order', 'order.total'], ['order.total', 'order'], ['order..size'], ['meta.tenant_id'],
    ['variables.qty'], ['order.constructor'], ['a.b.c.d.e.f.g.h.i'], ['a'.repeat(65)]
  ])('rejects an invalid or overlapping start path %s before rendering any controls', async (...paths) => {
    transport.mockResolvedValueOnce({ ...preview, fields: paths.map(path => ({ ...preview.fields[0], path })) });
    await expect(previewWorkflowStart('demo')).rejects.toBeInstanceOf(WireContractError);
  });

  it('allows distinct sibling fields and names with a common prefix', async () => {
    const fields = ['order.quantity', 'order.amount', 'orders'].map(path => ({ ...preview.fields[0], path }));
    transport.mockResolvedValueOnce({ ...preview, fields });
    await expect(previewWorkflowStart('demo')).resolves.toMatchObject({ fields });
  });

  it.each([{ runId: 1 }, { requestId: 'unrelated' }, { version: 2 }, { flowCode: 'unrelated' }])(
    'never presents a mismatched receipt as a successful start %j', async change => {
      transport.mockResolvedValueOnce({ ...receipt, ...change });
      await expect(submitWorkflowStart(command)).rejects.toBeInstanceOf(WireContractError);
    });
});
