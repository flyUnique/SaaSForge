import { workspacePath } from '../../../packages/platform-console/src/features/sandbox-management/sandboxInteractionValidation';
import {
  decodeSandboxBytes,
  encodeSandboxBytes
} from '../../../packages/platform-console/src/features/sandbox-management/sandboxOutput';
import { checksum, MockFailure, type Fields } from './runtime';

const encoder = new TextEncoder();
const missing = () => new MockFailure('sandbox file does not exist', 404, 'SANDBOX_FILE_NOT_FOUND');
const exists = () => new MockFailure('sandbox target already exists', 409, 'SANDBOX_FILE_EXISTS');
const failed = () => new MockFailure('sandbox file operation failed', 409, 'SANDBOX_FILE_OPERATION_FAILED');
const digest = async (bytes: Uint8Array) => 'sha256:' + (await checksum(bytes.slice().buffer));
function pathOf(value: unknown) {
  const path = typeof value === 'string' ? workspacePath(value) : undefined;
  if (!path) throw new MockFailure('请输入规范的工作区相对路径');
  return path;
}

// Each sandbox owns an independent in-memory tree. Null marks a directory, including the workspace root.
export function createSandboxFiles() {
  const files = new Map<string, Uint8Array | null>([
    ['.', null],
    ['README.txt', encoder.encode('沙箱演示工作区\n')]
  ]);
  function parents(path: string, create: boolean) {
    const parts = path.split('/');
    let prefix = '';
    for (const part of parts.slice(0, -1)) {
      prefix = prefix ? prefix + '/' + part : part;
      if (!files.has(prefix)) {
        if (!create) throw missing();
        files.set(prefix, null);
      }
      if (files.get(prefix) !== null) throw failed();
    }
  }
  const empty = { kind: 'EMPTY', payload: {} };
  const entry = (path: string, data: Uint8Array | null) => ({
    path,
    directory: data === null,
    sizeBytes: String(data?.length ?? 0)
  });

  return async function file(body: Fields): Promise<{ kind: string; payload: Fields }> {
    const path = pathOf(body.path);
    const action = body.action;
    const current = files.get(path);
    if (action === 'MKDIR') {
      if (current !== undefined && !(body.recursive && current === null)) throw exists();
      parents(path, body.recursive === true);
      files.set(path, null);
      return empty;
    }
    if (action === 'WRITE') {
      if (current === null) throw failed();
      const data = decodeSandboxBytes(String(body.bytesBase64));
      if (body.finalDigest && body.finalDigest !== (await digest(data)))
        throw new MockFailure('sandbox file digest mismatch', 409, 'SANDBOX_FILE_DIGEST_MISMATCH');
      parents(path, true);
      files.set(path, data);
      return empty;
    }
    if (current === undefined) {
      if (action === 'REMOVE') {
        parents(path, false);
        return empty;
      }
      throw missing();
    }
    if (action === 'LIST') {
      if (current !== null) throw failed();
      const prefix = path === '.' ? '' : path + '/';
      const items = [...files.keys()]
        .filter((name) => name !== '.' && name.startsWith(prefix) && !name.slice(prefix.length).includes('/'))
        .sort()
        .slice(0, 100)
        .map((name) => entry(name, files.get(name)!));
      return { kind: 'LIST', payload: { itemKind: 'FILE_ENTRY', items } };
    }
    if (action === 'STAT')
      return {
        kind: 'FILE_STAT',
        payload: { ...entry(path, current), digest: await digest(current ?? encoder.encode(path)) }
      };
    if (action === 'READ') {
      if (!current) throw failed();
      const offset = Number(body.offset ?? 0);
      const bytes = current.subarray(offset, offset + Number(body.maxBytes ?? 65536));
      return {
        kind: 'FILE_READ',
        payload: {
          offset: String(body.offset ?? 0),
          bytesBase64: encodeSandboxBytes(bytes),
          eof: offset + bytes.length >= current.length,
          chunkDigest: await digest(bytes)
        }
      };
    }
    if (path === '.') throw failed();
    const tree = [...files].filter(([name]) => name === path || name.startsWith(path + '/'));
    if (action === 'MOVE') {
      const target = pathOf(body.targetPath);
      if (files.has(target)) throw exists();
      if (target.startsWith(path + '/')) throw failed();
      parents(target, true);
      for (const [name, value] of tree) files.set(target + name.slice(path.length), value);
    } else if (action !== 'REMOVE' || (tree.length > 1 && !body.recursive)) throw failed();
    for (const [name] of tree) files.delete(name);
    return empty;
  };
}
