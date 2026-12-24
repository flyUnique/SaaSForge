import { MockFailure, type DemoRequest } from './runtime';

export function createFilesDemo() {
  const files = new Map<string, { name: string; create: () => Promise<Blob>; url?: string; type?: string }>();
  function add(code: string, name: string, create: () => Promise<Blob>) {
    const previous = files.get(code);
    if (previous?.url) URL.revokeObjectURL(previous.url);
    files.set(code, { name, create });
  }
  function handle({ path, method, body }: DemoRequest) {
    const match = path.match(/^\/files\/([^/]+)\/access-urls$/);
    if (!match || method !== 'POST') return undefined;
    const fileCode = decodeURIComponent(match[1]);
    const entry = files.get(fileCode);
    if (!entry) throw new MockFailure('未找到演示文件', 404);
    async function access(file: NonNullable<typeof entry>) {
      if (!file.url) {
        const blob = await file.create();
        if (files.get(fileCode) !== file) throw new MockFailure('演示文件已过期', 410);
        file.url ??= URL.createObjectURL(blob);
        file.type = blob.type;
      }
      return {
        fileCode,
        url: file.url,
        action: body.action,
        method: 'GET',
        headers: {},
        contentType: file.type,
        filename: file.name,
        expiresAt: new Date(Date.now() + 600000).toISOString()
      };
    }
    return access(entry);
  }
  function close() {
    for (const file of files.values()) if (file.url) URL.revokeObjectURL(file.url);
    files.clear();
  }
  return { add, handle, close };
}
