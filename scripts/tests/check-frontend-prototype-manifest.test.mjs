import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';

test('covers every current frontend route with a real-route prototype entry', () => {
  const result = spawnSync(process.execPath, ['scripts/check-frontend-prototype-manifest.mjs'], {
    cwd: new URL('../../', import.meta.url),
    encoding: 'utf8'
  });

  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /Frontend prototype manifest: 76 production routes, 76 page-specific mock mappings, and 51 production menu entries mapped to source\./);
});
