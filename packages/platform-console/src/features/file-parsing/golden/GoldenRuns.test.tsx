import { useState } from 'react';
import {
  act,
  cleanup,
  fireEvent,
  screen,
  waitFor,
  within
} from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenRuns } from './GoldenRuns';
const hash = 'a'.repeat(64);
const run = {
  runId: '7',
  asyncJobId: '17',
  mode: 'RULE_REPLAY',
  state: 'COMPLETED',
  frozenDigest: hash,
  resumeFromRunId: '3',
  reuseDepth: 1,
  caseCount: 1,
  passCount: 0,
  failCount: 1,
  errorCount: 0,
  cancelledCount: 0,
  outputBytes: '100',
  createdAt: 'now',
  deadline: 'later',
  completedAt: 'done',
  selections: [
    {
      caseOrder: 0,
      revisionId: '5',
      sourceRequestId: '11',
      targets: [
        {
          side: 'CANDIDATE',
          kind: 'PUBLISHED',
          profileId: '4',
          versionId: '51',
          rowVersion: '1',
          contentHash: hash,
          planDigest: hash
        }
      ]
    }
  ]
};
const wire = (data: unknown) =>
  new Response(JSON.stringify({ success: true, data }));
const unexpectedRead = (url: string): never => { throw new Error(`Unexpected read: ${url}`); };
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
it('opens an ERROR detail with staged bytes without requesting absent evaluation files', async () => {
  const diagnostics = vi.fn(() => null);
  const fetcher = vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/runs/7/snapshot')
    ? { run: { ...run, passCount: 0, failCount: 0, errorCount: 1 }, cases: [{ runCaseId: '8', revisionId: '5', caseOrder: 0, state: 'ERROR', attempt: 1,
      nextRunAt: null, reusedFromRunCaseId: null, outputBytes: '1282', resultAvailable: false,
      errorCode: 'DEBUG_FLOW_EXECUTION_FAILED' }] }
    : url.includes('/runs?') ? [{ ...run, passCount: 0, failCount: 0, errorCount: 1 }]
      : unexpectedRead(url))));
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRuns runId="7" onSelectRun={() => undefined} canExecute renderDiagnostics={diagnostics} />);
  fireEvent.click(await screen.findByRole('button', { name: '查看执行项 8' }));
  await waitFor(() => expect(screen.getByText('本执行项未生成评估结果：DEBUG_FLOW_EXECUTION_FAILED')).toBeVisible());
  expect(fetcher.mock.calls.every(([url]) => !url.includes('/output') && !url.includes('/diff') && !url.includes('/diagnostics'))).toBe(true);
  expect(diagnostics).not.toHaveBeenCalled();
});
it('shows reused FAIL and three independent exact-number comparisons, then resumes with one stable new key', async () => {
  const writes: string[] = [];
  const diagnostics = vi.fn(() => null);
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      if (init.method === 'POST') {
        writes.push(String(init.body));
        return Promise.resolve(
          new Response('{"success":false,"message":"lost"}', { status: 503 })
        );
      }
      if (url.endsWith('/diff'))
        return Promise.resolve(
          new Response(
            '{"success":true,"data":{"candidateGolden":{"status":"FAIL","truncated":true,"errorCode":null,"differences":[{"path":"/n","reason":"DECIMAL","expected":9007199254740993.01,"actual":9007199254740993.02}]},"baselineGolden":{"status":"PASS","truncated":false,"errorCode":null,"differences":[]},"baselineCandidate":{"status":"ERROR","truncated":false,"errorCode":"UNKNOWN","differences":[]}}}'
          )
        );
      if (url.endsWith('/output'))
        return Promise.resolve(
          new Response(
            '{"success":false,"code":"RESULT_UNAVAILABLE","message":"result unavailable"}',
            { status: 409 }
          )
        );
      return Promise.resolve(
        wire(
          url.endsWith('/runs/7/snapshot')
            ? { run, cases: [
                {
                  runCaseId: '8',
                  revisionId: '5',
                  caseOrder: 0,
                  state: 'FAIL',
                  attempt: 0,
                  nextRunAt: null,
                  reusedFromRunCaseId: '2', resultAvailable: true,
                  outputBytes: '100',
                  errorCode: null
                }
              ] }
            : url.includes('/runs?')
              ? [run]
              : unexpectedRead(url)
        )
      );
    })
  );
  renderWithDesign(
    <GoldenRuns
      runId="7"
      onSelectRun={() => undefined}
      canExecute
      renderDiagnostics={diagnostics}
    />
  );
  fireEvent.click(await screen.findByRole('button', { name: '查看执行项 8' }));
  await waitFor(() =>
    expect(screen.getByText('9007199254740993.01')).toBeVisible()
  );
  expect(screen.getByText('9007199254740993.02')).toBeVisible();
  expect(screen.getByText(/复用自 2/)).toBeVisible();
  expect(screen.getByText('候选与期望')).toBeVisible();
  expect(screen.getByText('基线与期望')).toBeVisible();
  expect(screen.getByText('基线与候选')).toBeVisible();
  await screen.findByText(/result unavailable/);
  expect(diagnostics).toHaveBeenLastCalledWith(
    { runId: '7', runCaseId: '8', side: 'CANDIDATE' },
    { onForbidden: undefined }
  );
  fireEvent.click(screen.getByRole('button', { name: '关闭结果' }));
  fireEvent.click(screen.getByRole('button', { name: '按原配置续跑' }));
  await waitFor(() => expect(writes).toHaveLength(1));
  await screen.findByText(/lost/);
  fireEvent.click(screen.getByRole('button', { name: '重试续跑提交' }));
  await waitFor(() => expect(writes).toHaveLength(2));
  expect(writes[0]).toBe(writes[1]);
});

it.each(['success', 'failure'])(
  'ignores late output %s after changing result side',
  async (late) => {
    const onForbidden = vi.fn();
    let resolveOld: (response: Response) => void = () => undefined;
    let outputReads = 0;
    const outcome = {
      completeness: 'PARTIAL_DEBUG',
      candidates: [],
      issues: [],
      transformations: [],
      diagnostics: [],
      decisions: [],
      counts: { pageCount: 1, candidateCount: 0 }
    };
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) => {
        if (url.endsWith('/output')) {
          if (++outputReads === 1)
            return new Promise((resolve) => {
              resolveOld = resolve;
            });
          return Promise.resolve(
            wire({
              candidate: outcome,
              candidateValue: 'fresh-candidate',
              baseline: outcome,
              baselineValue: 'fresh-baseline'
            })
          );
        }
        if (url.endsWith('/diff'))
          return Promise.resolve(
            wire({
              candidateGolden: {
                status: 'PASS',
                truncated: false,
                errorCode: null,
                differences: []
              }
            })
          );
        const bothSides = {
          ...run,
          selections: [
            {
              ...run.selections[0],
              targets: [
                ...run.selections[0].targets,
                { ...run.selections[0].targets[0], side: 'BASELINE' }
              ]
            }
          ]
        };
        return Promise.resolve(
          wire(
            url.endsWith('/runs/7/snapshot')
              ? { run: bothSides, cases: [
                  {
                    runCaseId: '8',
                    revisionId: '5',
                    caseOrder: 0,
                    state: 'PASS',
                    attempt: 1,
                    nextRunAt: null,
                    reusedFromRunCaseId: null, resultAvailable: true,
                    outputBytes: '100',
                    errorCode: null
                  }
                ] }
              : url.includes('/runs?')
                ? [bothSides]
                : unexpectedRead(url)
          )
        );
      })
    );
    renderWithDesign(
      <GoldenRuns
        runId="7"
        onSelectRun={() => undefined}
        canExecute={false}
        onForbidden={onForbidden}
      />
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '查看执行项 8' })
    );
    await waitFor(() => expect(outputReads).toBe(1));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: '结果侧' }));
    fireEvent.click(await screen.findByText('基线'));
    await waitFor(() => expect(screen.getByText('"fresh-baseline"')).toBeVisible());
    await act(async () =>
      resolveOld(
        late === 'failure'
          ? new Response('{"success":false,"message":"old forbidden"}', {
              status: 403
            })
          : wire({ candidate: outcome, candidateValue: 'old-private' })
      )
    );
    expect(screen.queryByText('"old-private"')).not.toBeInTheDocument();
    expect(screen.queryByText(/old forbidden/)).not.toBeInTheDocument();
    expect(screen.getByText('"fresh-baseline"')).toBeVisible();
    expect(onForbidden).not.toHaveBeenCalled();
    expect(
      screen.queryByRole('button', { name: '按原配置续跑' })
    ).not.toBeInTheDocument();
  }
);

it('cancels through the actual endpoint and refreshes terminal cases without reopening the active run', async () => {
  let cancelled = false;
  const writes: string[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      if (init.method === 'POST') {
        writes.push(url);
        cancelled = true;
        return Promise.resolve(wire({ ...run, state: 'CANCELLED' }));
      }
      const current = { ...run, state: cancelled ? 'CANCELLED' : 'RUNNING' };
      return Promise.resolve(
        wire(
          url.endsWith('/runs/7/snapshot')
            ? { run: current, cases: [
                {
                  runCaseId: '8',
                  revisionId: '5',
                  caseOrder: 0,
                  state: cancelled ? 'CANCELLED' : 'RUNNING',
                  attempt: 1,
                  nextRunAt: null,
                  reusedFromRunCaseId: null, resultAvailable: true,
                  outputBytes: '0',
                  errorCode: null
                }
              ] }
            : url.includes('/runs?')
              ? [current]
              : unexpectedRead(url)
        )
      );
    })
  );
  renderWithDesign(
    <GoldenRuns runId="7" onSelectRun={() => undefined} canExecute />
  );
  fireEvent.click(await screen.findByRole('button', { name: '取消运行' }));
  fireEvent.click(
    within(await screen.findByRole('tooltip')).getByRole('button', {
      name: '确认取消'
    })
  );
  await waitFor(() =>
    expect(
      within(screen.getByRole('region', { name: '运行执行项' })).getByText(
        '已取消'
      )
    ).toBeVisible()
  );
  expect(writes).toEqual(['/api/v1/file-parsing/debug/runs/7/cancel']);
  expect(
    screen.queryByRole('button', { name: '取消运行' })
  ).not.toBeInTheDocument();
});

it('uses platform tables and preserves a failed resume key across closing and reopening details', async () => {
  const writes: string[] = [];
  const select = vi.fn();
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      if (init.method === 'POST') {
        writes.push(String(init.body));
        return Promise.resolve(
          new Response('{"success":false,"message":"resume lost"}', {
            status: 503
          })
        );
      }
      return Promise.resolve(
        wire(url.endsWith('/runs/7/snapshot') ? { run, cases: [] } : url.includes('/runs?') ? [run] : unexpectedRead(url))
      );
    })
  );
  const view = renderWithDesign(
    <GoldenRuns runId="7" onSelectRun={select} canExecute />
  );
  expect(
    await screen.findByRole('columnheader', { name: '运行编号' })
  ).toBeVisible();
  expect(
    await screen.findByRole('columnheader', { name: '执行项编号' })
  ).toBeVisible();
  fireEvent.click(await screen.findByRole('button', { name: '按原配置续跑' }));
  await screen.findByText(/resume lost/);
  fireEvent.click(screen.getByRole('button', { name: '关闭运行详情' }));
  expect(select).toHaveBeenLastCalledWith(undefined);
  view.rerender(<GoldenRuns onSelectRun={select} canExecute />);
  await waitFor(() =>
    expect(
      screen.queryByRole('dialog', { name: '运行详情 · 7' })
    ).not.toBeInTheDocument()
  );
  view.rerender(<GoldenRuns runId="7" onSelectRun={select} canExecute />);
  fireEvent.click(await screen.findByRole('button', { name: '重试续跑提交' }));
  await waitFor(() => expect(writes).toHaveLength(2));
  expect(writes[0]).toBe(writes[1]);
});
it('keeps next offset available for an empty authorized run page', async () => {
  const fetcher = vi.fn<[string], Promise<Response>>(() =>
    Promise.resolve(wire([]))
  );
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRuns onSelectRun={vi.fn()} canExecute={false} />);
  await screen.findByText('本页没有可见运行');
  fireEvent.click(screen.getByRole('button', { name: '下一页运行' }));
  await waitFor(() =>
    expect(
      fetcher.mock.calls.some((call) => String(call[0]).includes('offset=20'))
    ).toBe(true)
  );
});

it('returns keyboard focus to the run row after closing its retained detail', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      Promise.resolve(
        wire(url.endsWith('/runs/7/snapshot') ? { run, cases: [] } : url.includes('/runs?') ? [run] : unexpectedRead(url))
      )
    )
  );
  function Harness() {
    const [id, setId] = useState<string>();
    return <GoldenRuns runId={id} onSelectRun={setId} canExecute={false} />;
  }
  renderWithDesign(<Harness />);
  const opener = await screen.findByRole('button', { name: '查看运行 7' });
  opener.focus();
  fireEvent.click(opener);
  fireEvent.click(await screen.findByRole('button', { name: '关闭运行详情' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('dialog', { name: '运行详情 · 7' })
    ).not.toBeInTheDocument()
  );
  await waitFor(() => expect(opener).toHaveFocus());
});

it('blocks result navigation during an uncertain resume and only selects its confirmed next run', async () => {
  let finish!: (response: Response) => void;
  const select = vi.fn();
  const openResult = vi.fn();
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string, init: RequestInit) => {
      if (init.method === 'POST')
        return new Promise<Response>((resolve) => {
          finish = resolve;
        });
      return Promise.resolve(
        wire(
          url.endsWith('/runs/7/snapshot')
            ? { run, cases: [
                {
                  runCaseId: '8',
                  revisionId: '5',
                  caseOrder: 0,
                  state: 'FAIL',
                  attempt: 1,
                  nextRunAt: null,
                  reusedFromRunCaseId: null, resultAvailable: true,
                  outputBytes: '100',
                  errorCode: null
                }
              ] }
            : url.includes('/runs?')
              ? [run]
              : unexpectedRead(url)
        )
      );
    })
  );
  renderWithDesign(
    <GoldenRuns
      runId="7"
      onSelectRun={select}
      canExecute
      onOpenResult={openResult}
    />
  );
  fireEvent.click(await screen.findByRole('button', { name: '按原配置续跑' }));
  await waitFor(() => expect(finish).toBeTypeOf('function'));
  expect(screen.getByRole('button', { name: '关闭运行详情' })).toBeDisabled();
  const result = screen.getByRole('button', { name: '查看执行项 8' });
  expect(result).toBeDisabled();
  fireEvent.click(result);
  expect(openResult).not.toHaveBeenCalled();
  expect(select).not.toHaveBeenCalled();
  await act(async () => {
    finish(wire({ ...run, runId: '9' }));
  });
  await waitFor(() => expect(select).toHaveBeenCalledTimes(1));
  expect(select).toHaveBeenLastCalledWith('9');
  expect(openResult).not.toHaveBeenCalled();
});
