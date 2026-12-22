import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenRevisionModal } from './GoldenRevisionModal';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

it('keeps the current revision readable while disabling retirement and explaining the archive action', async () => {
  const fetcher = vi.fn((url: string) => Promise.resolve(new Response(JSON.stringify({
    success: true,
    data: url.endsWith('/lifecycle') ? {
      revisionId: '5', caseId: '6', isRetired: false, retiredAt: null,
      caseVersion: '3', caseArchived: false, currentRevisionId: '5', isCurrent: true
    } : { documentNo: 'synthetic', amount: '256.78' }
  }))));
  vi.stubGlobal('fetch', fetcher);
  const onChanged = vi.fn();
  renderWithDesign(<GoldenRevisionModal revision={{
    revisionId: '5', caseId: '6', revisionNo: 2, previousRevisionId: '4',
    source: { sourceRequestId: '11', roots: [{ rootCode: 'actual', groupId: '13', pageArtifactIds: ['21'], replayArtifactIds: ['31'] }] },
    sourceDigest: 'a'.repeat(64), expectedDigest: 'b'.repeat(64),
    assertions: { ignoredPaths: [], decimalTolerances: {}, arrayKeys: {}, requiredPaths: [], absentPaths: [], canonicalDatePaths: [], expectedErrorCode: null, maximumDifferences: 100, expectedPageCount: null, expectedCandidateCount: null },
    actionAt: 'now'
  }} canManage canExecute onClose={vi.fn()} onChanged={onChanged} onSelectRevision={vi.fn()} />);

  await waitFor(() => expect(screen.getByText('当前版本')).toBeVisible());
  expect(screen.getByRole('button', { name: '退役版本' })).toBeDisabled();
  expect(screen.getByText('当前版本不能单独退役，请在样本详情中归档样本。')).toBeVisible();
  expect(screen.getByRole('button', { name: '加入运行选择' })).toBeEnabled();
  expect(await screen.findByText('{"documentNo":"synthetic","amount":"256.78"}')).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '退役版本' }));
  expect(screen.queryByText('确认退役此版本？')).not.toBeInTheDocument();
  expect(fetcher.mock.calls.every(([url]) => !url.endsWith('/retire') && !url.endsWith('/archive'))).toBe(true);
  expect(onChanged).not.toHaveBeenCalled();
});
