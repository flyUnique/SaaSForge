import { expect, it, vi } from 'vitest';
import { createAsyncJobs } from './asyncJobs';
import { createSync } from './sync';

it('only reuses an accepted directory sync for the same source, request and active context', () => {
  let id = 700;
  const startIn = (tenantId: string, appId: string) => {
    const enqueue = vi.fn(createAsyncJobs(tenantId, appId, () => String(++id)).enqueue);
    const handle = createSync(tenantId, [], [], enqueue);
    return {
      enqueue,
      start(sourceCode: string, requestId = 'request-one') {
        return handle({
          path: '/iam/identity-sync/runs',
          method: 'POST',
          body: { sourceCode, requestId },
          params: new URLSearchParams(),
          headers: new Headers(),
          signal: new AbortController().signal
        });
      }
    };
  };
  const main = startIn('101', '10');
  const first = main.start('staff');
  expect(first).toMatchObject({ sourceCode: 'staff' });
  expect(main.start('staff')).toEqual(first);
  expect(main.enqueue).toHaveBeenCalledTimes(1);
  expect(main.start('partners')).toMatchObject({ sourceCode: 'partners' });
  expect(main.start('staff', 'request-two')).not.toEqual(first);
  expect(main.enqueue).toHaveBeenCalledTimes(3);
  for (const other of [startIn('101', '20'), startIn('102', '10')]) {
    expect(other.start('staff')).toMatchObject({ sourceCode: 'staff' });
    expect(other.enqueue).toHaveBeenCalledTimes(1);
  }
});
