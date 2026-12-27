import type { Sheet } from './workbook';
import { reportXlsx } from './reportXlsx';
import { PDFDocument } from 'pdf-lib';
import type { ReportDefinitionPayload } from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import { projectSnapshotToWorkbook } from '../../../packages/platform-console/src/features/reporting/viewer/snapshotWorkbookProjection';
import type {
  ReportExportFormat,
  ReportSnapshotView
} from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';

function render(sheet: Sheet) {
  const canvas = document.createElement('canvas');
  const columns = Math.max(4, ...sheet.rows.map((row) => row.length));
  const width = columns * 172 + 56;
  const height = 96 + sheet.rows.length * 36;
  canvas.width = width * 2;
  canvas.height = height * 2;
  const g = canvas.getContext('2d')!;
  g.scale(2, 2);
  g.fillStyle = '#ffffff';
  g.fillRect(0, 0, width, height);
  g.fillStyle = '#182e51';
  g.font = 'bold 19px sans-serif';
  g.fillText(sheet.title, 28, 42);
  sheet.rows.forEach((row, i) => {
    const y = 64 + i * 36;
    g.fillStyle = i === 0 ? '#e4eeff' : i % 2 ? '#ffffff' : '#f4f7fb';
    g.fillRect(28, y, width - 56, 36);
    g.font = (i === 0 ? 'bold ' : '') + '14px sans-serif';
    g.fillStyle = '#253653';
    row.forEach((value, c) => g.fillText(String(value), 40 + c * 172, y + 23, 150));
  });
  return new Promise<Blob>((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('导出失败'))))
  );
}

export async function exportReport(
  format: ReportExportFormat,
  definition: ReportDefinitionPayload,
  snapshot: ReportSnapshotView
) {
  const { sheets: projected } = projectSnapshotToWorkbook(definition.workbook, snapshot);
  if (format === 'XLSX') return reportXlsx(projected);
  const sheets = projected.map((sheet) => {
    const rows: Sheet['rows'] = [];
    for (const { displayRowIndex, cells } of sheet.rows) {
      const row: (string | number)[] = [];
      for (const { columnIndex, value, style } of cells) {
        if (!value || !style.visible) continue;
        const display = value.type === 'ERROR' ? value.message : value.type === 'NULL' ? '' : value.value;
        row[columnIndex] = typeof display === 'number' ? display : String(display);
      }
      rows[displayRowIndex] = row;
    }
    return { title: sheet.title, rows };
  });
  if (format === 'PNG') return render(sheets[0]);
  const pdf = await PDFDocument.create();
  for (const sheet of sheets) {
    const image = await pdf.embedPng(await (await render(sheet)).arrayBuffer());
    const { width, height } = image.scale(0.5);
    pdf.addPage([width, height]).drawImage(image, { width, height });
  }
  return new Blob([await pdf.save()], { type: 'application/pdf' });
}
