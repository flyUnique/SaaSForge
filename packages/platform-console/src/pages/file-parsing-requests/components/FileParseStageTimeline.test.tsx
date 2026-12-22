import { fireEvent, screen, within } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { FileParseStageTimeline } from './FileParseStageTimeline';
import type { FileParseStageTimelineItem } from '../../../entities/file-parsing/types';
vi.mock(
  '../../../features/file-parsing/tool-flow/FileParseFlowRuntime',
  () => ({
    FileParseFlowRuntime: ({ target }: { target: unknown }) => (
      <span data-testid="production-flow-target">{JSON.stringify(target)}</span>
    )
  })
);
vi.mock(
  '../../../features/file-parsing/tool-flow/FileParseProjectionRuntime',
  () => ({
    FileParseProjectionRuntime: ({ target }: { target: unknown }) => (
      <span data-testid="production-projection-target">
        {JSON.stringify(target)}
      </span>
    )
  })
);
const receipt: FileParseStageTimelineItem = {
  receiptId: '400',
  stageCode: 'EXTRACT',
  stageOrder: 6,
  processorCode: 'flow.extract',
  processorVersion: '1',
  stageAttempt: 1,
  jobAttempt: 1,
  executionTarget: 'IN_PROCESS',
  invocationCode: 'stage',
  status: 'SUCCEEDED',
  retryable: false,
  createdAt: 'now',
  safeMetrics: {},
  durationMs: 1
};
it('opens the exact production request/receipt graph only when the real Flow receipt is expanded', () => {
  renderWithDesign(
    <FileParseStageTimeline requestId="100" items={[receipt]} />
  );
  expect(
    screen.queryByTestId('production-flow-target')
  ).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /回执诊断/ }));
  expect(screen.getByTestId('production-flow-target')).toHaveTextContent(
    '"requestId":"100","receiptId":"400"'
  );
});
it('queries actual Flow records even for a Processor whose name is only a similar prefix', () => {
  renderWithDesign(
    <FileParseStageTimeline
      requestId="100"
      items={[{ ...receipt, processorCode: 'flow.extract-extension' }]}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: /回执诊断/ }));
  expect(screen.getByTestId('production-flow-target')).toHaveTextContent(
    '"receiptId":"400"'
  );
});

it('opens actual grouped flows under the original ordinary transformation receipt', () => {
  renderWithDesign(
    <FileParseStageTimeline
      requestId="100"
      items={[
        { ...receipt, stageCode: 'CLEAN', processorCode: 'builtin.clean' }
      ]}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: /回执诊断/ }));

  expect(screen.getByTestId('production-flow-target')).toHaveTextContent(
    '"requestId":"100","receiptId":"400"'
  );
});
it('reads pure quality projections from the actual ordinary BUSINESS_MATCH receipt', () => {
  renderWithDesign(
    <FileParseStageTimeline
      requestId="100"
      items={[
        {
          ...receipt,
          stageCode: 'BUSINESS_MATCH',
          processorCode: 'business-handler.match'
        }
      ]}
    />
  );
  expect(
    screen.queryByTestId('production-projection-target')
  ).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /回执诊断/ }));
  expect(screen.getByTestId('production-projection-target')).toHaveTextContent(
    '"requestId":"100","receiptId":"400"'
  );
  expect(screen.getByTestId('production-flow-target')).toHaveTextContent(
    '"receiptId":"400"'
  );
});

it('discovers UNIT flows under a routed EXTRACT receipt', () => {
  renderWithDesign(
    <FileParseStageTimeline
      requestId="101"
      items={[{ ...receipt, processorCode: 'document.routed-extract' }]}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: /回执诊断/ }));
  expect(screen.getByTestId('production-flow-target')).toHaveTextContent(
    '"requestId":"101","receiptId":"400"'
  );
});

it.each([
  ['2026-12-13T02:00:00.123456789Z', '2026-12-13T02:00:00.123456788Z', '400', '401'],
  ['2026-12-13T10:00:00+08:00', '2026-12-13T02:00:00Z', '9007199254740993', '9007199254740992'],
  ['2026-12-13 10:00:01', '2026-12-13 10:00:00', '400', '401']
])('offers retry only for the latest failed receipt across stages (%s, %s)', (newer, older, latestId, priorId) => {
  const retry = vi.fn();
  const failed = { ...receipt, status: 'FAILED' as const, retryable: true };
  renderWithDesign(<FileParseStageTimeline requestId="100" canRetry onRetryStage={retry} items={[
    { ...failed, createdAt: '2026-12-12T01:00:00Z', receiptId: '399' },
    { ...failed, stageAttempt: 2, createdAt: newer, receiptId: latestId },
    { ...failed, stageCode: 'CLEAN', stageOrder: 7, createdAt: older, receiptId: priorId }
  ]} />);
  expect(screen.getAllByRole('button', { name: '重试阶段', hidden: true })).toHaveLength(1);
  fireEvent.click(within(screen.getByRole('navigation', { name: '解析阶段' })).getByRole('button', { name: /抽取/ }));
  fireEvent.click(screen.getByRole('button', { name: '重试阶段' }));
  expect(retry).toHaveBeenCalledTimes(1);
  expect(retry).toHaveBeenCalledWith('EXTRACT');
});

it('hides all historical stage retries when the latest stage is no longer retryable', () => {
  renderWithDesign(<FileParseStageTimeline requestId="100" canRetry onRetryStage={vi.fn()} items={[
    { ...receipt, status: 'FAILED', retryable: true, createdAt: '2026-12-13T02:00:00Z' },
    { ...receipt, receiptId: '401', stageAttempt: 2, createdAt: '2026-12-13T02:00:01Z' }
  ]} />);
  expect(screen.queryByRole('button', { name: '重试阶段', hidden: true })).not.toBeInTheDocument();
});

it('summarizes the latest attempt and preserves exact receipt diagnostics when switching stages', () => {
  const failed: FileParseStageTimelineItem = {
    ...receipt,
    receiptId: '401',
    stageAttempt: 2,
    jobAttempt: 2,
    durationMs: 2000,
    status: 'FAILED',
    processorCode: 'provider.extract',
    errorCode: 'PROVIDER_ERROR',
    safeMetrics: { pageCount: 2 }
  };
  renderWithDesign(<FileParseStageTimeline requestId="100" items={[
    receipt,
    failed,
    { ...receipt, receiptId: '402', stageCode: 'CLEAN', stageOrder: 7 }
  ]} />);

  const navigation = within(screen.getByRole('navigation', { name: '解析阶段' }));
  expect(navigation.getAllByRole('button')).toHaveLength(2);
  const extract = navigation.getByRole('button', { name: /抽取.*FAILED.*2 秒/ });
  fireEvent.click(extract);
  const details = within(screen.getByRole('region', { name: '抽取阶段详情' }));
  expect(details.getByText('provider.extract@1')).toBeVisible();
  expect(details.getByText('PROVIDER_ERROR')).toBeVisible();
  expect(screen.queryByTestId('production-flow-target')).not.toBeInTheDocument();

  fireEvent.click(details.getAllByRole('button', { name: /回执诊断/ })[1]!);
  const diagnostic = details.getByTestId('production-flow-target');
  expect(diagnostic).toHaveTextContent('"requestId":"100","receiptId":"401"');
  expect(details.getByText(/"pageCount": 2/)).toBeVisible();

  fireEvent.click(navigation.getByRole('button', { name: /清洗/ }));
  expect(diagnostic).not.toBeVisible();
  fireEvent.click(extract);
  expect(details.getByTestId('production-flow-target')).toBe(diagnostic);
  expect(diagnostic).toBeVisible();
});

it('keeps a permitted failed-stage retry available before opening diagnostics on a narrow viewport', () => {
  const matchMedia = window.matchMedia;
  const narrow = vi.spyOn(window, 'matchMedia').mockImplementation(query => ({
    ...matchMedia(query), matches: query === '(max-width: 767px)'
  }));
  const onRetryStage = vi.fn();
  try {
    renderWithDesign(<FileParseStageTimeline requestId="100" canRetry onRetryStage={onRetryStage} items={[
      { ...receipt, status: 'FAILED', retryable: true }
    ]} />);

    const navigation = within(screen.getByRole('navigation', { name: '解析阶段' }));
    expect(navigation.getByRole('combobox', { name: '当前解析阶段' })).toBeInTheDocument();
    expect(navigation.getByText('抽取')).toBeVisible();
    expect(screen.queryByTestId('production-flow-target')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试阶段' }));
    expect(onRetryStage).toHaveBeenCalledTimes(1);
    expect(onRetryStage).toHaveBeenCalledWith('EXTRACT');
  } finally {
    narrow.mockRestore();
  }
});
