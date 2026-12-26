import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { FileParseArtifact } from '../../../entities/file-parsing/types';
import { FileParseArtifactAccess } from '../../../features/file-parsing/fileParseArtifactAccess';
import { sourceFixtures } from '../../../features/file-parsing/fileParseSourceEvidence.fixtures';
import { clearAuthSession, setAuthSession } from '../../../shared/api/authSessionStorage';

const fileApiMocks = vi.hoisted(() => ({
  createFileAccessUrl: vi.fn()
}));
const previewApiMocks = vi.hoisted(() => ({ createFileParseArtifactPreviewUrl: vi.fn() }));

vi.mock('../../../shared/api/fileApi', () => fileApiMocks);
vi.mock('../../../shared/api/fileParsingApi', () => previewApiMocks);

import { FileParseArtifactGraphPanel } from './FileParseArtifactGraphPanel';

describe('FileParseArtifactGraphPanel', () => {
  beforeEach(() => {
    fileApiMocks.createFileAccessUrl.mockReset().mockRejectedValue(new Error('wrong business binding'));
    previewApiMocks.createFileParseArtifactPreviewUrl.mockReset().mockResolvedValue(preview());
  });

  afterEach(() => {
    cleanup();
    clearAuthSession();
    vi.restoreAllMocks();
    vi.clearAllMocks();
  });

  it('does not request grants or object media until an artifact is selected', () => {
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact(), { ...artifact(), artifactId: '602', fileCode: 'page-2', pageLabel: 'page 2' }]} />);
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '打开 page 1 预览' })).toBeEnabled();
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(document.querySelector('iframe')).toBeNull();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('coalesces selected artifact clicks without requesting other pages', async () => {
    let finish!: (access: unknown) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact(), { ...artifact(), artifactId: '602', fileCode: 'page-2', pageLabel: 'page 2' }]} />);
    const trigger = screen.getByRole('button', { name: '打开 page 1 预览' });
    fireEvent.click(trigger); fireEvent.click(trigger);
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(1);
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledWith('8001', '601', expect.any(AbortSignal));
    await act(async () => finish(preview()));
    expect(await screen.findByRole('img', { name: 'page 1' })).toBeInTheDocument();
    expect(screen.getByText('第 1 / 2 张，页码 1')).toBeInTheDocument();
  });

  it('keeps an unexpired selected grant through equivalent detail refreshes', async () => {
    const view = render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    await screen.findByRole('img', { name: 'page 1' });
    view.rerender(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    expect(screen.getByRole('dialog', { name: '文件解析工件预览' })).toBeInTheDocument();
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(1);
  });

  it('renews an expired grant only when the artifact is selected again', async () => {
    const now = vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-11-05T00:00:00Z'));
    previewApiMocks.createFileParseArtifactPreviewUrl.mockResolvedValueOnce({ ...preview(), expiresAt: '2026-11-05T00:00:01Z' }).mockResolvedValue({ ...preview(), url: 'https://files.example.test/renewed.png' });
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    await screen.findByRole('img', { name: 'page 1' });
    await userEvent.click(screen.getByRole('button', { name: '关闭预览' }));
    now.mockReturnValue(Date.parse('2026-11-05T00:00:02Z'));
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByRole('img', { name: 'page 1' })).toHaveAttribute('src', 'https://files.example.test/renewed.png');
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(2);
  });

  it.each(['success', 'error'])('discards a late %s after the immutable artifact changes', async outcome => {
    let finish!: (access: unknown) => void, fail!: (reason: Error) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise((resolve, reject) => { finish = resolve; fail = reject; }));
    const view = render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const oldSignal = previewApiMocks.createFileParseArtifactPreviewUrl.mock.calls[0][2] as AbortSignal;
    view.rerender(<FileParseArtifactGraphPanel requestId="8001" artifacts={[{ ...artifact(), checksumSha256: 'changed' }]} />);
    expect(oldSignal.aborted).toBe(true);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    await screen.findByRole('img', { name: 'page 1' });
    await act(async () => { if (outcome === 'success') finish({ ...preview(), url: 'https://files.example.test/stale.png' }); else fail(new Error('stale denied')); });
    expect(screen.getByRole('img', { name: 'page 1' })).toHaveAttribute('src', 'https://files.example.test/page-1.png');
    expect(screen.queryByText('预览失败')).not.toBeInTheDocument();
  });

  it('aborts a selected grant when the preview closes and can retry the same artifact', async () => {
    let finish!: (access: unknown) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const signal = previewApiMocks.createFileParseArtifactPreviewUrl.mock.calls[0][2] as AbortSignal;
    await userEvent.click(screen.getByRole('button', { name: '关闭预览' }));
    expect(signal.aborted).toBe(true);
    await act(async () => finish(preview()));
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByRole('img', { name: 'page 1' })).toBeInTheDocument();
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(2);
  });

  it('drops an in-flight preview when the authenticated session changes', async () => {
    const session = { accessToken: 'controlled', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' };
    setAuthSession(session);
    let finish!: (access: unknown) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const signal = previewApiMocks.createFileParseArtifactPreviewUrl.mock.calls[0][2] as AbortSignal;
    act(() => { setAuthSession({ ...session, sessionId: '9002' }); });
    expect(signal.aborted).toBe(true);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await act(async () => finish(preview()));
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByRole('img', { name: 'page 1' })).toBeInTheDocument();
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(2);
  });

  it.each([new Error('denied'), new DOMException('transport aborted', 'AbortError')])('lets the user retry a failed grant without a File API fallback: %s', async failure => {
    previewApiMocks.createFileParseArtifactPreviewUrl.mockRejectedValueOnce(failure);
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByText('预览失败')).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: 'page 1' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '重试预览' }));
    expect(await screen.findByRole('img', { name: 'page 1' })).toBeInTheDocument();
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(2);
    expect(fileApiMocks.createFileAccessUrl).not.toHaveBeenCalled();
  });

  it('renders document artifacts as image previews instead of raw file codes', async () => {
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const previewImage = await screen.findByRole('img', { name: 'page 1' });
    expect(previewImage).toHaveAttribute('src', 'https://files.example.test/page-1.png');
    expect(screen.queryByText('page-1')).not.toBeInTheDocument();
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledWith('8001', '601', expect.any(AbortSignal));
    expect(fileApiMocks.createFileAccessUrl).not.toHaveBeenCalled();
  });

  it('ignores a late preview grant from the previous source even when artifact IDs are reused', async () => {
    let finish!: (access: unknown) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const view = render(<FileParseArtifactGraphPanel requestId="8000" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const oldSignal = previewApiMocks.createFileParseArtifactPreviewUrl.mock.calls[0][2] as AbortSignal;
    view.rerender(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    expect(oldSignal.aborted).toBe(true);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByRole('img', { name: 'page 1' })).toHaveAttribute('src', 'https://files.example.test/page-1.png');
    await act(async () => finish({ ...preview(), requestId: '8000', url: 'https://files.example.test/old-owner.png' }));
    expect(screen.getByRole('img', { name: 'page 1' })).toHaveAttribute('src', 'https://files.example.test/page-1.png');
  });

  it('opens a paged image preview modal from an artifact thumbnail', async () => {
    const user = userEvent.setup();
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);

    await user.click(await screen.findByRole('button', { name: '打开 page 1 预览' }));

    expect(screen.getByRole('dialog', { name: '文件解析工件预览' })).toBeInTheDocument();
    expect(screen.getByText('第 1 / 1 张，页码 1')).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'page 1' })).toHaveAttribute('src', 'https://files.example.test/page-1.png');
  });

  it('shows a crop on its authorized source and locates immutable field evidence on that same page', async () => {
    const user = userEvent.setup();
    const artifacts = sourceFixtures().map(item => ({ ...item, pageLabel: `工件 ${item.artifactId}` }));
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementation((requestId: string, artifactId: string) => {
      const selected = artifacts.find(item => item.artifactId === artifactId)!;
      return Promise.resolve({ ...preview(), requestId, artifactId, fileCode: selected.fileCode, url: `https://files.example.test/${selected.fileCode}.png` });
    });
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={artifacts} />);
    await user.click(await screen.findByRole('button', { name: '打开 工件 3 预览' }));
    await screen.findByRole('img', { name: '工件 3' });
    await user.click(screen.getByRole('button', { name: '查看原页区域' }));
    const region = await screen.findByRole('img', { name: '区域 one 来源高亮' });
    expect(region.querySelector('image')).toHaveAttribute('href', 'https://files.example.test/source.png');
    expect(region.querySelector('polygon')).toHaveAttribute('points', '50,0 100,0 100,40 50,40');
    await user.click(screen.getByRole('button', { name: '定位字段 /document/value' }));
    const field = screen.getByRole('img', { name: '字段 /document/value 来源高亮' });
    expect(field.querySelector('polygon')).toHaveAttribute('points', '55,4 65,4 65,10 55,10');
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledWith('8001', '2', expect.any(AbortSignal));
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).not.toHaveBeenCalledWith('8001', '4', expect.anything());
    expect(fileApiMocks.createFileAccessUrl).not.toHaveBeenCalled();
  });

  it('preserves the PDF preview and never draws image geometry over its viewer', async () => {
    const user = userEvent.setup();
    previewApiMocks.createFileParseArtifactPreviewUrl.mockResolvedValue({ ...preview(), url: 'https://files.example.test/original.pdf', contentType: 'application/pdf' });
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[{ ...artifact(), contentType: 'application/pdf' }]} />);
    await user.click(await screen.findByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByTitle('page 1')).toHaveAttribute('src', 'https://files.example.test/original.pdf#page=1');
    expect(screen.queryByRole('button', { name: '查看原页区域' })).not.toBeInTheDocument();
  });

  it('keeps source location disabled when the source preview grant is denied', async () => {
    const user = userEvent.setup();
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementation((requestId: string, artifactId: string) => artifactId === '2'
      ? Promise.reject(new Error('denied'))
      : Promise.resolve({ ...preview(), requestId, artifactId, fileCode: artifactId === '1' ? 'input' : 'crop', url: `https://files.example.test/${artifactId}.png` }));
    const artifacts = sourceFixtures().map(item => ({ ...item, pageLabel: `工件 ${item.artifactId}` }));
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={artifacts} />);
    await user.click(await screen.findByRole('button', { name: '打开 工件 3 预览' }));
    await screen.findByRole('img', { name: '工件 3' });
    await user.click(screen.getByRole('button', { name: '查看原页区域' }));
    await screen.findByText('预览失败');
    expect(screen.getByRole('button', { name: '定位字段 /document/value' })).toBeDisabled();
    expect(screen.queryByRole('img', { name: '区域 one 来源高亮' })).not.toBeInTheDocument();
  });

  it('keeps the paged preview modal closed until a thumbnail is opened', async () => {
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);

    expect(screen.getByRole('button', { name: '打开 page 1 预览' })).toBeEnabled();
    expect(screen.queryByRole('dialog', { name: '文件解析工件预览' })).not.toBeInTheDocument();
  });

  it('displays zero-based artifact page indices as pages one and two and retains the missing-index fallback', async () => {
    const pages = [
      { ...artifact(), artifactId: '601', fileCode: 'page-1', pageIndex: 0, pageLabel: 'page one' },
      { ...artifact(), artifactId: '602', fileCode: 'page-2', pageIndex: 1, pageLabel: 'page two' },
      { ...artifact(), artifactId: '603', fileCode: 'page-3', pageIndex: undefined, pageLabel: 'fallback page' }
    ];
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementation((requestId: string, artifactId: string) => {
      const selected = pages.find(item => item.artifactId === artifactId)!;
      return Promise.resolve({ ...preview(), requestId, artifactId, fileCode: selected.fileCode });
    });
    const user = userEvent.setup();
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={pages} />);
    await user.click(await screen.findByRole('button', { name: '打开 page one 预览' }));
    await waitFor(() => expect(screen.getByText('第 1 / 3 张，页码 1')).toBeVisible());
    expect(screen.getByText('第 1 页')).toBeVisible();
    await user.click(screen.getByRole('button', { name: '下一页' }));
    expect(screen.getByText('第 2 / 3 张，页码 2')).toBeVisible();
    expect(screen.getByText('第 2 页')).toBeVisible();
    await screen.findByRole('img', { name: 'page two' });
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(2);
    await user.click(screen.getByRole('button', { name: '下一页' }));
    expect(screen.getByText('第 3 / 3 张，页码 3')).toBeVisible();
    await screen.findByRole('img', { name: 'fallback page' });
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(3);
    await user.click(screen.getByRole('button', { name: '上一页' }));
    await screen.findByRole('img', { name: 'page two' });
    expect(previewApiMocks.createFileParseArtifactPreviewUrl).toHaveBeenCalledTimes(3);
  });

  it('names unnumbered input buttons using their position among previewable files', () => {
    const input = { ...artifact(), artifactRole: 'INPUT', pageLabel: undefined, pageIndex: undefined };
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[
      input, { ...input, artifactId: '602', contentType: 'application/json' },
      { ...input, artifactId: '603', fileCode: 'image-2' }
    ]} />);
    expect(within(screen.getByRole('row', { name: /601/ })).getByRole('button', { name: '打开 第 1 页 预览' })).toBeVisible();
    expect(within(screen.getByRole('row', { name: /602/ })).getByText('不可预览')).toBeVisible();
    expect(within(screen.getByRole('row', { name: /603/ })).getByRole('button', { name: '打开 第 2 页 预览' })).toBeVisible();
  });

  it('uses human page numbers in the artifact table when no page label was recorded', async () => {
    const pages = [{ ...artifact(), pageLabel: undefined, pageIndex: 0 },
      { ...artifact(), artifactId: '602', pageLabel: undefined, pageIndex: 1 }];
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementation((requestId: string, artifactId: string) => Promise.resolve({ ...preview(), requestId, artifactId }));
    render(<FileParseArtifactGraphPanel requestId="8001" artifacts={pages} />);
    expect(within(screen.getByRole('row', { name: /601/ })).getByRole('cell', { name: '1' })).toBeVisible();
    expect(within(screen.getByRole('row', { name: /602/ })).getByRole('cell', { name: '2' })).toBeVisible();
  });

  it('aborts pending preview grants when the panel unmounts', async () => {
    let finish!: (access: unknown) => void;
    previewApiMocks.createFileParseArtifactPreviewUrl.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const view = render(<FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    const signal = previewApiMocks.createFileParseArtifactPreviewUrl.mock.calls[0][2] as AbortSignal;
    view.unmount();
    expect(signal.aborted).toBe(true);
    await act(async () => finish(preview()));
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });

  it.each([{ fileCode: 'other-file' }, { requestId: '8000' }, { artifactId: '602' }, { expiresAt: '2000-01-01T00:00:00Z' }, { expiresAt: 'invalid' }])('rejects an expired or mismatched grant %j', async mismatch => {
    previewApiMocks.createFileParseArtifactPreviewUrl.mockResolvedValue({ ...preview(), ...mismatch });
    const resolve = vi.fn(() => 'blob:local');
    render(<FileParseArtifactAccess.Provider value={resolve}>
      <FileParseArtifactGraphPanel requestId="8001" artifacts={[artifact()]} />
    </FileParseArtifactAccess.Provider>);
    await userEvent.click(screen.getByRole('button', { name: '打开 page 1 预览' }));
    expect(await screen.findByText('预览失败')).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: 'page 1' })).not.toBeInTheDocument();
    expect(resolve).not.toHaveBeenCalled();
  });
});

function preview() {
  return { requestId: '8001', artifactId: '601', fileCode: 'page-1', url: 'https://files.example.test/page-1.png',
    filename: 'document-page-1.png', contentType: 'image/png', expiresAt: '2099-09-08T10:00:00Z' };
}

function artifact(): FileParseArtifact {
  return {
    artifactId: '601',
    inputItemId: '401',
    stageReceiptId: '501',
    artifactRole: 'PREPROCESS_PAGE',
    fileCode: 'page-1',
    contentType: 'image/png',
    sizeBytes: 2048,
    checksumSha256: 'sha256-1',
    pageIndex: 0,
    pageLabel: 'page 1',
    width: 1200,
    height: 1600,
    groupable: true,
    restricted: false,
    safeSummary: { page: 1 },
    createdAt: '2026-09-01T10:00:00Z'
  };
}
