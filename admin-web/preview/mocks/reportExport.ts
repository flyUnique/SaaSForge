import { strToU8, zipSync } from 'fflate';
import { PDFDocument } from 'pdf-lib';
import type { ReportDefinitionPayload } from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import { projectSnapshotToWorkbook } from '../../../packages/platform-console/src/features/reporting/viewer/snapshotWorkbookProjection';
import type {
  ReportExportFormat,
  ReportSnapshotView
} from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';

const escapeXml = (value: string) =>
  value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
type Sheet = { title: string; rows: (string | number)[][] };

function columnName(index: number): string {
  return (index < 26 ? '' : columnName(Math.floor(index / 26) - 1)) + String.fromCharCode(65 + (index % 26));
}

export function workbook(sheets: Sheet[]) {
  const formats = 'http://schemas.openxmlformats.org/';
  const office = formats + 'officeDocument/2006/relationships';
  const rels = formats + 'package/2006/relationships';
  const main = formats + 'spreadsheetml/2006/main';
  const content = 'application/vnd.openxmlformats-officedocument.spreadsheetml.';
  const files: Record<string, Uint8Array> = {};
  const xml = (name: string, value: string) => {
    files[name] = strToU8('<?xml version="1.0" encoding="UTF-8"?>' + value);
  };
  xml(
    '[Content_Types].xml',
    `<Types xmlns="${formats}package/2006/content-types">
    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
    <Default Extension="xml" ContentType="application/xml"/>
    <Override PartName="/xl/workbook.xml" ContentType="${content}sheet.main+xml"/>
    ${sheets.map((_, i) => `<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="${content}worksheet+xml"/>`).join('')}</Types>`
  );
  xml(
    '_rels/.rels',
    `<Relationships xmlns="${rels}"><Relationship Id="rId1" Type="${office}/officeDocument" Target="xl/workbook.xml"/></Relationships>`
  );
  xml(
    'xl/workbook.xml',
    `<workbook xmlns="${main}" xmlns:r="${office}"><sheets>${sheets
      .map(({ title }, i) => `<sheet name="${escapeXml(title)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`)
      .join('')}</sheets></workbook>`
  );
  xml(
    'xl/_rels/workbook.xml.rels',
    `<Relationships xmlns="${rels}">${sheets
      .map(
        (_, i) => `<Relationship Id="rId${i + 1}" Type="${office}/worksheet" Target="worksheets/sheet${i + 1}.xml"/>`
      )
      .join('')}</Relationships>`
  );
  sheets.forEach(({ rows }, i) => {
    const data = rows
      .map(
        (row, r) =>
          `<row r="${r + 1}">${row
            .map((value, c) => {
              const ref = columnName(c) + (r + 1);
              // Text cells stay literal even if a preview starts with a formula character.
              return typeof value === 'number'
                ? `<c r="${ref}"><v>${value}</v></c>`
                : `<c r="${ref}" t="inlineStr"><is><t>${escapeXml(value)}</t></is></c>`;
            })
            .join('')}</row>`
      )
      .join('');
    xml(
      'xl/worksheets/sheet' + (i + 1) + '.xml',
      `<worksheet xmlns="${main}"><sheetData>${data}</sheetData></worksheet>`
    );
  });
  return new Blob([zipSync(files)], { type: content + 'sheet' });
}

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
  const sheets = projectSnapshotToWorkbook(definition.workbook, snapshot).sheets.map((sheet) => {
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
  if (format === 'XLSX') return workbook(sheets);
  if (format === 'PNG') return render(sheets[0]);
  const pdf = await PDFDocument.create();
  for (const sheet of sheets) {
    const image = await pdf.embedPng(await (await render(sheet)).arrayBuffer());
    const { width, height } = image.scale(0.5);
    pdf.addPage([width, height]).drawImage(image, { width, height });
  }
  return new Blob([await pdf.save()], { type: 'application/pdf' });
}
