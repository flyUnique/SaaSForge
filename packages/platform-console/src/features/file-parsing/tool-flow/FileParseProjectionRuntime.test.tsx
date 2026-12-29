import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { clearAuthSession } from '../../../shared/api/authSessionStorage';
import { ApiError } from '../../../shared/api/httpClient';
import * as api from '../../../shared/api/fileParsingProjectionFlowApi';
import type { FileParseProjectionSummary } from '../../../shared/api/fileParsingProjectionFlowApi';
import { FileParseProjectionRuntime } from './FileParseProjectionRuntime';
vi.mock('@antv/x6', () => ({
  Graph: class {
    on() {}
    dispose() {}
    fromJSON() {}
    resize() {}
  }
}));
vi.mock('../../../shared/api/fileParsingProjectionFlowApi', () => ({
  listFileParseProjections: vi.fn(),
  getFileParseProjectionStructure: vi.fn(),
  getFileParseProjectionOutput: vi.fn(),
  listFileParseProjectionEvidence: vi.fn(),
  getFileParseProjectionEvidenceBody: vi.fn()
}));
const hash = 'a'.repeat(64);
const row: FileParseProjectionSummary = {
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
const page = <T,>(items: T[], total = items.length) => ({
  items,
  total,
  pageNo: 1,
  pageSize: 20,
  totalPages: Math.ceil(total / 20),
  hasNext: total > 20
});
const target = { requestId: '100', receiptId: '400' };
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.listFileParseProjections).mockResolvedValue(page([row], 10000));
  vi.mocked(api.getFileParseProjectionStructure).mockResolvedValue({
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
  });
  vi.mocked(api.getFileParseProjectionOutput).mockResolvedValue({
    contentType: 'application/json',
    valueSource: '{"candidate":"SENSITIVE","big":9007199254740993}',
    digest: hash
  });
});
afterEach(() => clearAuthSession());
describe('actual receipt projection viewer', () => {
  it('loads only the selected bounded page and reads a body only after explicit selection', async () => {
    renderWithDesign(<FileParseProjectionRuntime target={target} />);
    fireEvent.click(
      await screen.findByRole('button', { name: '查看组 41 · CLEAN' })
    );
    await screen.findByRole('region', { name: '静态图局部滚动区域' });
    expect(api.getFileParseProjectionOutput).not.toHaveBeenCalled();
    expect(screen.queryByText(/SENSITIVE/)).not.toBeInTheDocument();
    expect(
      vi.mocked(api.listFileParseProjections).mock.calls[0][1].pageSize
    ).toBeLessThanOrEqual(100);
    fireEvent.click(screen.getByRole('button', { name: '读取重放结果' }));
    await screen.findByText(/SENSITIVE/);
    expect(screen.getByText(/9007199254740993/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '下一页投影' }));
    await waitFor(() =>
      expect(api.listFileParseProjections).toHaveBeenCalledTimes(2)
    );
    expect(
      vi.mocked(api.listFileParseProjections).mock.calls[1][1].pageNo
    ).toBe(2);
    expect(screen.queryByText(/SENSITIVE/)).not.toBeInTheDocument();
  });
  it('closes just the requested body and returns keyboard focus to its reader', async () => {
    renderWithDesign(<FileParseProjectionRuntime target={target} />);
    fireEvent.click(await screen.findByRole('button', { name: '查看组 41 · CLEAN' }));
    const reader = await screen.findByRole('button', { name: '读取重放结果' });
    reader.focus();
    fireEvent.click(reader);
    await screen.findByText(/SENSITIVE/);
    const heading = screen.getByText('质量重放结果');
    expect(heading).toHaveFocus();
    expect(screen.getByRole('region', { name: '质量重放结果' })).toHaveAttribute('id', reader.getAttribute('aria-controls'));
    reader.focus();
    fireEvent.click(reader);
    expect(heading).toHaveFocus();
    expect(api.getFileParseProjectionOutput).toHaveBeenCalledOnce();
    fireEvent.keyDown(heading, { key: 'Escape' });
    expect(reader).toHaveFocus();
    expect(screen.queryByText(/SENSITIVE/)).toBeNull();
    fireEvent.click(reader);
    await screen.findByText(/SENSITIVE/);
    const close = screen.getByRole('button', { name: '关闭正文' });
    close.focus();
    fireEvent.click(close);
    expect(screen.queryByText(/SENSITIVE/)).toBeNull();
    await waitFor(() => expect(reader).toHaveFocus());
    expect(reader).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('button', { name: '查看工具计算证据' })).toBeVisible();
  });
  it('pages retained tool evidence and clears its protected body when changing pages', async () => {
    vi.mocked(api.listFileParseProjectionEvidence).mockResolvedValue(
      page(
        [
          {
            kind: 'INVOCATION',
            index: 0,
            key: hash,
            digest: hash,
            byteSize: 100,
            readable: true
          }
        ],
        10000
      )
    );
    vi.mocked(api.getFileParseProjectionEvidenceBody).mockResolvedValue({
      contentType: 'application/json',
      valueSource: '{"proof":"EVIDENCE SECRET"}',
      digest: hash
    });
    renderWithDesign(<FileParseProjectionRuntime target={target} />);
    fireEvent.click(
      await screen.findByRole('button', { name: '查看组 41 · CLEAN' })
    );
    expect(api.listFileParseProjectionEvidence).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '查看工具计算证据' }));
    const evidence = await screen.findByRole('button', { name: '读取证据 1' });
    evidence.focus();
    fireEvent.click(evidence);
    await screen.findByText(/EVIDENCE SECRET/);
    expect(screen.getByText('质量重放证据')).toHaveFocus();
    expect(evidence).toHaveAttribute('aria-expanded', 'true');
    const replay = screen.getByRole('button', { name: '读取重放结果' });
    replay.focus();
    fireEvent.click(replay);
    await screen.findByText(/SENSITIVE/);
    expect(screen.getByRole('region', { name: '质量重放证据' })).toBeVisible();
    const close = screen.getByRole('button', { name: '关闭正文', description: '质量重放结果' });
    close.focus();
    fireEvent.click(close);
    await waitFor(() => expect(replay).toHaveFocus());
    expect(screen.queryByText(/SENSITIVE/)).toBeNull();
    expect(screen.getByText(/EVIDENCE SECRET/)).toBeVisible();
    expect(api.getFileParseProjectionEvidenceBody).toHaveBeenCalledOnce();
    expect(
      vi.mocked(api.listFileParseProjectionEvidence).mock.calls[0][2].pageSize
    ).toBe(20);
    fireEvent.click(screen.getByRole('button', { name: '下一页证据' }));
    await waitFor(() =>
      expect(api.listFileParseProjectionEvidence).toHaveBeenCalledTimes(2)
    );
    expect(screen.queryByText(/EVIDENCE SECRET/)).not.toBeInTheDocument();
  });
  it('does not render a late body after switching to another native receipt', async () => {
    let finish: (
      value: Awaited<ReturnType<typeof api.getFileParseProjectionOutput>>
    ) => void = () => {};
    vi.mocked(api.getFileParseProjectionOutput).mockImplementation(
      () =>
        new Promise<
          Awaited<ReturnType<typeof api.getFileParseProjectionOutput>>
        >((resolve) => {
          finish = resolve;
        })
    );
    const view = renderWithDesign(
      <FileParseProjectionRuntime target={target} />
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '查看组 41 · CLEAN' })
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '读取重放结果' })
    );
    await waitFor(() =>
      expect(api.getFileParseProjectionOutput).toHaveBeenCalledTimes(1)
    );
    vi.mocked(api.listFileParseProjections).mockResolvedValue(page([]));
    view.rerender(
      <FileParseProjectionRuntime
        target={{ requestId: '200', receiptId: '500' }}
      />
    );
    await act(async () =>
      finish({
        contentType: 'application/json',
        valueSource: '{"secret":"LATE SENSITIVE"}',
        digest: hash
      })
    );
    expect(screen.queryByText(/LATE SENSITIVE/)).not.toBeInTheDocument();
  });
  it('clears the selection and protected body when current source access is denied', async () => {
    vi.mocked(api.getFileParseProjectionOutput).mockRejectedValue(
      new ApiError('permission', 'denied', 403)
    );
    const denied = vi.fn();
    renderWithDesign(
      <FileParseProjectionRuntime target={target} onForbidden={denied} />
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '查看组 41 · CLEAN' })
    );
    fireEvent.click(
      await screen.findByRole('button', { name: '读取重放结果' })
    );
    await waitFor(() => expect(denied).toHaveBeenCalledTimes(1));
    expect(
      screen.queryByRole('region', { name: '静态图局部滚动区域' })
    ).not.toBeInTheDocument();
    expect(screen.queryByText(/SENSITIVE/)).not.toBeInTheDocument();
  });
});
