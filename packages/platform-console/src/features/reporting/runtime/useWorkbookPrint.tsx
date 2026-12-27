import { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { flushSync } from 'react-dom';
import type { ReportWorkbookViewDefinition } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { loadCompleteWorkbook } from '../viewer/loadCompleteWorkbook';
import { WorkbookPrintDocument, type WorkbookPrintAnnotation } from '../viewer/WorkbookPrintDocument';
import type { ReportRuntimeGateway } from './ReportRuntimeGateway';

export function useWorkbookPrint(definition: ReportWorkbookViewDefinition | undefined, snapshot: ReportSnapshotView | undefined,
  gateway: ReportRuntimeGateway, enabled: boolean, annotation?: WorkbookPrintAnnotation) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const current = useRef<AbortController>();
  const printButton = useRef<HTMLButtonElement>(null);
  const surface = useRef<{ frame: HTMLIFrameElement; root: Root }>();
  const dispose = useCallback(() => {
    current.current?.abort(); current.current = undefined; setBusy(false);
    const mounted = surface.current; surface.current = undefined;
    if (mounted) { mounted.root.unmount(); mounted.frame.remove(); }
  }, []);
  useEffect(() => { dispose(); setBusy(false); setError(undefined); return dispose; }, [snapshot, definition, gateway, enabled, annotation?.version, dispose]);
  const print = useCallback(async () => {
    if (!enabled || !definition || !snapshot || busy) return;
    dispose();
    const controller = new AbortController(); current.current = controller;
    setBusy(true); setError(undefined);
    try {
      // Refresh authorization and pin the same historical snapshot before fetching any pages.
      const authorized = await gateway.getSnapshot(snapshot.id);
      controller.signal.throwIfAborted();
      if (authorized.id !== snapshot.id || authorized.reportVersionId !== snapshot.reportVersionId
          || authorized.executionId !== snapshot.executionId) throw new Error('打印快照与当前结果不一致');
      const complete = await loadCompleteWorkbook(definition.workbook, authorized,
        (key, page, size) => gateway.getSnapshotRegion(snapshot.id, key, page, size), controller.signal);
      controller.signal.throwIfAborted();
      const frame = document.createElement('iframe');
      frame.title = '完整工作簿打印'; frame.style.cssText = 'position:fixed;left:-10000px;top:0;width:1120px;height:800px;border:0';
      document.body.appendChild(frame);
      const target = frame.contentDocument;
      if (!target || !frame.contentWindow) { frame.remove(); throw new Error('无法创建打印文档'); }
      const container = target.createElement('div'); target.body.appendChild(container);
      const root = createRoot(container); surface.current = { frame, root };
      flushSync(() => root.render(<WorkbookPrintDocument definition={definition} snapshot={complete} annotation={annotation} />));
      await target.fonts?.ready;
      await new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
      controller.signal.throwIfAborted();
      // Recheck access immediately before invoking the browser print dialog.
      const receipt = await gateway.getSnapshot(snapshot.id);
      controller.signal.throwIfAborted();
      if (receipt.id !== snapshot.id || receipt.reportVersionId !== snapshot.reportVersionId
          || receipt.executionId !== snapshot.executionId) throw new Error('打印授权已变化');
      const previous = document.activeElement;
      frame.contentWindow.addEventListener('afterprint', () => {
        if (current.current !== controller) return;
        dispose();
        const origin = previous instanceof HTMLElement && previous.isConnected && previous !== document.body
          ? previous : printButton.current;
        focusDrawerResult(origin, frame);
      }, { once: true });
      frame.contentWindow.focus(); frame.contentWindow.print();
    } catch (caught) {
      if (!controller.signal.aborted) { setError(caught instanceof Error ? caught.message : '打印准备失败'); dispose(); }
    } finally { if (current.current === controller) setBusy(false); }
  }, [enabled, definition, snapshot, busy, dispose, gateway, annotation]);
  return { print, printButton, busy, error, cancel: () => {
    dispose();
    printButton.current?.focus();
  } };
}
