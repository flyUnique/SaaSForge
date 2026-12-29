import { createShareSession } from './sharing';
import { MockFailure, type DemoRequest } from './runtime';

export type TemplateFile = { name: string; create: () => Promise<Blob> };
type TemplateLookup = (code: string, versionId: string, download: boolean) => TemplateFile | undefined;

type FileBinding = { bizType: string; bizId: string; bizRole: string };

export function createFilesDemo() {
  let template: TemplateLookup | undefined;
  function useTemplates(lookup: TemplateLookup) {
    template = lookup;
  }
  const previews = createShareSession('attachment-');
  const files = new Map<
    string,
    {
      name: string;
      create: () => Promise<Blob>;
      url?: string;
      type?: string;
      templateVersionId?: string;
      previewGrant?: string;
    }
  >();
  function add(code: string, name: string, create: () => Promise<Blob>, templateVersionId?: string) {
    const previous = files.get(code);
    if (previous?.url) URL.revokeObjectURL(previous.url);
    files.set(code, { name, create, templateVersionId });
  }
  const uploads = new Map<string, Record<string, unknown>>();
  function cacheUrl(entry: { url?: string; type?: string }, blob: Blob) {
    entry.type = blob.type;
    return (entry.url ??= URL.createObjectURL(blob));
  }
  function shareAttachment(fileCode: string, blob: Blob, expiresAt: string) {
    const file = files.get(fileCode);
    const token = previews.publish(fileCode, () => {
      if (!file || files.get(fileCode) !== file || Date.parse(expiresAt) <= Date.now())
        throw new MockFailure('附件已过期', 410);
      return blob;
    });
    return new URL('./attachment.html#' + token, location.href).href;
  }
  function resolvePreview(fileCode: string, grant: string) {
    const entry = files.get(fileCode);
    return entry?.previewGrant === grant ? entry.url : undefined;
  }
  function matchingUpload(fileCode: string, binding: FileBinding) {
    const upload = uploads.get(fileCode);
    if (upload?.status === 'AVAILABLE' && Object.entries(binding).every(([key, value]) => upload[key] === value))
      return upload;
  }
  function describeUpload(fileCode: string, binding: FileBinding) {
    const upload = matchingUpload(fileCode, binding);
    if (upload && files.has(fileCode))
      return {
        filename: String(upload.originalFilename),
        contentType: String(upload.contentType),
        sizeBytes: String(upload.sizeBytes)
      };
  }
  async function boundUpload(fileCode: string, binding: FileBinding & { filePurpose: string }) {
    const entry = files.get(fileCode);
    const upload = matchingUpload(fileCode, binding);
    if (!entry || !upload) throw new MockFailure('上传文件与当前业务引用不匹配');
    const blob = await entry.create();
    const read = () => {
      if (files.get(fileCode) !== entry || uploads.get(fileCode) !== upload)
        throw new MockFailure('演示文件已过期', 410);
      return blob;
    };
    const previewUrl = (expiresAt: string) => {
      const source = read();
      cacheUrl(entry, source);
      entry.previewGrant = shareAttachment(fileCode, source, expiresAt);
      return entry.previewGrant;
    };
    return { filename: entry.name, read, previewUrl };
  }
  function handle({ path, method, body, params }: DemoRequest) {
    if (path === '/files/direct-upload' && method === 'POST') {
      const file = body.file;
      if (!(file instanceof File) || !file.size) throw new MockFailure('请选择非空文件');
      const fileCode = 'demo-' + crypto.randomUUID();
      const now = new Date().toISOString();
      const info = {
        ...body,
        file: undefined,
        fileCode,
        originalFilename: file.name,
        contentType: file.type || 'application/octet-stream',
        extension: file.name.split('.').pop(),
        sizeBytes: String(file.size),
        uploadMode: 'DIRECT',
        status: 'AVAILABLE',
        sensitivityLevel: body.sensitivityLevel ?? 'INTERNAL',
        createdAt: now,
        updatedAt: now
      };
      uploads.set(fileCode, info);
      add(fileCode, file.name, async () => file);
      return info;
    }
    if (path === '/files' && method === 'GET')
      return [...uploads.values()].filter((item) =>
        ['bizType', 'bizId', 'bizRole'].every((field) => !params.has(field) || params.get(field) === item[field])
      );
    if (path.startsWith('/files/') && method === 'GET' && !path.slice(7).includes('/')) {
      const asset = uploads.get(decodeURIComponent(path.slice(7)));
      if (!asset) throw new MockFailure('未找到演示文件', 404);
      return asset;
    }
    const match = path.match(/^\/files\/([^/]+)\/access-urls$/);
    if (!match || method !== 'POST') return undefined;
    const fileCode = decodeURIComponent(match[1]);
    // Only sealed workbooks can be resolved across tenants. Each session caches its own download URL.
    if (body.bizType === 'exchange_template_version') {
      const owner = String(body.bizId);
      const workbook = template?.(fileCode, owner, true);
      if (!workbook || body.action !== 'DOWNLOAD') throw new MockFailure('未找到可下载的模板工作簿', 404);
      if (!files.has(fileCode)) add(fileCode, workbook.name, workbook.create, owner);
    }
    const entry = files.get(fileCode);
    if (
      entry?.templateVersionId &&
      (body.bizType !== 'exchange_template_version' || body.bizId !== entry.templateVersionId)
    ) {
      throw new MockFailure('模板工作簿与当前版本不匹配', 404);
    }
    if (!entry) throw new MockFailure('未找到演示文件', 404);
    async function access(file: NonNullable<typeof entry>) {
      const upload = uploads.get(fileCode);
      const expiresAt = new Date(Date.now() + 600000).toISOString();
      if (upload?.bizType === 'IM_ATTACHMENT_DRAFT' && body.action === 'PREVIEW') {
        const blob = await file.create();
        return {
          fileCode,
          action: body.action,
          method: 'GET',
          headers: {},
          filename: file.name,
          contentType: blob.type,
          expiresAt,
          url: shareAttachment(fileCode, blob, expiresAt)
        };
      }
      if (!file.url) {
        const blob = await file.create();
        if (files.get(fileCode) !== file) throw new MockFailure('演示文件已过期', 410);
        cacheUrl(file, blob);
      }
      return {
        fileCode,
        url: file.url,
        action: body.action,
        method: 'GET',
        headers: {},
        contentType: file.type,
        filename: file.name,
        expiresAt
      };
    }
    return access(entry);
  }
  async function templateSource(fileCode: string, versionId: string) {
    const upload = uploads.get(fileCode);
    const entry = files.get(fileCode);
    const sealed = template?.(fileCode, versionId, false);
    if (sealed) return sealed.create();
    if (
      !entry ||
      upload?.bizType !== 'exchange_template_version' ||
      upload.bizId !== versionId ||
      upload.bizRole !== 'EXCHANGE_TEMPLATE_SOURCE'
    )
      throw new MockFailure('模板工作簿与当前版本不匹配');
    return entry.create();
  }
  function discard(bizType: string, bizId: string, fileCode: unknown) {
    for (const [code, entry] of uploads) {
      if ((!fileCode || code === fileCode) && entry.bizType === bizType && entry.bizId === bizId) {
        const url = files.get(code)?.url;
        if (url) URL.revokeObjectURL(url);
        files.delete(code);
        uploads.delete(code);
      }
    }
  }
  function close() {
    for (const file of files.values()) if (file.url) URL.revokeObjectURL(file.url);
    template = undefined;
    previews.close();
    files.clear();
    uploads.clear();
  }
  return { add, handle, close, discard, useTemplates, templateSource, boundUpload, describeUpload, resolvePreview };
}
