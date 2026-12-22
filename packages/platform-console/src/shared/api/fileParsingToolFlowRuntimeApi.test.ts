import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  listFileParseFlowNodes,
  getFileParseFlowOutput,
  listFileParseFlowRuns
} from './fileParsingToolFlowRuntimeApi';
import {
  parseFlowNode,
  parseFlowSummary,
  parseFlowAttempt,
  parseFlowReadBody
} from './fileParsingToolFlowRuntimeContract';
import { parseJsonSource } from '../utils/jsonSource';
import {
  runtimeFlow,
  runtimeNode,
  runtimePage
} from '../../features/file-parsing/tool-flow/fileParseFlowRuntimeFixtures';
const target = {
  kind: 'DEBUG' as const,
  runId: '7',
  runCaseId: '8',
  side: 'CANDIDATE' as const
};
afterEach(() => {
  vi.unstubAllGlobals();
});
describe('scoped runtime response boundary', () => {
  it('keeps the actual native projection group and rejects a fabricated numeric group identifier', () => {
    const grouped = {
      ...runtimeFlow,
      stageReceiptId: '400',
      owner: {
        ownerKind: 'PRODUCTION_STAGE',
        scope: { tenantId: '7', sourceAppId: '10' },
        requestId: '100',
        owningStage: 'CLEAN',
        projectionGroupId: '41'
      }
    };
    expect(parseFlowSummary(grouped).owner).toHaveProperty(
      'projectionGroupId',
      '41'
    );
    expect(() =>
      parseFlowSummary({
        ...grouped,
        owner: { ...grouped.owner, projectionGroupId: 41 }
      })
    ).toThrow();
    expect(() =>
      parseFlowSummary({
        ...grouped,
        owner: { ...grouped.owner, owningStage: 'EXTRACT' }
      })
    ).toThrow();
  });

  it('rejects numeric IDs and unknown owner/state discriminators', () => {
    expect(() => parseFlowNode({ ...runtimeNode, nodeId: 30 })).toThrow();
    expect(() =>
      parseFlowNode({ ...runtimeNode, state: 'UNKNOWN_SUCCESS' })
    ).toThrow();
    expect(() =>
      parseFlowSummary({
        ...runtimeFlow,
        owner: { ...runtimeFlow.owner, ownerKind: 'PRODUCTION_DEBUG' }
      })
    ).toThrow();
    expect(() =>
      parseFlowAttempt({
        attemptId: '1',
        nodeId: '2',
        nativeReference: { id: 3 }
      })
    ).toThrow();
  });
  it('preserves arbitrary JSON number source tokens in a separately read body', () => {
    const parsed = parseFlowReadBody(
      parseJsonSource(
        '{"contentType":"application/json","value":{"big":9007199254740993,"decimal":0.123456789012345678901},"digest":"test"}'
      )
    );
    expect(parsed.valueSource).toContain('9007199254740993');
    expect(parsed.valueSource).toContain('0.123456789012345678901');
  });
  it('uses the exact production receipt or Golden owner and bounds selected-item queries', async () => {
    const wire = {
      items: [runtimeNode],
      total: '1',
      pageNo: 1,
      pageSize: 100,
      totalPages: '1',
      hasNext: false
    };
    const fetch = vi
      .fn()
      .mockResolvedValue(
        new Response(JSON.stringify({ success: true, data: wire }))
      );
    vi.stubGlobal('fetch', fetch);
    await listFileParseFlowNodes(target, '20', {
      pageNo: 1,
      pageSize: 100,
      parentNodeId: '30',
      itemOrder: 0
    });
    expect(String(fetch.mock.calls[0][0])).toContain(
      '/debug/runs/7/cases/8/flows/20/nodes?'
    );
    expect(String(fetch.mock.calls[0][0])).toContain('itemOrder=0');
    await expect(
      listFileParseFlowNodes(target, '20', { pageNo: 1, pageSize: 101 })
    ).rejects.toThrow();
    await expect(
      listFileParseFlowNodes(target, '20', {
        pageNo: 1,
        pageSize: 100,
        itemOrder: 0
      })
    ).rejects.toThrow();
    const summary = {
      ...runtimeFlow,
      owner: {
        ownerKind: 'PRODUCTION_STAGE',
        scope: { tenantId: '7', sourceAppId: '10' },
        requestId: '100',
        owningStage: 'EXTRACT'
      },
      stageReceiptId: '400'
    };
    fetch.mockResolvedValue(
      new Response(
        JSON.stringify({ success: true, data: { ...wire, items: [summary] } })
      )
    );
    await listFileParseFlowRuns(
      { kind: 'PRODUCTION', requestId: '100', receiptId: '400' },
      { pageNo: 1, pageSize: 100 }
    );
    expect(String(fetch.mock.calls[1][0])).toContain(
      '/requests/100/stages/400/flows?'
    );
    expect(runtimePage([]).items).toHaveLength(0);
  });
  it('rejects responses that exceed a bounded page instead of rendering all expanded items', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(
          JSON.stringify({
            success: true,
            data: {
              items: Array.from({ length: 101 }, () => runtimeNode),
              total: '101',
              pageNo: 1,
              pageSize: 100,
              totalPages: '2',
              hasNext: true
            }
          })
        )
      )
    );
    await expect(
      listFileParseFlowNodes(target, '20', { pageNo: 1, pageSize: 100 })
    ).rejects.toThrow();
  });
  it('does not infer a body from summaries and requests the explicit protected output resource', async () => {
    const fetch = vi
      .fn()
      .mockResolvedValue(
        new Response(
          '{"success":true,"data":{"contentType":"application/json","value":9007199254740993,"digest":"a"}}'
        )
      );
    vi.stubGlobal('fetch', fetch);
    expect((await getFileParseFlowOutput(target, '20', '30')).valueSource).toBe(
      '9007199254740993'
    );
    expect(String(fetch.mock.calls[0][0])).toContain(
      '/flows/20/nodes/30/output'
    );
  });
});
