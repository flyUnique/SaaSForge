import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  getFileParseProjectionOutput,
  listFileParseProjectionEvidence,
  getFileParseProjectionEvidenceBody,
  getFileParseProjectionStructure,
  listFileParseProjections,
  parseFileParseProjectionSummary
} from './fileParsingProjectionFlowApi';
const hash = 'a'.repeat(64);
const summary = {
  owner: { requestId: '100', receiptId: '400', groupId: '41', stage: 'CLEAN' },
  purpose: 'PURE_REPLAY',
  qualityRoundCode: 'second',
  planDigest: hash,
  proofDigest: hash,
  inputDigest: hash,
  outputDigest: hash,
  selectedCount: 1,
  evaluationCount: 0,
  decisionCount: 0,
  invocationCount: 1
};
const target = { requestId: '100', receiptId: '400' };
const page = (items: unknown[]) => ({
  items,
  total: String(items.length),
  pageNo: 1,
  pageSize: 20,
  totalPages: '1',
  hasNext: false
});
afterEach(() => {
  vi.unstubAllGlobals();
});
describe('receipt-owned pure projection boundary', () => {
  it('accepts only native receipt/group identifiers, pure stages and explicit proof purpose', () => {
    expect(parseFileParseProjectionSummary(summary).owner.groupId).toBe('41');
    for (const invalid of [
      { ...summary, owner: { ...summary.owner, groupId: 41 } },
      { ...summary, owner: { ...summary.owner, stage: 'NORMALIZE' } },
      { ...summary, purpose: 'DURABLE_FLOW' },
      { ...summary, flowRunId: '999' },
      { ...summary, selectedCount: 4097 }
    ])
      expect(() => parseFileParseProjectionSummary(invalid)).toThrow();
  });
  it('loads only a bounded actual receipt page and rejects unrelated owners', async () => {
    const fetch = vi
      .fn()
      .mockImplementation(
        async () =>
          new Response(JSON.stringify({ success: true, data: page([summary]) }))
      );
    vi.stubGlobal('fetch', fetch);
    expect(
      (await listFileParseProjections(target, { pageNo: 1, pageSize: 20 }))
        .items
    ).toHaveLength(1);
    expect(String(fetch.mock.calls[0][0])).toContain(
      '/requests/100/stages/400/projections?'
    );
    await expect(
      listFileParseProjections(target, { pageNo: 1, pageSize: 101 })
    ).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(1);
    fetch.mockImplementation(
      async () =>
        new Response(
          JSON.stringify({
            success: true,
            data: page([
              { ...summary, owner: { ...summary.owner, receiptId: '401' } }
            ])
          })
        )
    );
    await expect(
      listFileParseProjections(target, { pageNo: 1, pageSize: 20 })
    ).rejects.toThrow();
  });
  it('pins the frozen structure and preserves original JSON number tokens in protected output', async () => {
    const row = parseFileParseProjectionSummary(summary);
    const fetch = vi.fn().mockImplementation(async (url: unknown) =>
      String(url).endsWith('/structure')
        ? new Response(
            JSON.stringify({
              success: true,
              data: {
                planDigest: hash,
                nodes: [
                  {
                    logicalId: 'transform',
                    nodePath: 'body',
                    parentPath: null,
                    kind: 'TOOL',
                    toolCode: 'builtin.clean',
                    toolVersion: '1'
                  }
                ]
              }
            })
          )
        : new Response(
            `{"success":true,"data":{"contentType":"application/json","value":{"big":9007199254740993,"decimal":0.123456789012345678901},"digest":"${hash}"}}`
          )
    );
    vi.stubGlobal('fetch', fetch);
    expect((await getFileParseProjectionStructure(row)).nodes).toHaveLength(1);
    const body = await getFileParseProjectionOutput(row);
    expect(body.valueSource).toContain('9007199254740993');
    expect(body.valueSource).toContain('0.123456789012345678901');
    expect(String(fetch.mock.calls[1][0])).toContain(
      '/stages/400/projections/41/CLEAN/output'
    );
  });
  it('pages real retained evidence and explicitly reads its protected body', async () => {
    const row = parseFileParseProjectionSummary(summary);
    const evidence = {
      kind: 'INVOCATION' as const,
      index: 0,
      key: hash,
      digest: hash,
      byteSize: 120,
      readable: true
    };
    const fetch = vi
      .fn()
      .mockImplementation(
        async (url: unknown) =>
          new Response(
            String(url).includes('/body')
              ? `{"success":true,"data":{"contentType":"application/json","value":{"toolResultDigest":"${hash}"},"digest":"${hash}"}}`
              : JSON.stringify({ success: true, data: page([evidence]) })
          )
      );
    vi.stubGlobal('fetch', fetch);
    expect(
      (
        await listFileParseProjectionEvidence(row, 'INVOCATION', {
          pageNo: 1,
          pageSize: 20
        })
      ).items
    ).toHaveLength(1);
    expect(String(fetch.mock.calls[0][0])).toContain(
      '/41/CLEAN/evidence/INVOCATION?'
    );
    expect(
      (await getFileParseProjectionEvidenceBody(row, evidence)).digest
    ).toBe(hash);
    expect(String(fetch.mock.calls[1][0])).toContain(
      '/41/CLEAN/evidence/INVOCATION/0/body'
    );
    await expect(
      getFileParseProjectionEvidenceBody(row, { ...evidence, readable: false })
    ).rejects.toThrow();
    expect(fetch).toHaveBeenCalledTimes(2);
  });
  it('rejects a structure or body from another immutable proof snapshot', async () => {
    const row = parseFileParseProjectionSummary(summary);
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            success: true,
            data: { planDigest: 'b'.repeat(64), nodes: [] }
          })
        )
      )
    );
    await expect(getFileParseProjectionStructure(row)).rejects.toThrow();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            success: true,
            data: {
              contentType: 'application/json',
              value: {},
              digest: 'b'.repeat(64)
            }
          })
        )
      )
    );
    await expect(getFileParseProjectionOutput(row)).rejects.toThrow();
  });
});
