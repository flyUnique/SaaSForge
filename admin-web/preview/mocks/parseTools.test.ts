import { Blob } from 'node:buffer';
import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { createOperationsDemo } from './operations';
import { createParseTools } from './parseTools';
import type { Fields } from './runtime';

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

it('调试仅在有效会话内执行，过期后仍可按原输入查回同一运行', async () => {
  vi.stubGlobal('crypto', webcrypto);
  vi.stubGlobal('Blob', Blob);
  vi.useFakeTimers({ toFake: ['Date'] });
  const start = Date.now();
  vi.setSystemTime(start);
  const enqueue = vi.fn(createOperationsDemo('101', '11').enqueue);
  const tools = createParseTools(enqueue, () => []);
  const params = new URLSearchParams({ toolCode: 'builtin.clean', toolVersion: '1' });
  const request = async (path: string, body?: Fields) =>
    (await tools({
      path: '/file-parsing/tool-debug/' + path,
      method: body ? 'POST' : 'GET',
      body: body ?? {},
      headers: new Headers(),
      params,
      signal: new AbortController().signal
    })) as Fields;
  const descriptor = await request('capabilities');
  const session = await request('sessions', {
    toolCode: descriptor.toolCode,
    toolVersion: descriptor.toolVersion,
    implementationDigest: descriptor.implementationDigest
  });
  expect(session).toMatchObject({
    expiresAt: new Date(start + 900_000).toISOString(),
    upload: {
      filePurpose: 'file_parse_tool_debug',
      bizType: 'FILE_PARSE_TOOL_DEBUG_SESSION',
      bizId: session.sessionId,
      bizRole: 'INPUT'
    }
  });
  const path = 'sessions/' + session.sessionId + '/runs';
  const command = {
    idempotencyKey: 'clean-1',
    input: { candidate: { title: '  验收  ' } },
    parameters: { rules: { version: 'v1', trim: true } },
    execution: {}
  };
  const [one, two] = await Promise.all([request(path, command), request(path, command)]);
  expect(two.runId).toBe(one.runId);
  expect(enqueue).toHaveBeenCalledTimes(1);
  vi.setSystemTime(start + 900_000);
  await expect(
    request(path, { ...command, parameters: { rules: { trim: true, version: 'v1' } } })
  ).resolves.toMatchObject({ runId: one.runId, state: 'SUCCEEDED' });
  await expect(request(path, { ...command, input: { candidate: { title: '其他' } } })).rejects.toMatchObject({
    code: 'TOOL_DEBUG_IDEMPOTENCY_CONFLICT'
  });
  await expect(request(path, { ...command, idempotencyKey: 'clean-2' })).rejects.toMatchObject({
    code: 'TOOL_DEBUG_SESSION_EXPIRED'
  });
  expect(enqueue).toHaveBeenCalledTimes(1);
});
