import { strFromU8, strToU8, unzipSync, zipSync, type Unzipped } from 'fflate';
import { contentDigest, type Fields, MockFailure } from './runtime';
import { worksheetXml, type Sheet } from './workbook';
import { datasetResult } from './biFixtures';
import {
  literalEntry,
  schemaEntryErrors
} from '../../../packages/platform-console/src/shared/ui/JsonEditor/jsonSchemaEditorModel';

const bookPath = 'xl/workbook.xml';
const relsPath = 'xl/_rels/workbook.xml.rels';
const contentPath = '[Content_Types].xml';
const rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const metadata = '_exchange_meta';

function invalid(code: string, message: string): never {
  throw new MockFailure(message, 400, 'EXCHANGE_SPREADSHEET_' + code);
}
function unreadable(): never {
  invalid('UNSUPPORTED_FORMAT', '无法打开工作簿，请选择有效的 .xlsx 文件');
}

// This preview only reads cell values. Never follow external relationships or evaluate formulas.
async function unpack(file: Blob) {
  const tooLarge = () => invalid('ZIP_BOMB', '工作簿超出可处理范围');
  if (file.size > 100 * 1024 * 1024) tooLarge();
  let size = 0;
  let entries = 0;
  try {
    return unzipSync(new Uint8Array(await file.arrayBuffer()), {
      filter(entry) {
        size += entry.originalSize;
        if (++entries > 5000 || size > 500 * 1024 * 1024 || entry.originalSize > Math.max(1, entry.size) * 10000)
          tooLarge();
        if (/vbaproject\.bin$/i.test(entry.name)) invalid('MACRO_NOT_ALLOWED', '模板不能包含宏');
        if (/^xl\/externallinks\//i.test(entry.name)) invalid('EXTERNAL_LINK_NOT_ALLOWED', '模板不能包含外部链接');
        if (entry.name.startsWith('/') || entry.name.split('/').includes('..')) unreadable();
        return !entry.name.endsWith('/');
      }
    });
  } catch (error) {
    if (error instanceof MockFailure) throw error;
    unreadable();
  }
}

function xml(archive: Unzipped, path: string) {
  if (!archive[path]) unreadable();
  const text = strFromU8(archive[path]);
  if (/<!DOCTYPE|<!ENTITY/i.test(text)) unreadable();
  const doc = new DOMParser().parseFromString(text, 'application/xml');
  if (doc.getElementsByTagName('parsererror').length) unreadable();
  return doc;
}
const nodes = (parent: Document | Element, tag: string) => Array.from(parent.getElementsByTagNameNS('*', tag));

export function workbookLayout(version: Fields) {
  const value = version.definition as Fields;
  const sheet =
    value?.sheetName ??
    (typeof value?.sheet === 'string' ? value.sheet : (value?.sheet as Fields)?.name) ??
    (version.processingMode === 'DIRECT_WRITE' ? 'Sheet1' : undefined);
  const columns = value?.headers ?? value?.columns;
  const headers: string[] = Array.isArray(columns)
    ? columns.map((c) => (typeof c === 'string' ? c : (c?.header ?? c?.label ?? c?.name)))
    : [];
  const headerRow = Number(value?.headerRowNumber ?? 1);
  const maxColumns = Number(value?.maxColumns ?? Math.max(256, headers.length));
  if (
    typeof sheet !== 'string' ||
    !sheet.trim() ||
    !headers.length ||
    headers.some((name) => typeof name !== 'string' || !name.trim()) ||
    !Number.isInteger(headerRow) ||
    headerRow < 1 ||
    !Number.isInteger(maxColumns) ||
    maxColumns < 1
  )
    throw new MockFailure('请在模板配置中填写工作表名称和表头，并检查表头行号和列数');
  return { sheet, headers, headerRow, maxColumns };
}

function readRows(sheet: Document, shared: string[], maxColumns: number) {
  if (nodes(sheet, 'f').length) invalid('FORMULA_NOT_ALLOWED', '导入工作簿不能包含公式');
  return nodes(sheet, 'row').map((row, index) => {
    const cells: string[] = [];
    for (const cell of nodes(row, 'c')) {
      const ref = cell.getAttribute('r')?.match(/^[A-Z]+/)?.[0];
      const column = ref ? [...ref].reduce((n, c) => n * 26 + c.charCodeAt(0) - 64, 0) - 1 : cells.length;
      if (column >= maxColumns) invalid('COLUMN_LIMIT_EXCEEDED', '工作表列数超出模板限制');
      const value = cell.textContent ?? '';
      cells[column] = cell.getAttribute('t') === 's' ? (shared[Number(value)] ?? '') : value.trim();
      if (cells[column].length > 32767) invalid('TEXT_LIMIT_EXCEEDED', '单元格文本超出长度限制');
    }
    while (cells.length && !cells[cells.length - 1]) cells.pop();
    return { number: Number(row.getAttribute('r') ?? index + 1), cells };
  });
}

async function inspect(file: Blob, version: Fields) {
  const { sheet, headers, headerRow, maxColumns } = workbookLayout(version);
  const archive = await unpack(file);
  const book = xml(archive, bookPath);
  const relations = xml(archive, relsPath);
  const types = xml(archive, contentPath);
  const sheets = nodes(book, 'sheet');
  const data = sheets.find((s) => s.getAttribute('name') === sheet);
  const meta = sheets.find((s) => s.getAttribute('name') === metadata);
  const mismatch = () => invalid('SHEET_MISMATCH', '工作表与模板配置不一致');
  if (
    !data ||
    ['hidden', 'veryHidden'].includes(data.getAttribute('state') ?? '') ||
    sheets.some((s) => s !== data && s !== meta) ||
    (meta && meta.getAttribute('state') !== 'veryHidden')
  )
    return mismatch();
  const refs = nodes(relations, 'Relationship');
  if (refs.some((r) => r.getAttribute('TargetMode') === 'External'))
    invalid('EXTERNAL_LINK_NOT_ALLOWED', '模板不能包含外部链接');
  function target(node: Element) {
    const id = node.getAttributeNS(rel, 'id');
    const path = refs.find((r) => r.getAttribute('Id') === id)?.getAttribute('Target');
    if (!path) return mismatch();
    const name = path.startsWith('/') ? path.slice(1) : 'xl/' + path;
    if (!archive[name] || !name.startsWith('xl/worksheets/')) return mismatch();
    return name;
  }
  const shared = archive['xl/sharedStrings.xml']
    ? nodes(xml(archive, 'xl/sharedStrings.xml'), 'si').map((c) => c.textContent ?? '')
    : [];
  const rows = readRows(xml(archive, target(data)), shared, maxColumns);
  const header = rows.find((row) => row.number === headerRow)?.cells;
  if (!header || header.length !== headers.length || headers.some((label, i) => label !== header[i]))
    invalid('HEADER_MISMATCH', '工作表表头与模板配置不一致');
  const count = rows.filter((row) => row.number > headerRow && row.cells.length).length;
  if (count > Number(version.maxRows)) invalid('ROW_LIMIT_EXCEEDED', '数据行数超过模板上限');
  return { archive, book, relations, types, data, shared, count, metaPath: meta ? target(meta) : undefined };
}

async function stamp(code: string, version: Fields) {
  // A new physical file reference must not invalidate the embedded layout stamp.
  const digest = await contentDigest([
    version.source,
    version.processingMode,
    version.queryVersionId,
    version.importHandlerCode,
    version.importCommitMode,
    version.importExecutionMode,
    version.definition,
    version.maxRows,
    version.timeoutSeconds
  ]);
  return { templateCode: code, version: String(version.versionId), contentDigest: digest };
}

// Preserve the uploaded workbook's data and styling. Only add or replace its version stamp.
export async function sealWorkbook(file: Blob, code: string, version: Fields) {
  const { archive, book, relations, types, data, metaPath } = await inspect(file, version);
  if (version.processingMode !== 'STRICT_TEMPLATE') return file;
  const path = metaPath ?? 'xl/worksheets/exchange-meta.xml';
  if (!metaPath) {
    const add = (root: Element, tag: string, attributes: Record<string, string>) => {
      const node = root.ownerDocument.createElementNS(root.namespaceURI, tag);
      for (const [key, value] of Object.entries(attributes)) node.setAttribute(key, value);
      root.appendChild(node);
      return node;
    };
    const id = 'rId-' + crypto.randomUUID();
    const sheet = add(data.parentElement!, 'sheet', {
      name: metadata,
      sheetId: data.getAttribute('sheetId') === '1' ? '2' : '1',
      state: 'veryHidden'
    });
    sheet.setAttributeNS(rel, 'r:id', id);
    add(relations.documentElement, 'Relationship', { Id: id, Type: rel + '/worksheet', Target: path.slice(3) });
    add(types.documentElement, 'Override', {
      PartName: '/' + path,
      ContentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml'
    });
    const encode = (doc: Document) => strToU8(new XMLSerializer().serializeToString(doc));
    archive[bookPath] = encode(book);
    archive[relsPath] = encode(relations);
    archive[contentPath] = encode(types);
  }
  archive[path] = strToU8(worksheetXml(Object.entries(await stamp(code, version))));
  return new Blob([zipSync(archive)], { type: file.type });
}

export async function validateSource(file: Blob, code: string, version: Fields) {
  const { archive, shared, count, metaPath } = await inspect(file, version);
  if (!metaPath) invalid('METADATA_MISSING', '缺少严格模板版本信息，请下载发布的模板并填写');
  const values = new Map(readRows(xml(archive, metaPath), shared, 256).map(({ cells }) => [cells[0], cells[1]]));
  if (Object.entries(await stamp(code, version)).some(([key, value]) => values.get(key) !== value))
    invalid('METADATA_MISMATCH', '工作簿与发布的模板版本不一致');
  return count;
}

export function exportSheet(version: Fields, query: Fields, parameters: Fields): Sheet {
  const { sheet, headers } = workbookLayout(version);
  const schema = query.parameterSchema as { properties?: Fields; required?: string[] };
  const names = Object.keys(schema.properties ?? {});
  if (Object.keys(parameters).some((key) => !names.includes(key))) throw new MockFailure('导出参数未在查询中声明');
  const [issue] = schemaEntryErrors(schema, literalEntry(parameters), '导出参数');
  if (issue) throw new MockFailure(issue);
  const maxRows = Math.min(Number(query.maxRows), Number(version.maxRows));
  const { columns, rows } = datasetResult(
    {
      parameterSchemaSnapshot: JSON.stringify(schema),
      outputSchemaSnapshot: JSON.stringify(query.outputSchema),
      // Like the JDBC executor, read one extra row so an oversized export cannot look complete.
      maxRows: maxRows + 1,
      bindings: names.map((name) => ({ name, required: schema.required?.includes(name), value: parameters[name] }))
    },
    {}
  );
  if (rows.length > maxRows)
    throw new MockFailure('导出结果超过最大行数 ' + maxRows, 400, 'EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED');
  if (headers.some((header) => !columns.includes(header)))
    throw new MockFailure('模板表头不匹配当前查询输出', 400, 'EXCHANGE_EXPORT_HEADERS_INVALID');
  const values = rows.map((row) =>
    headers.map((header) => {
      const value = row.values[header].value;
      return typeof value === 'number' ? value : String(value ?? '');
    })
  );
  return { title: sheet, rows: [headers, ...values] };
}
