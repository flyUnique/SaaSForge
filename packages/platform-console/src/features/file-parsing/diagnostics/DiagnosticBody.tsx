import { Alert, Button, Space, Spin, Typography, theme } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { FileParseDiagnosticEntry, FileParseDiagnosticLayer } from '../../../entities/file-parsing/debugTypes';
import type { BlobResponse } from '../../../shared/api/httpClient';
import type { PdfDocumentHandle } from '../../../shared/pdf/pdfJsAdapter';
import { goldenError, useGoldenQuery } from '../golden/useGoldenQuery';
import { diagnosticViewKey, diagnosticViews, locateDiagnostic, type DiagnosticView } from './diagnosticGeometry';
import './diagnostics.css';

export const diagnosticLayerLabels: Record<FileParseDiagnosticLayer, string> = { VALUE: '值', ANCHOR: '字段锚点', TITLE: '标题锚点', SCOPE: '搜索范围', EXCLUDED: '排除候选' };
export const diagnosticLayerLines: Record<FileParseDiagnosticLayer, string> = { VALUE: '0', ANCHOR: '8 4', TITLE: '2 3', SCOPE: '12 3 2 3', EXCLUDED: '1 5' };
export const diagnosticLayers = Object.keys(diagnosticLayerLabels) as FileParseDiagnosticLayer[];
type Props = { identity: string; view: DiagnosticView; entries: FileParseDiagnosticEntry[]; layers: FileParseDiagnosticLayer[]; load: (signal: AbortSignal) => Promise<BlobResponse>; onForbidden?: () => void; onSelectEntries?: (entries: FileParseDiagnosticEntry[]) => void; selectedEntry?: FileParseDiagnosticEntry };
export function DiagnosticBody({ identity, view, entries, layers, load, onForbidden, onSelectEntries, selectedEntry }: Props) {
  const region = useRef<HTMLElement>(null);
  const verifiedLoad = useCallback(async (signal: AbortSignal) => {
    const response = await load(signal);
    if (!response.blob.size) throw new Error('BODY_EMPTY');
    if (view.digest) {
      const digest = await crypto.subtle.digest('SHA-256', await response.blob.arrayBuffer());
      const hex = Array.from(new Uint8Array(digest), value => value.toString(16).padStart(2, '0')).join('');
      if (hex !== view.digest) throw new Error('BODY_DIGEST_MISMATCH');
    }
    return response;
  }, [load, view.digest]);
  const query = useGoldenQuery(`${identity}:${diagnosticViewKey(view)}`, verifiedLoad, onForbidden);
  const reload = query.reload;
  const retry = useCallback(() => { region.current?.focus(); reload(); }, [reload]);
  return <section ref={region} tabIndex={-1} aria-label="受保护正文" aria-busy={query.loading} className="file-parse-diagnostics-body">
    {query.loading && <span role="status"><Spin /> 正在读取受保护正文</span>}
    {query.error && <Alert type="error" message={query.error} action={<Button onClick={retry}>重新读取正文</Button>} />}
    {query.data && <BodyMedia key={`${identity}:${diagnosticViewKey(view)}`} response={query.data} view={view} entries={entries} layers={layers} onRetry={retry} onSelectEntries={onSelectEntries} selectedEntry={selectedEntry} />}
  </section>;
}
function BodyMedia({ response, view, entries, layers, onRetry, onSelectEntries, selectedEntry }: Pick<Props, 'view' | 'entries' | 'layers' | 'onSelectEntries' | 'selectedEntry'> & { response: BlobResponse; onRetry: () => void }) {
  const [url, setUrl] = useState<string>();
  const [text, setText] = useState<string>();
  const [measured, setMeasured] = useState<{ width: number; height: number }>();
  const [error, setError] = useState<string>();
  const [zoom, setZoom] = useState<number | null>(null);
  const surface = useRef<HTMLDivElement>(null);
  const contentType = (response.contentType || response.blob.type).split(';')[0];
  useEffect(() => {
    setMeasured(undefined); setError(undefined); setText(undefined); setUrl(undefined);
    let current = true;
    if (['image/png', 'image/jpeg', 'image/webp'].includes(contentType)) {
      const objectUrl = URL.createObjectURL(response.blob); setUrl(objectUrl);
      return () => { current = false; URL.revokeObjectURL(objectUrl); };
    }
    if (['text/plain', 'application/json', 'text/csv'].includes(contentType)) {
      void response.blob.text().then(value => { if (current) setText(value); }).catch(e => { if (current) setError(goldenError(e)); });
    }
    return () => { current = false; };
  }, [response, contentType]);
  const onMeasured = useCallback((size: { width: number; height: number }) => setMeasured(size), []);
  const onError = useCallback((message: string) => setError(message), []);
  const located = measured ? entries.filter(entry => layers.includes(entry.layer) && diagnosticViews(entry).some(candidate => diagnosticViewKey(candidate) === diagnosticViewKey(view))).map(entry => ({ entry, ...locateDiagnostic(entry, view, measured) })) : [];
  const drawable = located.filter(item => item.polygon.length);
  const reasons = [...new Set(located.flatMap(item => item.reason ? [item.reason] : []))];
  const { token } = theme.useToken();
  const colors = { VALUE: token.colorPrimary, ANCHOR: token.colorSuccess, TITLE: token.colorInfo, SCOPE: token.colorWarning, EXCLUDED: token.colorError };
  const scale = (factor: number) => {
    if (!measured) return;
    const current = zoom ?? (surface.current?.getBoundingClientRect().width || measured.width) / measured.width;
    setZoom(Math.max(0.1, Math.min(8, current * factor)));
  };
  return <>
    {(url || contentType === 'application/pdf') && <Space wrap className="file-parse-diagnostics-zoom" aria-label="原文缩放">
      <Button size="small" aria-label="缩小原文" disabled={!measured || zoom === 0.1} onClick={() => scale(0.8)}>缩小</Button>
      <Button size="small" aria-label="放大原文" disabled={!measured || zoom === 8} onClick={() => scale(1.25)}>放大</Button>
      <Button size="small" disabled={!measured} onClick={() => setZoom(1)}>原始尺寸</Button>
      <Button size="small" onClick={() => setZoom(null)}>适应宽度</Button>
      <Typography.Text type="secondary">{zoom === null ? '适应宽度' : `${Math.round(zoom * 100)}%`}</Typography.Text>
    </Space>}
    <div className="file-parse-diagnostics-scroll"><div ref={surface} className="file-parse-diagnostics-surface" data-scaled={zoom !== null} style={zoom !== null && measured ? { width: measured.width * zoom, maxWidth: 'none' } : undefined}>
      {url && <img src={url} alt="受保护诊断正文" onLoad={event => onMeasured({ width: event.currentTarget.naturalWidth, height: event.currentTarget.naturalHeight })} onError={() => onError('IMAGE_DECODE_FAILED')} />}
      {contentType === 'application/pdf' && <PdfMedia blob={response.blob} view={view} onMeasured={onMeasured} onError={onError} />}
      {drawable.length > 0 && <svg className="file-parse-diagnostics-overlay" data-interactive={Boolean(onSelectEntries)} viewBox="0 0 1 1" preserveAspectRatio="none" role={onSelectEntries ? 'group' : 'img'} aria-label="证据图层">
        {drawable.map(({ entry, polygon }, index) => <polygon key={index} data-layer={entry.layer} points={polygon.map(point => `${point.x},${point.y}`).join(' ')} fill={colors[entry.layer]} fillOpacity={selectedEntry === entry ? 0.2 : 0.08} stroke={colors[entry.layer]} strokeWidth={selectedEntry === entry ? 3 : 2} strokeDasharray={diagnosticLayerLines[entry.layer]} vectorEffect="non-scaling-stroke"
          role={onSelectEntries ? 'button' : undefined} tabIndex={onSelectEntries ? 0 : undefined} aria-label={onSelectEntries ? `选择证据 ${index + 1} ${diagnosticLayerLabels[entry.layer]} ${entry.target} ${entry.reason} ${entry.state}` : undefined}
          onClick={onSelectEntries ? event => {
            const bounds = event.currentTarget.ownerSVGElement?.getBoundingClientRect();
            if (!bounds?.width || !bounds.height) { onSelectEntries([entry]); return; }
            const point = { x: (event.clientX - bounds.left) / bounds.width, y: (event.clientY - bounds.top) / bounds.height };
            const hits = drawable.filter(item => insidePolygon(point, item.polygon)).map(item => item.entry);
            onSelectEntries(hits.length ? hits : [entry]);
          } : undefined} onKeyDown={onSelectEntries ? event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); onSelectEntries([entry]); } } : undefined}><title>{diagnosticLayerLabels[entry.layer]} · {entry.target} · {entry.reason} · {entry.state}</title></polygon>)}
      </svg>}
    </div></div>
    {error && <Alert type="error" message={error} action={<Button onClick={onRetry}>重新读取正文</Button>} />}
    {reasons.map(reason => <Alert key={reason} type="warning" message={`证据不可定位：${reason}`} />)}
    {text !== undefined && <><Alert type="info" message="文本正文没有可验证的页面几何；以下保留原始数值和文本。" /><pre className="file-parse-diagnostics-literal">{text}</pre></>}
    {!['image/png', 'image/jpeg', 'image/webp', 'application/pdf', 'text/plain', 'application/json', 'text/csv'].includes(contentType) && <Alert type="warning" message={`不支持的正文格式：${contentType || '未声明'}`} />}
  </>;
}
function insidePolygon(point: { x: number; y: number }, polygon: Array<{ x: number; y: number }>) {
  let inside = false;
  for (let index = 0, previous = polygon.length - 1; index < polygon.length; previous = index++) {
    const a = polygon[index], b = polygon[previous];
    if ((a.y > point.y) !== (b.y > point.y) && point.x < (b.x - a.x) * (point.y - a.y) / (b.y - a.y) + a.x) inside = !inside;
  }
  return inside;
}
function PdfMedia({ blob, view, onMeasured, onError }: { blob: Blob; view: DiagnosticView; onMeasured: (size: { width: number; height: number }) => void; onError: (error: string) => void }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const controller = new AbortController(); let document: PdfDocumentHandle | undefined;
    void (async () => {
      if (view.pageIndex === null || !Number.isSafeInteger(view.pageIndex) || view.pageIndex < 0) throw new Error('PDF_PAGE_IDENTITY_UNAVAILABLE');
      const { loadPdfBytesDocument } = await import('../../../shared/pdf/pdfJsAdapter');
      document = await loadPdfBytesDocument(new Uint8Array(await blob.arrayBuffer()), controller.signal);
      if (controller.signal.aborted) { await document.destroy(); return; }
      // Backend PDF page indices are zero-based; pdf.js getPage uses one-based page numbers.
      if (view.pageIndex >= document.pageCount) throw new Error('PDF_PAGE_IDENTITY_MISMATCH');
      const page = await document.getPage(view.pageIndex + 1);
      const natural = page.getViewport(1);
      if (!view.width || !view.height || !Number.isFinite(natural.width) || natural.width <= 0) throw new Error('PDF_DIMENSIONS_UNAVAILABLE');
      const scale = view.width / natural.width;
      // Native PDFBox raster dimensions are rounded to pixels; allow only that single-pixel raster rounding.
      if (Math.abs(natural.height * scale - view.height) > 1) throw new Error('PDF_BODY_DIMENSIONS_MISMATCH');
      const viewport = page.getViewport(scale);
      if (controller.signal.aborted || !canvas.current) return;
      canvas.current.width = view.width; canvas.current.height = view.height;
      await page.render(canvas.current, viewport, controller.signal);
      if (!controller.signal.aborted) onMeasured({ width: view.width, height: view.height });
    })().catch(error => { if (!controller.signal.aborted) onError(goldenError(error)); });
    return () => { controller.abort(); void document?.destroy(); };
  }, [blob, view, onMeasured, onError]);
  return <canvas ref={canvas} aria-label={`PDF 原页索引 ${view.pageIndex ?? '未知'} 正文`} />;
}
