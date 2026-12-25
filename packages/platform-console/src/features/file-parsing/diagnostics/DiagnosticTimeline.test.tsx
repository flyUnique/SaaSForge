import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { DiagnosticTimeline } from './DiagnosticTimeline';
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
const event = { kind: 'ROOT', id: '11', code: 'root-real', state: 'FAILED', attempt: 9, classification: 'HARD_ERROR', errorCode: 'FIELD_MISSING', at: null, nextRunAt: null, relatedId: null, inputDigest: null, strategyCode: null, nativeFileId: null };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it.each([{ kind: 'PRODUCTION' as const, requestId: '3' }, { kind: 'DEBUG' as const, runId: '7', runCaseId: '8' }])('keeps an equivalent cloned $kind timeline target on its current read', async target => {
  let finish!: (response: Response) => void;
  let signal: AbortSignal | undefined;
  const fetch = vi.fn((_url: string, options: RequestInit) => { signal = options.signal as AbortSignal; return new Promise<Response>(resolve => { finish = resolve; }); });
  vi.stubGlobal('fetch', fetch);
  const rendered = renderWithDesign(<DiagnosticTimeline target={target} />);
  rendered.rerender(<DiagnosticTimeline target={{ ...target }} />);
  expect(fetch).toHaveBeenCalledOnce();
  expect(signal?.aborted).toBe(false);
  await act(async () => finish(wire({ entries: [event], offset: 0, limit: 100, hasMore: false, truncated: false })));
  expect(await screen.findByText('ROOT · root-real · FAILED')).toBeVisible();
});
it.each(['runId', 'runCaseId'] as const)('aborts and ignores an old forbidden timeline after %s changes', async field => {
  let finish!: (response: Response) => void;
  let oldSignal: AbortSignal | undefined;
  const forbidden = vi.fn();
  const fetch = vi.fn((_url: string, options: RequestInit) => {
    if (fetch.mock.calls.length === 1) { oldSignal = options.signal as AbortSignal; return new Promise<Response>(resolve => { finish = resolve; }); }
    return Promise.resolve(wire({ entries: [event], offset: 0, limit: 100, hasMore: false, truncated: false }));
  });
  vi.stubGlobal('fetch', fetch);
  const target = { kind: 'DEBUG' as const, runId: '7', runCaseId: '8' };
  const rendered = renderWithDesign(<DiagnosticTimeline target={target} onForbidden={forbidden} />);
  rendered.rerender(<DiagnosticTimeline target={{ ...target, [field]: '9' }} onForbidden={forbidden} />);
  await screen.findByText('ROOT · root-real · FAILED');
  expect(oldSignal?.aborted).toBe(true);
  await act(async () => finish(new Response('{"success":false,"message":"stale forbidden"}', { status: 403 })));
  expect(forbidden).not.toHaveBeenCalled();
  expect(screen.getByText('ROOT · root-real · FAILED')).toBeVisible();
  expect(fetch).toHaveBeenCalledTimes(2);
});
it('shows actual ROOT and immutable old failure attempt, keeps RAW receipt separate and advances history cursor', async () => {
  const urls: string[] = [];
  const fact = { id: '61', tenantId: '1', sourceAppId: '2', requestId: '3', unitId: '11', rootUnitCode: 'root-real', generation: '1', attempt: 2, planDigest: 'a'.repeat(64), stageReceiptId: '401', rawStageReceiptId: '399', sourceArtifactId: '10', rawArtifactId: '20', evidenceArtifactId: '30', sourceDigest: 'b'.repeat(64), rawDigest: 'c'.repeat(64), evidenceDigest: 'd'.repeat(64), failedAt: '2026-10-28T00:00:00Z', errorCode: 'FIELD_MISSING', retryable: false, failureKind: 'STANDARD', executionReference: 'file-parse-unit:11:1:2' };
  vi.stubGlobal('fetch', vi.fn((url: string) => { urls.push(url); return Promise.resolve(wire(url.includes('failed-diagnostics') ? { entries: url.includes('afterId=61') ? [] : [fact], nextAfterId: url.includes('afterId=61') ? null : '61', hasMore: !url.includes('afterId=61') } : { entries: [event], offset: 0, limit: 100, hasMore: false, truncated: false })); }));
  renderWithDesign(<DiagnosticTimeline target={{ kind: 'PRODUCTION', requestId: '3' }} />);
  const opener = await screen.findByRole('button', { name: '查看 root-real 失败历史' });
  opener.focus();
  fireEvent.click(opener);
  expect(await screen.findByText(/捕获 generation 1 · attempt 2/)).toBeVisible();
  expect(screen.getByText(/EVIDENCE receipt 401 · RAW receipt 399/)).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '下一页失败历史' }));
  await waitFor(() => expect(urls.some(url => url.includes('afterId=61'))).toBe(true));
  expect(urls.some(url => url.includes('rootCode=root-real'))).toBe(true);
  const close = screen.getByRole('button', { name: '关闭失败历史' });
  close.focus();
  fireEvent.click(close);
  await waitFor(() => expect(opener).toHaveFocus());
});
it('preserves REUSED_FROM, OCR UNKNOWN and native File identity without interpreting job completion', async () => {
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire({ entries: [{ ...event, kind: 'REUSED_FROM', state: 'REUSED', relatedId: '77' }, { ...event, kind: 'OCR_CALL', state: 'UNKNOWN', relatedId: '88' }, { ...event, kind: 'TECHNICAL_FILE', id: '88', nativeFileId: '999', state: 'SUCCEEDED' }], offset: 0, limit: 100, hasMore: false, truncated: false }))));
  renderWithDesign(<DiagnosticTimeline target={{ kind: 'DEBUG', runId: '7', runCaseId: '8' }} />);
  expect(await screen.findByText(/REUSED_FROM/)).toBeVisible(); expect(screen.getByText('OCR_CALL · root-real · UNKNOWN')).toBeVisible();
  expect(screen.getByText('关联 无 · 策略 无 · 原生 File 999')).toBeVisible();
});
