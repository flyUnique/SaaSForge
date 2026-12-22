import { cleanup, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenRunCaseResult } from './GoldenRunCaseResult';

afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

it('does not read results or render diagnostics for an ERROR with only technical staging bytes', async () => {
  const fetcher = vi.fn();
  const diagnostics = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRunCaseResult runId="7" runCaseId="8" hasBaseline={false}
    state="ERROR" resultAvailable={false} errorCode="DEBUG_FLOW_EXECUTION_FAILED" renderDiagnostics={diagnostics} />);
  expect(await screen.findByText('本执行项未生成评估结果：DEBUG_FLOW_EXECUTION_FAILED')).toBeVisible();
  expect(fetcher).not.toHaveBeenCalled();
  expect(diagnostics).not.toHaveBeenCalled();
});

it.each(['PENDING', 'RUNNING', 'WAITING_NODES', 'WAITING_RESOURCE', 'CANCELLED'] as const)(
  'does not read unpublished %s results from the details modal', async state => {
    const fetcher = vi.fn();
    vi.stubGlobal('fetch', fetcher);
    renderWithDesign(<GoldenRunCaseResult runId="7" runCaseId="8" hasBaseline={false}
      state={state} resultAvailable={false} errorCode={null} />);
    expect(await screen.findByText(state === 'CANCELLED' ? '本执行项已取消，未生成评估结果。' : '本执行项正在处理，完成后会自动显示评估结果。')).toBeVisible();
    expect(fetcher).not.toHaveBeenCalled();
  }
);
