import { strFromU8, strToU8, unzipSync, zipSync } from 'fflate';

export const docx = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';
export function demoDocumentSource(bytes = demoDocumentBytes()) {
  return new File([bytes], '服务协议.docx', { type: docx });
}

export function demoDocumentBytes() {
  const files = {
    '[Content_Types].xml': strToU8(
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="' +
        docx +
        '.main+xml"/></Types>'
    ),
    '_rels/.rels': strToU8(
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="doc" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'
    ),
    'word/document.xml': strToU8(
      '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>服务协议</w:t></w:r></w:p><w:p><w:r><w:t>签约单位：${customerName}</w:t></w:r></w:p></w:body></w:document>'
    )
  };
  return zipSync(files).slice().buffer;
}

export type DocumentSource = { variables: string[]; publicationError?: string };
const unreadable = { variables: [], publicationError: '文档内容无法读取，请替换文件后重新发布' };

async function pdfSource(bytes: ArrayBuffer): Promise<DocumentSource> {
  const { PDFDocument, PDFName } = await import('pdf-lib');
  const pdf = await PDFDocument.load(bytes, { updateMetadata: false });
  // getForm 会在缺少表单时创建一个空的 AcroForm，需要先检查原件。
  if (!pdf.catalog.has(PDFName.of('AcroForm')))
    return { variables: [], publicationError: 'PDF 缺少表单，请替换为带有 AcroForm 的文件' };
  const variables = new Set<string>();
  for (const field of pdf.getForm().getFields()) {
    if (field.isReadOnly()) continue;
    const name = field.getName();
    if (!name.trim() || variables.has(name)) return unreadable;
    variables.add(name);
  }
  return { variables: [...variables].sort() };
}

function children(element: Element, tag: string) {
  return Array.from(element.children).filter((child) => child.localName === tag);
}

// 和 POI 保持一致，先读取同级段落，再进入表格单元格。一个变量可跨越多个 run。
function collectVariables(container: Element, variables: Set<string>) {
  for (const paragraph of children(container, 'p')) {
    const text = Array.from(paragraph.getElementsByTagNameNS('*', 't'), (node) => node.textContent).join('');
    for (const match of text.matchAll(/\$\{([^}]*)\}/g)) {
      if (variables.size >= 200) return;
      const key = match[1].trim();
      if (/^[A-Za-z_][A-Za-z0-9_]{0,127}$/.test(key)) variables.add(key);
    }
  }
  for (const table of children(container, 'tbl')) {
    for (const row of children(table, 'tr')) {
      for (const cell of children(row, 'tc')) collectVariables(cell, variables);
    }
  }
}

function docxSource(bytes: ArrayBuffer): DocumentSource {
  let expanded = 0;
  const files = unzipSync(new Uint8Array(bytes), {
    filter: (entry) => {
      if (!/^word\/(document|header\d*|footer\d*)\.xml$/.test(entry.name)) return false;
      expanded += entry.originalSize;
      if (expanded > 64 * 1024 * 1024) throw new Error('模板正文解压后过大');
      return true;
    }
  });
  const main = 'word/document.xml';
  if (!files[main]) return unreadable;
  const variables = new Set<string>();
  const names = Object.keys(files);
  const parts = [
    main,
    ...names.filter((path) => path.startsWith('word/header')),
    ...names.filter((path) => path.startsWith('word/footer'))
  ];
  for (const path of parts) {
    const raw = strFromU8(files[path]);
    if (/<!DOCTYPE/i.test(raw)) return unreadable;
    const document = new DOMParser().parseFromString(raw, 'application/xml');
    if (document.querySelector('parsererror')) return unreadable;
    const root = document.documentElement;
    const body = path === main ? children(root, 'body')[0] : root;
    if (!body) return unreadable;
    collectVariables(body, variables);
  }
  return { variables: [...variables] };
}

export async function readDocumentSource(bytes: ArrayBuffer, type: string): Promise<DocumentSource> {
  try {
    return type === 'PDF_ACROFORM' ? await pdfSource(bytes) : docxSource(bytes);
  } catch {
    return unreadable;
  }
}
