import { cpSync, existsSync, mkdtempSync, renameSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';

const [bundle, target] = process.argv.slice(2);
// Copy beside the destination so the final rename stays on the same filesystem.
const staging = mkdtempSync(join(dirname(target), '.coze-workflow-'));
const next = join(staging, 'next');
const previous = join(staging, 'previous');

try {
  cpSync(bundle, next, {
    recursive: true,
    preserveTimestamps: true,
    verbatimSymlinks: true,
    filter: source => !source.endsWith('.map'),
  });
  renameSync(target, previous);
  try {
    renameSync(next, target);
  } catch (error) {
    renameSync(previous, target);
    throw error;
  }
  rmSync(previous, { recursive: true, force: true });
} finally {
  // Keep the previous bundle recoverable if moving it back failed.
  if (!existsSync(previous)) rmSync(staging, { recursive: true, force: true });
}
