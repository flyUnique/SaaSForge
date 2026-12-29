import {
  clearAuthSession,
  setAuthSession
} from '../../../shared/api/authSessionStorage';
import { ApiError } from '../../../shared/api/httpClient';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/fileParsingToolFlowApi';
import { FileParseFlowRuntime } from './FileParseFlowRuntime';
import {
  runtimeFlow,
  runtimeItem,
  runtimeNode,
  runtimePage,
  runtimeStructure
} from './fileParseFlowRuntimeFixtures';
vi.mock('@antv/x6', () => ({
  Graph: class {
    on() {}
    dispose() {}
    fromJSON() {}
    resize() {}
  }
}));
vi.mock('../../../shared/api/fileParsingToolFlowApi', () => ({
  listFileParseFlowRuns: vi.fn(),
  getFileParseFlowStructure: vi.fn(),
  listFileParseFlowNodes: vi.fn(),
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
  vi.mocked(api.listFileParseFlowRuns).mockResolvedValue(
    runtimePage([runtimeFlow])
  );
  vi.mocked(api.getFileParseFlowStructure).mockResolvedValue(runtimeStructure);
  vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(
    runtimePage([runtimeNode])
  );
  vi.mocked(api.listFileParseFlowItems).mockResolvedValue(
    runtimePage([runtimeItem], 10000)
  );
  for (const call of [
    api.listFileParseFlowAttempts,
    api.listFileParseFlowDecisions,
    api.listFileParseFlowDependencies
  ])
    vi.mocked(call).mockResolvedValue(runtimePage([]));
});
afterEach(() => {
  clearAuthSession();
});
describe('bounded Flow runtime', () => {
  it('loads only the selected 100-item manifest page and associates reversed completions by stable order', async () => {
    const locate = vi.fn();
    renderWithDesign(
      <FileParseFlowRuntime target={target} onLocateSource={locate} />
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '打开 Flow 20' })
    );
    expect(api.listFileParseFlowItems).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '查看节点 30' }));
    await screen.findByText(/来源 ARTIFACT 501/);
    expect(api.listFileParseFlowItems).toHaveBeenCalledTimes(1);
    expect(
      vi.mocked(api.listFileParseFlowItems).mock.calls[0][3].pageSize
    ).toBeLessThanOrEqual(100);
    fireEvent.click(screen.getByRole('button', { name: '定位来源 501' }));
    expect(locate.mock.calls[0][0]).toEqual(runtimeItem);
    vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(
      runtimePage([
        {
          ...runtimeNode,
          nodeId: '32',
          parentNodeId: '30',
          nodePath: 'body/body',
          kind: 'TOOL',
          state: 'SUCCEEDED',
          itemOrder: 0
        }
      ])
    );
    fireEvent.click(
      screen.getByRole('button', { name: '查看集合项 0 的节点' })
    );
    await screen.findByRole('button', { name: '查看节点 32' });
    expect(
      vi.mocked(api.listFileParseFlowNodes).mock.calls.at(-1)?.[2]
    ).toMatchObject({ parentNodeId: '30', itemOrder: 0 });
  });
  it.each(['success', '403'])(
    'drops a late %s node body response after Case or side changes',
    async (late) => {
      let finish!: (value: {
        contentType: 'application/json';
        valueSource: string;
        digest: string;
      }) => void;
      let reject!: (cause: Error) => void;
      vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(
        runtimePage([{ ...runtimeNode, kind: 'TOOL', state: 'SUCCEEDED' }])
      );
      vi.mocked(api.getFileParseFlowOutput).mockImplementation(
        () =>
          new Promise<{
            contentType: 'application/json';
            valueSource: string;
            digest: string;
          }>((resolve, no) => {
            finish = resolve;
            reject = no;
          })
      );
      const forbidden = vi.fn();
      const view = renderWithDesign(
        <FileParseFlowRuntime target={target} onForbidden={forbidden} />
      );
      fireEvent.click(
        await screen.findByRole('button', { name: '打开 Flow 20' })
      );
      fireEvent.click(
        await screen.findByRole('button', { name: '查看节点 30' })
      );
      const read = await screen.findByRole('button', { name: '读取节点正文' });
      expect(read).toBeEnabled();
      expect(read).toBeInTheDocument();
      fireEvent.click(read);
      await screen.findByText('受保护节点正文');
      await waitFor(() =>
        expect(api.getFileParseFlowOutput).toHaveBeenCalledTimes(1)
      );
      view.rerender(
        <FileParseFlowRuntime
          target={{ ...target, side: 'BASELINE', runCaseId: '9' }}
          onForbidden={forbidden}
        />
      );
      await act(async () => {
        if (late === '403')
          reject(new ApiError('permission', 'old forbidden', 403));
        else
          finish({
            contentType: 'application/json',
            valueSource: '{"private":"old-body"}',
            digest: 'a'.repeat(64)
          });
      });
      expect(screen.queryByText(/old-body/)).not.toBeInTheDocument();
      expect(forbidden).not.toHaveBeenCalled();
    }
  );
  it('drops a protected body after the authenticated session is replaced', async () => {
    const session = {
      accessToken: 'controlled',
      accessTokenExpiresAt: '2099-01-01T00:00:00Z',
      refreshToken: 'fixture',
      refreshTokenExpiresAt: '2099-02-01T00:00:00Z',
      sessionId: '9001'
    };
    setAuthSession(session);
    let finish!: (value: {
      contentType: 'application/json';
      valueSource: string;
      digest: string;
    }) => void;
    vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(
      runtimePage([{ ...runtimeNode, kind: 'TOOL', state: 'SUCCEEDED' }])
    );
    vi.mocked(api.getFileParseFlowOutput).mockImplementation(
      () =>
        new Promise<{
          contentType: 'application/json';
          valueSource: string;
          digest: string;
        }>((resolve) => {
          finish = resolve;
        })
    );
    renderWithDesign(<FileParseFlowRuntime target={target} />);
    fireEvent.click(
      await screen.findByRole('button', { name: '打开 Flow 20' })
    );
    fireEvent.click(await screen.findByRole('button', { name: '查看节点 30' }));
    await screen.findByText('暂无 Tool 尝试；控制节点的依据见决策。');
    fireEvent.click(screen.getByRole('button', { name: '读取节点正文' }));
    await waitFor(() =>
      expect(api.getFileParseFlowOutput).toHaveBeenCalledTimes(1)
    );
    act(() => setAuthSession({ ...session, sessionId: '9002' }));
    await act(async () =>
      finish({
        contentType: 'application/json',
        valueSource: '{"secret":"old-session-body"}',
        digest: 'a'
      })
    );
    expect(screen.queryByText(/old-session-body/)).not.toBeInTheDocument();
    expect(api.getFileParseFlowOutput).toHaveBeenCalledTimes(1);
  });
  it('shows NOT_SELECTED as skipped and exposes no node write actions', async () => {
    vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(
      runtimePage([{ ...runtimeNode, state: 'NOT_SELECTED' }])
    );
    renderWithDesign(<FileParseFlowRuntime target={target} />);
    fireEvent.click(
      await screen.findByRole('button', { name: '打开 Flow 20' })
    );
    expect(await screen.findByText('未选择 · NOT_SELECTED')).toBeVisible();
    expect(
      screen.queryByRole('button', { name: /强制成功|跳过节点|重试节点/ })
    ).not.toBeInTheDocument();
  });
});

it('distinguishes production initial extraction and each repair round in list and selected details', async () => {
  const owner = {
    ownerKind: 'PRODUCTION_UNIT' as const,
    scope: runtimeFlow.owner.scope,
    requestId: '100',
    originalRootUnitId: '200',
    owningStage: 'BUSINESS_MATCH' as const,
    purpose: 'REPAIR' as const,
    repairSourceDigest: 'b'.repeat(64)
  };
  vi.mocked(api.listFileParseFlowRuns).mockResolvedValue(
    runtimePage([
      {
        ...runtimeFlow,
        flowId: '21',
        owner: {
          ...owner,
          unitId: '201',
          purpose: 'INITIAL_EXTRACT',
          repairRoundCode: null,
          repairSourceDigest: null
        }
      },
      {
        ...runtimeFlow,
        flowId: '22',
        owner: { ...owner, unitId: '202', repairRoundCode: 'round-a' }
      },
      {
        ...runtimeFlow,
        flowId: '23',
        owner: { ...owner, unitId: '203', repairRoundCode: 'round-b' }
      }
    ])
  );
  renderWithDesign(
    <FileParseFlowRuntime
      target={{ kind: 'PRODUCTION', requestId: '100', receiptId: '400' }}
    />
  );
  expect(await screen.findByText(/初始提取/)).toBeVisible();
  expect(screen.getByText(/修复轮次 round-a/)).toBeVisible();
  expect(screen.getByText(/修复轮次 round-b/)).toBeVisible();
  expect(screen.getByText(/UNIT 202/)).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '打开 Flow 22' }));
  expect(screen.getAllByText(/修复轮次 round-a/)).toHaveLength(2);
  expect(screen.getAllByText(/修复来源摘要/)[0]).toHaveTextContent(
    'b'.repeat(64)
  );
});
it('shows Golden purpose and round with the actual Case side and root', async () => {
  vi.mocked(api.listFileParseFlowRuns).mockResolvedValue(
    runtimePage([
      {
        ...runtimeFlow,
        owner: {
          ...runtimeFlow.owner,
          purpose: 'REPAIR',
          repairRoundCode: 'golden-repair'
        }
      }
    ])
  );
  renderWithDesign(<FileParseFlowRuntime target={target} />);
  expect(await screen.findByText(/修复轮次 golden-repair/)).toHaveTextContent(
    'CANDIDATE'
  );
  expect(screen.getByText(/修复轮次 golden-repair/)).toHaveTextContent(
    'ROOT root'
  );
});

it.each(['flow', 'node'])(
  'retires the open details when the selected %s leaves the current read',
  async (removed) => {
    renderWithDesign(<FileParseFlowRuntime target={target} />);
    fireEvent.click(
      await screen.findByRole('button', { name: '打开 Flow 20' })
    );
    fireEvent.click(await screen.findByRole('button', { name: '查看节点 30' }));
    await screen.findByText(/来源 ARTIFACT 501/);
    if (removed === 'flow') {
      vi.mocked(api.listFileParseFlowRuns).mockResolvedValue(runtimePage([]));
    } else {
      vi.mocked(api.listFileParseFlowNodes).mockResolvedValue(runtimePage([]));
    }
    fireEvent.click(screen.getByRole('button', { name: '刷新执行状态' }));
    await screen.findByText(
      removed === 'flow' ? /当前页没有匹配的持久化/ : /当前筛选下暂无节点实例/
    );
    expect(screen.queryByText(/来源 ARTIFACT 501/)).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: '读取节点正文' })
    ).not.toBeInTheDocument();
    expect(api.listFileParseFlowNodes).toHaveBeenCalledTimes(
      removed === 'flow' ? 1 : 2
    );
    expect(api.listFileParseFlowItems).toHaveBeenCalledTimes(1);
  }
);
