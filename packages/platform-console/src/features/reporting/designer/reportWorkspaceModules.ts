import type { SpreadsheetCanvasAdapter } from '../spreadsheet-canvas/SpreadsheetCanvasAdapter';
import type { UniverSpreadsheetCanvasAdapter } from '../spreadsheet-canvas/UniverSpreadsheetCanvasAdapter';

type ReportCanvas = SpreadsheetCanvasAdapter & Pick<UniverSpreadsheetCanvasAdapter, 'freezeFirstRow' | 'getDebugCanvasState'>;

// Vite marks a CSS request as seen before it finishes. A second import must also await that stylesheet.
export function shareReportModuleLoad<T>(load: () => Promise<T>) {
  let pending: Promise<T> | undefined;
  return () => pending ??= load().finally(() => { pending = undefined; });
}

const loadCanvas = shareReportModuleLoad(() => import('../spreadsheet-canvas/UniverSpreadsheetCanvasAdapter'));
const loadPreview = shareReportModuleLoad(() => import('../renderer/ReportRendererHost'));

// Only share the module. Every mounted workbook owns its own native editing session.
export async function createReportCanvas(): Promise<ReportCanvas> {
  const { UniverSpreadsheetCanvasAdapter } = await loadCanvas();
  return new UniverSpreadsheetCanvasAdapter();
}

export function loadReportPreview() {
  return loadPreview();
}
