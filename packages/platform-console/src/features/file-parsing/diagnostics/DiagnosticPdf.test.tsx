import { Blob as NativeBlob } from 'node:buffer';
import { act, cleanup, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { DiagnosticBody } from './DiagnosticBody';
import { DiagnosticPreview } from './FileParseDiagnostics';
import { diagnosticViews } from './diagnosticGeometry';
import { fixtureEntry } from './diagnosticFixtures';
const pdf = vi.hoisted(() => ({ load: vi.fn(), getPage: vi.fn(), destroy: vi.fn(), render: vi.fn() }));
vi.mock('../../../shared/pdf/pdfJsAdapter', () => ({ loadPdfBytesDocument: pdf.load }));
afterEach(() => { cleanup(); vi.clearAllMocks(); vi.unstubAllGlobals(); });
function arrange(pageCount = 2, naturalHeight = 72) {
  const entry = fixtureEntry(); entry.sourceArtifactId = '10'; entry.geometry.chain = []; entry.geometry.width = 300; entry.geometry.height = 150;
  const view = diagnosticViews(entry)[0];
  pdf.load.mockResolvedValue({ pageCount, getPage: pdf.getPage, destroy: pdf.destroy });
  pdf.getPage.mockResolvedValue({ getViewport: (scale: number) => ({ width: 144 * scale, height: naturalHeight * scale }), render: pdf.render });
  const load = async () => ({ blob: new NativeBlob(['%PDF-synthetic']) as unknown as Blob, contentType: 'application/pdf' });
  return { entry, view, load };
}
it('does not reread or render a PDF again for equal target and proof clones', async () => {
  const { entry } = arrange();
  pdf.render.mockResolvedValue(undefined);
  const fetch = vi.fn(() => {
    const response = new Response('%PDF-synthetic', { headers: { 'Content-Type': 'application/pdf' } });
    vi.spyOn(response, 'blob').mockResolvedValue(new NativeBlob(['%PDF-synthetic']) as unknown as Blob);
    return Promise.resolve(response);
  });
  vi.stubGlobal('fetch', fetch);
  const target = { kind: 'PRODUCTION' as const, requestId: '3', evidenceArtifactId: '11', rootCode: 'root' };
  const props = { entry, entries: [entry], onLayers: vi.fn() };
  const view = renderWithDesign(<DiagnosticPreview {...props} layers={['TITLE']} target={target} />);
  await waitFor(() => expect(pdf.render).toHaveBeenCalledOnce());
  const clone = structuredClone(entry);
  view.rerender(<DiagnosticPreview {...props} layers={['TITLE']} entry={clone} entries={[clone]} target={{ ...target }} />);
  await act(async () => undefined);
  expect(fetch).toHaveBeenCalledOnce();
  expect(pdf.render).toHaveBeenCalledOnce();
  expect(pdf.destroy).not.toHaveBeenCalled();
});
it('rechecks a changed proof digest even when the target and original artifact ID stay equal', async () => {
  const { entry } = arrange();
  pdf.render.mockResolvedValue(undefined);
  const cryptoModule = await import('node:crypto'); vi.stubGlobal('crypto', cryptoModule.webcrypto);
  const fetch = vi.fn(() => {
    const response = new Response('%PDF-synthetic', { headers: { 'Content-Type': 'application/pdf' } });
    vi.spyOn(response, 'blob').mockResolvedValue(new NativeBlob(['%PDF-synthetic']) as unknown as Blob);
    return Promise.resolve(response);
  });
  vi.stubGlobal('fetch', fetch);
  const target = { kind: 'PRODUCTION' as const, requestId: '3', evidenceArtifactId: '11' };
  const onLayers = vi.fn();
  const view = renderWithDesign(<DiagnosticPreview target={target} entry={entry} entries={[entry]} layers={['TITLE']} onLayers={onLayers} />);
  await waitFor(() => expect(pdf.render).toHaveBeenCalledOnce());
  const changed = fixtureEntry();
  view.rerender(<DiagnosticPreview target={target} entry={changed} entries={[changed]} layers={['TITLE']} onLayers={onLayers} />);
  expect(await screen.findByText('BODY_DIGEST_MISMATCH')).toBeVisible();
  expect(fetch).toHaveBeenCalledTimes(2);
  expect(pdf.render).toHaveBeenCalledOnce();
});
it('uses actual second PDF page and waits for measured render completion before showing polygons', async () => {
  const { entry, view, load } = arrange(); let rendered: () => void = () => undefined;
  pdf.render.mockImplementation(() => new Promise<void>(resolve => { rendered = resolve; }));
  const result = renderWithDesign(<DiagnosticBody identity="pdf" view={view} entries={[entry]} layers={['TITLE']} load={load} />);
  await screen.findByLabelText('PDF 原页索引 1 正文');
  await vi.waitFor(() => expect(pdf.render).toHaveBeenCalledOnce());
  expect(pdf.getPage).toHaveBeenCalledWith(2); expect(screen.queryByLabelText('证据图层')).not.toBeInTheDocument();
  await act(async () => rendered()); expect(await screen.findByLabelText('证据图层')).toBeVisible();
  expect(screen.getByLabelText('PDF 原页索引 1 正文')).toHaveAttribute('width', '300');
  result.unmount(); expect(pdf.destroy).toHaveBeenCalledOnce(); expect(pdf.render.mock.calls[0][2].aborted).toBe(true);
});
it.each([[1, 72, 'PDF_PAGE_IDENTITY_MISMATCH'], [2, 100, 'PDF_BODY_DIMENSIONS_MISMATCH']] as const)('rejects wrong PDF page count or aspect (%s,%s)', async (count, height, message) => {
  const { entry, view, load } = arrange(count, height);
  renderWithDesign(<DiagnosticBody identity="pdf-bad" view={view} entries={[entry]} layers={['TITLE']} load={load} />);
  expect(await screen.findByText(message)).toBeVisible(); expect(screen.queryByLabelText('证据图层')).not.toBeInTheDocument();
  expect(pdf.render).not.toHaveBeenCalled(); expect(screen.getByRole('button', { name: '重新读取正文' })).toBeVisible();
});
it('rejects wrong body digest before loading or rendering the PDF', async () => {
  const { entry, view, load } = arrange();
  const cryptoModule = await import('node:crypto'); vi.stubGlobal('crypto', cryptoModule.webcrypto);
  renderWithDesign(<DiagnosticBody identity="pdf-digest" view={{ ...view, digest: '0'.repeat(64) }} entries={[entry]} layers={['TITLE']} load={load} />);
  expect(await screen.findByText('BODY_DIGEST_MISMATCH')).toBeVisible(); expect(pdf.load).not.toHaveBeenCalled(); vi.unstubAllGlobals();
});
