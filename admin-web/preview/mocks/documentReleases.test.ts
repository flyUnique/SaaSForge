import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { createDocumentApplication } from './documents';
import { createDocumentReleases } from './documentReleases';
import { createFilesDemo } from './files';

const cleanup: Array<() => void> = [];
afterEach(() => {
  cleanup.splice(0).forEach((close) => close());
  vi.unstubAllGlobals();
});

async function stage(appId = '10', appCode = 'demo') {
  vi.stubGlobal('crypto', webcrypto);
  const app = createDocumentApplication(appId, '101');
  const files = createFilesDemo();
  cleanup.push(files.close);
  const port = createDocumentReleases(app, () => true, files, '102', appCode);
  const key = {
    resourceType: 'DOCUMENT_TEMPLATE',
    metadataScope: 'APP' as const,
    appCode,
    resourceCode: '11:SERVICE_DOC2:v1;'
  };
  const root = { ...key, originDomain: 'metadata', localVersionId: '7101' };
  const { payloadJson, version } = await port.exportVersion(root);
  const ref = { key, originDomain: root.originDomain, version, portableDigest: appCode + '-document' };
  return { app, port, key, root, ref, payloadJson };
}

it('文档候选复制固定来源并重分配映射，应用前不改变生效指针，其他应用同 ID 不可读写', async () => {
  const { app, port, ref, payloadJson, root } = await stage();
  const other = await stage('20', 'studio');
  expect(JSON.parse(payloadJson)).toMatchObject({
    checksumSha256: expect.stringMatching(/^[0-9a-f]{64}$/),
    mappings: [{ mappingCode: 'DEFAULT' }]
  });
  expect(payloadJson).not.toMatch(/"(id|templateId|appId|fileCode|tenantId)"/);
  await expect(other.port.exportVersion(root)).rejects.toThrow('当前应用');
  expect(() => other.port.sealCandidate(ref, payloadJson)).toThrow('当前应用');
  expect(() => port.sealCandidate(ref, payloadJson.replace('默认映射', '覆盖映射'))).toThrow('不一致');
  expect(app.snapshots.size).toBe(1);
  const id = port.sealCandidate(ref, payloadJson);
  expect(port.local(ref).versionId).toBe('7101');
  expect(app.sourceFor(app.snapshots.get(id)!).tenantId).toBe('102');
  expect(app.sourceFor(app.snapshots.get('7101')!).tenantId).toBe('101');
  expect(app.snapshots.get(id)!.mappings[0].id).not.toBe('4201');
  await expect(port.exportVersion({ ...root, localVersionId: id })).rejects.toThrow('没有发布记录');
  const apply = port.publication(ref, payloadJson, [], true, id)!;
  const written = apply(() => {
    throw new Error('文档不应解析外部依赖');
  });
  expect(port.local(ref).versionId).toBe(id);
  expect(other.port.local(other.ref).versionId).toBe('7101');
  expect(other.app.snapshots.size).toBe(1);
  written.verifyRestore?.();
  written.restore();
  expect(port.local(ref).versionId).toBe('7101');
  expect((await port.exportVersion({ ...root, localVersionId: id })).version).toBe('2');
});

it('文档安装后修改草稿会阻止正式应用，不覆盖用户后续编辑', async () => {
  const { app, port, ref, payloadJson } = await stage();
  const id = port.sealCandidate(ref, payloadJson);
  app.list[0].draftRevisionId = app.next();
  expect(() => port.publication(ref, payloadJson, [], true, id)).toThrow('安装后已变化');
  expect(port.local(ref).versionId).toBe('7101');
});
