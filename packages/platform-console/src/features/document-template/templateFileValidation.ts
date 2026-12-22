export const DOCUMENT_TEMPLATE_MAXIMUM_SOURCE_BYTES = 16 * 1024 * 1024;

export function validateDocumentTemplateFile(file: File): string | undefined {
  if (file.size > DOCUMENT_TEMPLATE_MAXIMUM_SOURCE_BYTES) return '文档模板文件不能超过 16 MiB，请压缩文件后重试';
  if (file.size === 0) return '文档模板文件不能为空';
  const name = file.name.toLowerCase();
  const supported = (file.type === 'application/pdf' && name.endsWith('.pdf'))
    || (file.type === 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' && name.endsWith('.docx'));
  return supported ? undefined : '仅支持 DOCX 或 PDF 文件';
}
