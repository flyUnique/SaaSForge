import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { DiagnosticBody } from './DiagnosticBody';
import { diagnosticViews } from './diagnosticGeometry';
import type { FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
const entry: FileParseDiagnosticEntry = { evidenceArtifactId: '30', sourceArtifactId: '10', rawArtifactId: '20', debugRawFileId: null, rulePath: '/fields/0', ruleDigest: 'a'.repeat(64), target: '/amount', layer: 'TITLE', reason: 'SELECTED', pageId: 'p', frameIndex: 0, blockId: 'b', providerPath: '/blocks/0', inputBounds: { left: 0.1, top: 0.2, right: 0.3, bottom: 0.4 }, geometry: { space: 'SOURCE_NORMALIZED_TOP_LEFT', artifactId: '10', pageIndex: null, width: 100, height: 200, polygon: [{ x: 0.1, y: 0.2 }, { x: 0.3, y: 0.2 }, { x: 0.3, y: 0.4 }, { x: 0.1, y: 0.4 }], chain: [], unlocatableReason: null }, rootCode: 'root', location: 'ROOT', state: 'HARD_FAILED', errorCode: 'MISSING' };
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('offers keyboard-selectable evidence only after the body geometry has been verified', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:selectable'); URL.revokeObjectURL = vi.fn();
  const select = vi.fn();
  const load = async () => ({ blob: new Blob(['synthetic'], { type: 'image/png' }), contentType: 'image/png' });
  renderWithDesign(<DiagnosticBody identity="select" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} onSelectEntries={select} />);
  const image = await screen.findByAltText('受保护诊断正文');
  expect(screen.queryByRole('button', { name: /选择证据/ })).not.toBeInTheDocument();
  Object.defineProperties(image, { naturalWidth: { value: 100 }, naturalHeight: { value: 200 } }); fireEvent.load(image);
  const target = await screen.findByRole('button', { name: /选择证据.*amount/ });
  fireEvent.keyDown(target, { key: 'Enter' });
  expect(select).toHaveBeenCalledWith([entry]);
});

it('scales the shared image and evidence surface and restores fitting without rereading the body', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:zoom'); URL.revokeObjectURL = vi.fn();
  const load = vi.fn(async () => ({ blob: new Blob(['synthetic'], { type: 'image/png' }), contentType: 'image/png' }));
  renderWithDesign(<DiagnosticBody identity="zoom" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} />);
  const image = await screen.findByAltText('受保护诊断正文');
  Object.defineProperties(image, { naturalWidth: { value: 100 }, naturalHeight: { value: 200 } }); fireEvent.load(image);
  const overlay = await screen.findByLabelText('证据图层');
  const polygon = overlay.querySelector('polygon')!.getAttribute('points');
  fireEvent.click(screen.getByRole('button', { name: '原始尺寸' }));
  expect(image.parentElement).toHaveStyle({ width: '100px' });
  fireEvent.click(screen.getByRole('button', { name: '放大原文' }));
  expect(image.parentElement).toHaveStyle({ width: '125px' });
  expect(overlay.parentElement).toBe(image.parentElement);
  expect(overlay.querySelector('polygon')!.getAttribute('points')).toBe(polygon);
  fireEvent.click(screen.getByRole('button', { name: '适应宽度' }));
  expect(image.parentElement!.style.width).toBe('');
  expect(load).toHaveBeenCalledOnce();
});
it('waits for measured image dimensions, renders distinct title/scope polygons, and revokes its protected URL', async () => {
  const revoke = vi.fn(); URL.createObjectURL = vi.fn(() => 'blob:protected'); URL.revokeObjectURL = revoke;
  const load = async () => ({ blob: new Blob(['synthetic'], { type: 'image/png' }), contentType: 'image/png' });
  const { unmount } = renderWithDesign(<DiagnosticBody identity="a" view={diagnosticViews(entry)[0]} entries={[entry, { ...entry, layer: 'SCOPE' }]} layers={['TITLE', 'SCOPE']} load={load} />);
  const image = await screen.findByAltText('受保护诊断正文'); expect(screen.queryByLabelText('证据图层')).not.toBeInTheDocument();
  Object.defineProperties(image, { naturalWidth: { value: 100 }, naturalHeight: { value: 200 } }); fireEvent.load(image);
  const overlay = await screen.findByLabelText('证据图层'); expect(overlay.querySelectorAll('polygon')).toHaveLength(2);
  expect(overlay.querySelector('[data-layer="TITLE"]')?.getAttribute('stroke-dasharray')).not.toEqual(overlay.querySelector('[data-layer="SCOPE"]')?.getAttribute('stroke-dasharray'));
  unmount(); expect(revoke).toHaveBeenCalledWith('blob:protected');
});
it('keeps mismatched image geometry unlocatable without a fake page polygon', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:protected'); URL.revokeObjectURL = vi.fn();
  const load = async () => ({ blob: new Blob(['synthetic'], { type: 'image/png' }), contentType: 'image/png' });
  renderWithDesign(<DiagnosticBody identity="a" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} />);
  const image = await screen.findByAltText('受保护诊断正文'); Object.defineProperties(image, { naturalWidth: { value: 999 }, naturalHeight: { value: 200 } }); fireEvent.load(image);
  await screen.findByText(/BODY_DIMENSIONS_MISMATCH/); expect(screen.queryByLabelText('证据图层')).not.toBeInTheDocument();
});
it('shows persistent body errors and explicit retry, forwarding only current 403', async () => {
  const { ApiError } = await import('../../../shared/api/httpClient'); const forbidden = vi.fn();
  const load = vi.fn().mockRejectedValue(new ApiError('permission', 'body forbidden', 403));
  renderWithDesign(<DiagnosticBody identity="a" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} onForbidden={forbidden} />);
  await screen.findByText(/body forbidden/); await waitFor(() => expect(forbidden).toHaveBeenCalledOnce());
  expect(screen.getByRole('button', { name: '重新读取正文' })).toBeVisible();
});
it.each(['success', '403'])('ignores late body %s after a new selection and aborts the previous read', async late => {
  const { ApiError } = await import('../../../shared/api/httpClient');
  let finish: (value: { blob: Blob; contentType: string }) => void = () => undefined;
  let fail: (reason: unknown) => void = () => undefined;
  let oldSignal: AbortSignal | undefined;
  URL.createObjectURL = vi.fn(() => 'blob:current'); URL.revokeObjectURL = vi.fn();
  const oldLoad = (signal: AbortSignal) => { oldSignal = signal; return new Promise<{ blob: Blob; contentType: string }>((resolve, reject) => { finish = resolve; fail = reject; }); };
  const newLoad = async () => ({ blob: new Blob(['new'], { type: 'image/png' }), contentType: 'image/png' });
  const forbidden = vi.fn(); const view = diagnosticViews(entry)[0];
  const rendered = renderWithDesign(<DiagnosticBody identity="old" view={view} entries={[entry]} layers={['TITLE']} load={oldLoad} onForbidden={forbidden} />);
  rendered.rerender(<DiagnosticBody identity="new" view={view} entries={[entry]} layers={['TITLE']} load={newLoad} onForbidden={forbidden} />);
  await screen.findByAltText('受保护诊断正文');
  expect(oldSignal?.aborted).toBe(true);
  await act(async () => { if (late === '403') fail(new ApiError('permission', 'stale forbidden', 403)); else finish({ blob: new Blob(['old']), contentType: 'text/plain' }); });
  expect(screen.getByAltText('受保护诊断正文')).toBeVisible(); expect(forbidden).not.toHaveBeenCalled(); expect(screen.queryByText(/stale forbidden/)).not.toBeInTheDocument();
});
it('keeps keyboard focus inside the stable body region when retry removes its button', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:retry'); URL.revokeObjectURL = vi.fn();
  const load = vi.fn().mockRejectedValueOnce(new Error('try again')).mockResolvedValue({ blob: new Blob(['new'], { type: 'image/png' }), contentType: 'image/png' });
  renderWithDesign(<DiagnosticBody identity="retry" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} />);
  const retry = await screen.findByRole('button', { name: '重新读取正文' }); retry.focus(); fireEvent.click(retry);
  await screen.findByAltText('受保护诊断正文'); expect(screen.getByRole('region', { name: '受保护正文' })).toHaveFocus();
});
it('offers an explicit retry when the authorized image body cannot decode', async () => {
  URL.createObjectURL = vi.fn(() => 'blob:damaged'); URL.revokeObjectURL = vi.fn();
  const load = async () => ({ blob: new Blob(['damaged'], { type: 'image/png' }), contentType: 'image/png' });
  renderWithDesign(<DiagnosticBody identity="decode" view={diagnosticViews(entry)[0]} entries={[entry]} layers={['TITLE']} load={load} />);
  fireEvent.error(await screen.findByAltText('受保护诊断正文'));
  expect(await screen.findByRole('button', { name: '重新读取正文' })).toBeVisible();
});
