import { webcrypto } from 'node:crypto';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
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
