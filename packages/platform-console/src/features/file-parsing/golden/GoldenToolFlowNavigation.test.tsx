import { afterEach, expect, it, vi } from 'vitest';
import { fireEvent, screen } from '@testing-library/react';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenResultWorkspace } from './GoldenResultWorkspace';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
import type { FileParseFlowItemView } from '../../../shared/api/fileParsingToolFlowApi';
const reportLookup = vi.hoisted(() => vi.fn());
vi.mock('../tool-flow/FileParseFlowRuntime', () => ({
  FileParseFlowRuntime: ({
    onLocateField,
    onLocateSource
  }: {
    onLocateField: (pointer: string) => string | undefined;
    onLocateSource: (item: FileParseFlowItemView) => void;
  }) => (
    <>
      <button onClick={() => onLocateField('/fields/amount')}>
        Flow 定位字段
      </button>
      <button onClick={() => reportLookup(onLocateField('/missing'))}>
        Flow 定位不存在字段
      </button>
      <button
        onClick={() =>
          onLocateSource({
            itemId: '40',
            foreachNodeId: '30',
            stableOrder: 0,
            sourceKind: 'DEBUG_TECHNICAL_FILE',
            sourceId: '800',
            sourceDigest: 'b',
            collectionDigest: 'c',
            frozenAt: 'now'
          })
        }
      >
        Flow 定位派生来源
      </button>
    </>
  )
}));
afterEach(() => {
  vi.unstubAllGlobals();
});
it('links Flow fields and derived source IDs through existing verified diagnostics without treating stable order as a page index', async () => {
  const entry = { ...fixtureEntry(), layer: 'VALUE', state: 'SUCCEEDED' };
  const candidate = {
    rootCode: 'root',
    sourceGroupId: null,
    sourceRefs: ['artifact:20'],
    value: { fields: { amount: '12.34' } },
    evidence: []
  };
  const output = {
    candidateValue: candidate.value,
    candidate: {
      completeness: 'PARTIAL_DEBUG',
      candidates: [candidate],
      issues: [],
      transformations: [],
      diagnostics: [],
      decisions: [],
      counts: { pageCount: 1, candidateCount: 1 }
    }
  };
  const diagnostic = {
    version: 2,
    schema: 'layout-diagnostics-v2',
    entries: [entry],
    offset: 0,
    limit: 100,
    hasMore: false,
    truncated: false,
    truncatedRules: [],
    contexts: []
  };
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      Promise.resolve(
        url.endsWith('/content')
          ? new Response('unavailable', { status: 503 })
          : new Response(
              JSON.stringify({
                success: true,
                data: url.endsWith('/output')
                  ? output
                  : url.endsWith('/diff')
                    ? {}
                    : diagnostic
              })
            )
      )
    )
  );
  renderWithDesign(
    <GoldenResultWorkspace
      selection={{ runId: '7', runCaseId: '8', side: 'CANDIDATE' }}
    />
  );
  await screen.findByRole('button', { name: '选择字段 /fields/amount' });
  fireEvent.click(screen.getByRole('tab', { name: '执行诊断' }));
  fireEvent.click(await screen.findByRole('button', { name: 'Flow 定位字段' }));
  expect(
    screen.getByRole('button', { name: '选择字段 /fields/amount' })
  ).toHaveClass('is-selected');
  fireEvent.click(screen.getByRole('button', { name: 'Flow 定位不存在字段' }));
  expect(reportLookup).toHaveBeenCalledWith('当前结果不存在此字段路径，未更改字段或来源选择。');
  expect(screen.getByRole('button', { name: '选择字段 /fields/amount' })).toHaveAttribute('aria-pressed', 'true');
  fireEvent.click(screen.getByRole('button', { name: 'Flow 定位派生来源' }));
  expect(screen.getByRole('tab', { name: '原文联动' })).toHaveAttribute(
    'aria-selected',
    'true'
  );
  expect(screen.getByRole('region', { name: '原文与差异' })).toHaveAttribute(
    'data-active',
    'true'
  );
  expect(screen.getAllByText(/原页 2|原页索引 1/).length).toBeGreaterThan(0);
});
