import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/fileParsingToolFlowApi';
import { ApiError } from '../../../shared/api/httpClient';
import { FileParseFlowNodeDetails } from './FileParseFlowNodeDetails';
import {
  runtimeNode,
  runtimeNow,
  runtimePage
} from './fileParseFlowRuntimeFixtures';
vi.mock('../../../shared/api/fileParsingToolFlowApi', () => ({
  listFileParseFlowItems: vi.fn(),
  listFileParseFlowAttempts: vi.fn(),
  listFileParseFlowDecisions: vi.fn(),
  listFileParseFlowDependencies: vi.fn(),
  getFileParseFlowOutput: vi.fn(),
  getFileParseFlowDecisionEvidence: vi.fn()
}));
const target = {
  kind: 'DEBUG' as const,
  runId: '7',
  runCaseId: '8',
  side: 'CANDIDATE' as const
};
beforeEach(() => {
  vi.resetAllMocks();
  for (const call of [
    api.listFileParseFlowItems,
    api.listFileParseFlowAttempts,
    api.listFileParseFlowDecisions,
    api.listFileParseFlowDependencies
  ])
    vi.mocked(call).mockResolvedValue(runtimePage([]));
});
describe('read-only node facts and explicit bodies', () => {
  it('shows an original UNKNOWN native call and has no per-node retry or force-success action', async () => {
    vi.mocked(api.listFileParseFlowAttempts).mockResolvedValue(
      runtimePage([
        {
          attemptId: '41',
          nodeId: '30',
          attemptNo: 1,
          outcome: 'UNKNOWN',
          jobId: '91',
          jobAttempt: 2,
          ownerGeneration: '3',
          flowGeneration: '2',
          executionWindowNo: 1,
          stageReceiptId: null,
          nativeReference: {
            kind: 'OCR_RECOGNITION',
            id: '51',
            use: 'REUSE',
            slot: 'recognition',
            targetBindingDigest: 'a'
          },
          inputDigest: 'a',
          toolDigest: 'a',
          outputDigest: null,
          errorType: 'UNKNOWN',
          errorCode: 'UNCONFIRMED',
          reusedFromAttemptId: '40',
          deadline: runtimeNow,
          startedAt: runtimeNow,
          completedAt: runtimeNow
        }
      ])
    );
    renderWithDesign(
      <FileParseFlowNodeDetails
        target={target}
        flowId="20"
        node={{ ...runtimeNode, kind: 'TOOL', state: 'BLOCKED_UNKNOWN' }}
        onExpandItem={vi.fn()}
      />
    );
    expect(
      await screen.findByText(/原生调用 OCR_RECOGNITION 51/)
    ).toBeVisible();
    expect(screen.getByText(/原始尝试 40/)).toBeVisible();
    expect(screen.getByRole('button', { name: '读取节点正文' })).toBeDisabled();
    expect(api.getFileParseFlowOutput).not.toHaveBeenCalled();
    expect(
      screen.queryByRole('button', { name: /重试节点|强制成功|跳过节点/ })
    ).not.toBeInTheDocument();
  });
  it('loads EVAL evidence only on demand, supports read retry, and closes without late data', async () => {
    vi.mocked(api.listFileParseFlowDecisions).mockResolvedValue(
      runtimePage([
        {
          decisionId: '51',
          nodeId: '30',
          attemptId: null,
          flowGeneration: '1',
          type: 'EXPRESSION_EVAL',
          selectedCode: null,
          inputDigest: 'a',
          ruleDigest: 'b',
          evidenceDigest: 'c',
          originalAttemptId: null,
          reuseSourceDecisionId: null,
          occurredAt: runtimeNow
        }
      ])
    );
    vi.mocked(api.getFileParseFlowDecisionEvidence)
      .mockRejectedValueOnce(
        new ApiError('permission', 'source forbidden', 403, 'FORBIDDEN')
      )
      .mockResolvedValue({
        contentType: 'application/json',
        valueSource: '{"inputs":{"big":9007199254740993},"result":true}',
        digest: 'c'
      });
    const forbidden = vi.fn();
    renderWithDesign(
      <FileParseFlowNodeDetails
        target={target}
        flowId="20"
        node={runtimeNode}
        onForbidden={forbidden}
        onExpandItem={vi.fn()}
      />
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '读取决策依据 51' })
    );
    expect(await screen.findByText(/source forbidden/)).toBeVisible();
    expect(forbidden).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: '重试读取' }));
    expect(await screen.findByText(/9007199254740993/)).toBeVisible();
    expect(api.getFileParseFlowDecisionEvidence).toHaveBeenCalledTimes(2);
    fireEvent.click(screen.getByRole('button', { name: '关闭正文' }));
    await waitFor(() =>
      expect(screen.queryByText(/9007199254740993/)).not.toBeInTheDocument()
    );
    await act(async () => {});
  });
});
