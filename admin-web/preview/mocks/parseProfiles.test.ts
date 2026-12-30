import { webcrypto } from 'node:crypto';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { createParseProfileReleases } from './parseProfileReleases';
import { createParseProfiles, demoCode } from './parseProfiles';
import type { DemoRequest, Fields } from './runtime';

beforeEach(() => {
  vi.stubGlobal('crypto', webcrypto);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

function request(path: string, method = 'GET', body: Fields = {}): DemoRequest {
  return {
    path,
    method,
    body,
    params: new URLSearchParams(),
    headers: new Headers(),
    signal: new AbortController().signal
  };
}

const base = '/file-parsing/profiles/' + demoCode;
it('不同应用的同名解析配置独立计算快照和版本归属，停用不影响另一应用', async () => {
  const hashes = new Set();
  for (const appId of ['9007199254740992', '9007199254740993']) {
    const profiles = createParseProfiles(appId);
    const published = await profiles.detail(profiles.get(demoCode));
    expect(published.status).toBe('ACTIVE');
    hashes.add(published.currentVersion!.contentHash);
    expect(
      await profiles.handle(request('/metadata-changes/FILE_PARSE_PROFILE/' + demoCode + '/versions'))
    ).toMatchObject({
      items: [{ identity: { scope: 'APP', appId }, effective: true }]
    });
    const disable = request(base + '/disable', 'POST', { expectedVersionNo: published.rowVersionNo });
    await profiles.handle(disable);
    expect(published.status).toBe('DISABLED');
    expect(() => profiles.handle(disable)).toThrow('记录已变更');
  }
  expect(hashes.size).toBe(2);
});

it('同一版草稿并发保存仅一次成功，发布后示例版本固定在 v1', async () => {
  const profiles = createParseProfiles('11');
  await profiles.handle(request(base + '/draft', 'POST'));
  const profile = profiles.get(demoCode);
  const draft = profile.draftVersion!;
  const save = (maxPages: number) =>
    profiles.handle(
      request(base + '/draft', 'PUT', {
        ...draft,
        expectedVersionNo: draft.rowVersionNo,
        inputPolicy: { ...(draft.inputPolicy as Fields), maxPages }
      })
    );
  const results = await Promise.allSettled([save(37), save(45)]);
  expect(results.filter((r) => r.status === 'fulfilled')).toHaveLength(1);
  expect(results.find((r) => r.status === 'rejected')).toMatchObject({
    reason: { message: '记录已变更，请刷新后重试' }
  });
  await profiles.handle(request(base + '/draft/publish', 'POST', { expectedVersionNo: draft.rowVersionNo }));
  expect(profile.currentVersion).toMatchObject({ versionNo: 2, status: 'PUBLISHED' });
  expect(profiles.handle(request('/file-parsing/debug/demo-profile'))).toMatchObject({
    versionNo: 1,
    profileVersionId: profiles.demoVersion.profileVersionId
  });
});

it('越界配置不能新建、覆盖或发布草稿，合法的边界值按原始字节和修订号保存', async () => {
  const profiles = createParseProfiles('12');
  await profiles.handle(request(base + '/draft', 'POST'));
  const item = profiles.get(demoCode);
  const draft = item.draftVersion!;
  const input = draft.inputPolicy as Fields;
  const initial = { ...draft };
  const update = (changes: Fields) =>
    profiles.handle(request(base + '/draft', 'PUT', { ...draft, expectedVersionNo: draft.rowVersionNo, ...changes }));
  for (const changes of [
    { inputPolicy: { ...input, maxBytes: '52428801' } },
    { inputPolicy: { ...input, maxPages: 201 } },
    { inputPolicy: { ...input, maxPixelsPerPage: '40000001' } },
    { inputPolicy: { ...input, maxPixelsPerPage: '1.5' } },
    { qualityPolicy: { minQualityScore: 101 } },
    { qualityPolicy: { minQualityScore: -1 } },
    { reviewPolicy: { required: false } },
    { retentionPolicy: { intermediateDays: 0 } },
    { retentionPolicy: { intermediateDays: 8 } }
  ]) {
    expect(() =>
      profiles.handle(request('/file-parsing/profiles', 'POST', { ...draft, profileCode: 'limit', ...changes }))
    ).toThrow();
    expect(() => update(changes)).toThrow();
    expect(draft).toEqual(initial);
  }
  expect(profiles.profiles).toHaveLength(2);
  await update({
    inputPolicy: { ...input, maxBytes: '1', maxPages: 200, maxPixelsPerPage: '40000000' },
    retentionPolicy: { intermediateDays: 7 },
    qualityPolicy: { minQualityScore: 0 }
  });
  expect(draft).toMatchObject({
    rowVersionNo: '1',
    inputPolicy: { maxBytes: '1', maxPages: 200, maxPixelsPerPage: '40000000' }
  });
  draft.retentionPolicy = { intermediateDays: 8 };
  expect(profiles.handle(request(base + '/draft/validate', 'POST'))).toMatchObject({ valid: false });
  expect(() => profiles.handle(request(base + '/draft/publish', 'POST', { expectedVersionNo: '1' }))).toThrow();
  expect(item.currentVersion?.versionNo).toBe(1);
});

it('publishes a disabled parsing snapshot only in the receiving App and keeps the original draft and hash', async () => {
  const app = createParseProfiles('71');
  const other = createParseProfiles('72');
  const current = await app.detail(app.get(demoCode));
  const untouched = await other.detail(other.get(demoCode));
  const source = current.currentVersion!;
  const releases = createParseProfileReleases(app, () => true);
  const key = {
    metadataScope: 'APP' as const,
    resourceType: 'FILE_PARSE_PROFILE',
    resourceCode: demoCode,
    appCode: 'office'
  };
  const originDomain = 'file-parsing';
  const frozen = await releases.exportVersion({ ...key, originDomain, localVersionId: source.profileVersionId });
  const ref = { key, version: frozen.version, originDomain, portableDigest: 'parsing' };
  const plan = () => releases.publication(ref, frozen.payloadJson, [], true);
  expect(plan()).toBeUndefined();
  expect(releases.sources(key.resourceType, 'TENANT', '')).toEqual([]);
  expect(frozen.payloadJson).not.toContain('"appId"');
  expect(frozen.payloadJson).not.toContain('"profileVersionId"');
  expect(frozen.payloadJson).not.toContain('"contentHash"');
  await app.handle(request(base + '/draft', 'POST'));
  const draft = current.draftVersion!;
  await app.handle(request(base + '/disable', 'POST', { expectedVersionNo: current.rowVersionNo }));
  const before = releases.local(ref);
  expect(releases.sources(key.resourceType, 'APP', '').find((row) => row.code === demoCode)?.versions).toEqual([
    { id: source.profileVersionId, lifecycle: 'PUBLISHED', revision: '1' }
  ]);
  const install = plan()!;
  expect(releases.local(ref)).toEqual(before);
  const applied = install(vi.fn());
  await app.detail(current);
  expect(current.currentVersion).toMatchObject({
    profileVersionId: applied.versionId,
    versionNo: 3,
    status: 'PUBLISHED'
  });
  expect(current.currentVersion!.contentHash).toHaveLength(64);
  expect(current.currentVersion!.contentHash).not.toBe(source.contentHash);
  expect(current.draftVersion).toBe(draft);
  expect(untouched.versions).toHaveLength(1);
  expect(untouched.currentVersionId).toBe(source.profileVersionId);
  applied.verifyRestore!();
  applied.restore();
  expect(current.status).toBe('DISABLED');
  expect(current.currentVersion).toBe(source);
  expect(current.draftVersion).toBe(draft);
  expect(current.versions[0].status).toBe('RETIRED');
  expect(untouched.status).toBe('ACTIVE');
  const archived = await releases.exportVersion({ ...key, originDomain, localVersionId: applied.versionId });
  expect(archived.payloadJson).toBe(frozen.payloadJson);
});
