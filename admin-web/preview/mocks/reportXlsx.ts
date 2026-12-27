import type { ReportCellStyle } from '../../../packages/platform-console/src/entities/reporting/definitionTypes';
import type {
  ProjectedCell,
  ProjectedSheet
} from '../../../packages/platform-console/src/features/reporting/viewer/snapshotWorkbookProjection';
import { columnName, escapeXml, spreadsheetNamespace, xlsxPackage } from './workbook';

// Match the indexed colours used by FesodSpreadsheetAdapter for report workbooks.
const fills = { GRAY: 22, BLUE: 48, GREEN: 42, YELLOW: 13, RED: 10 };
const defaultFont = '<font><sz val="11"/><name val="Calibri"/></font>';
const noBorder = '<border><left/><right/><top/><bottom/><diagonal/></border>';

function border(edge: string, style: ReportCellStyle['border']) {
  return style === 'NONE' ? '<' + edge + '/>' : '<' + edge + ' style="' + style.toLowerCase() + '"/>';
}

// Excel indexes fonts, fills, borders, formats and cell styles separately.
// Reuse each record across sheets and every expanded row of a repeat region.
function records(name: string, initial: string[] = []) {
  const indices = new Map(initial.map((xml, index) => [xml, index]));
  return {
    add(xml: string) {
      const id = indices.get(xml) ?? indices.size;
      indices.set(xml, id);
      return id;
    },
    xml(render: (value: string, id: number) => string = (value) => value) {
      return (
        '<' + name + ' count="' + indices.size + '">' + [...indices.keys()].map(render).join('') + '</' + name + '>'
      );
    }
  };
}

function workbookStyles() {
  const formats = records('numFmts');
  const fonts = records('fonts', [defaultFont]);
  const patterns = records('fills', [
    '<fill><patternFill patternType="none"/></fill>',
    '<fill><patternFill patternType="gray125"/></fill>'
  ]);
  const borders = records('borders', [noBorder]);
  const normal = '<xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>';
  const styles = records('cellXfs', [normal]);

  function index(style: ReportCellStyle) {
    const format = style.numberFormat ?? style.dateFormat;
    const numFmtId = format ? 164 + formats.add(format) : 0;
    const font = [
      '<font>',
      style.bold ? '<b/>' : '',
      style.italic ? '<i/>' : '',
      '<sz val="' + (style.fontSize ?? 11) + '"/>',
      style.fontColor ? '<color rgb="FF' + escapeXml(style.fontColor.slice(1).toUpperCase()) + '"/>' : '',
      '<name val="Calibri"/></font>'
    ].join('');
    const fontId = fonts.add(font);
    const fillId =
      style.fill === 'NONE'
        ? 0
        : patterns.add(
            '<fill><patternFill patternType="solid"><fgColor indexed="' +
              fills[style.fill] +
              '"/><bgColor indexed="64"/></patternFill></fill>'
          );
    const borderId = borders.add(
      '<border>' +
        border('left', style.borderLeft ?? style.border) +
        border('right', style.borderRight ?? style.border) +
        border('top', style.borderTop ?? style.border) +
        border('bottom', style.borderBottom ?? style.border) +
        '<diagonal/></border>'
    );
    const vertical = style.verticalAlignment === 'MIDDLE' ? 'center' : style.verticalAlignment.toLowerCase();
    return styles.add(
      `<xf numFmtId="${numFmtId}" fontId="${fontId}" fillId="${fillId}" borderId="${borderId}" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyNumberFormat="1" applyAlignment="1"><alignment horizontal="${style.horizontalAlignment.toLowerCase()}" vertical="${vertical}"/></xf>`
    );
  }

  function xml() {
    return (
      '<styleSheet xmlns="' +
      spreadsheetNamespace +
      '">' +
      formats.xml((format, id) => '<numFmt numFmtId="' + (164 + id) + '" formatCode="' + escapeXml(format) + '"/>') +
      fonts.xml() +
      patterns.xml() +
      borders.xml() +
      '<cellStyleXfs count="1">' +
      normal +
      '</cellStyleXfs>' +
      styles.xml() +
      '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>'
    );
  }
  return { index, xml };
}

function cellXml({ columnIndex, value, style }: ProjectedCell, row: number, styleId: number) {
  const start = '<c r="' + columnName(columnIndex) + row + '" s="' + styleId + '"';
  if (!style.visible || !value || value.type === 'NULL' || value.type === 'ERROR') return start + '/>';
  switch (value.type) {
    case 'TEXT':
      return start + ' t="inlineStr"><is><t xml:space="preserve">' + escapeXml(value.value) + '</t></is></c>';
    case 'BOOLEAN':
      return start + ' t="b"><v>' + Number(value.value) + '</v></c>';
    case 'NUMBER':
      return start + '><v>' + Number(value.value) + '</v></c>';
    case 'DATE':
    case 'DATETIME': {
      const days = (Date.parse(value.value) - Date.UTC(1899, 11, 31)) / 86400000;
      // The Excel 1900 calendar includes a fictitious 29 February.
      return start + '><v>' + (days >= 60 ? days + 1 : days) + '</v></c>';
    }
  }
}

export function reportXlsx(sheets: ProjectedSheet[]) {
  const styles = workbookStyles();
  const parts = sheets.map((sheet) => {
    const cols = Object.entries(sheet.columnWidths).map(([key, pixels]) => {
      const column = Number(key) + 1;
      const width = Math.min(255 * 256, Math.max(1, Math.round((pixels * 256) / 7))) / 256;
      return `<col min="${column}" max="${column}" width="${width}" customWidth="1"/>`;
    });
    const rows = sheet.rows.map(({ displayRowIndex, height, cells }) => {
      const row = displayRowIndex + 1;
      const size = height == null ? '' : ' ht="' + height + '" customHeight="1"';
      return (
        '<row r="' +
        row +
        '"' +
        size +
        '>' +
        cells.map((cell) => cellXml(cell, row, styles.index(cell.style))).join('') +
        '</row>'
      );
    });
    const merges = sheet.mergedRanges.map(
      (range) =>
        '<mergeCell ref="' +
        columnName(range.startColumnIndex) +
        (range.startRowIndex + 1) +
        ':' +
        columnName(range.endColumnIndex) +
        (range.endRowIndex + 1) +
        '"/>'
    );
    const xml =
      '<worksheet xmlns="' +
      spreadsheetNamespace +
      '">' +
      (cols.length ? '<cols>' + cols.join('') + '</cols>' : '') +
      '<sheetData>' +
      rows.join('') +
      '</sheetData>' +
      (merges.length ? '<mergeCells count="' + merges.length + '">' + merges.join('') + '</mergeCells>' : '') +
      '</worksheet>';
    return { title: sheet.title, xml };
  });
  return xlsxPackage(parts, styles.xml());
}
