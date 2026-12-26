import { strToU8, zipSync } from 'fflate';

const escapeXml = (value: string) =>
  value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
export type Sheet = { title: string; rows: (string | number)[][] };

export function csvFile(sheet: Sheet) {
  const escapeCell = (cell: string | number) => {
    const value = String(cell);
    const safe = /^[=+@-]/.test(value) ? "'" + value : value;
    return /[",\n\r]/.test(safe) ? '"' + safe.replace(/"/g, '""') + '"' : safe;
  };
  return new Blob(
    sheet.rows.map((row) => row.map(escapeCell).join(',') + '\n'),
    { type: 'text/csv;charset=utf-8' }
  );
}

function columnName(index: number): string {
  return (index < 26 ? '' : columnName(Math.floor(index / 26) - 1)) + String.fromCharCode(65 + (index % 26));
}

const main = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';

export function worksheetXml(rows: Sheet['rows']) {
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
  return `<worksheet xmlns="${main}"><sheetData>${data}</sheetData></worksheet>`;
}

export function workbook(sheets: Sheet[]) {
  const formats = 'http://schemas.openxmlformats.org/';
  const office = formats + 'officeDocument/2006/relationships';
  const rels = formats + 'package/2006/relationships';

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
    xml('xl/worksheets/sheet' + (i + 1) + '.xml', worksheetXml(rows));
  });
  return new Blob([zipSync(files)], { type: content + 'sheet' });
}
