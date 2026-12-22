import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export function installCozeWorkflowAssets(configUrl: string) {
  const root = fileURLToPath(new URL('.', configUrl));
  const archive = join(root, 'coze-native', 'coze-workflow.tar.gz');
  const expectedHash = readFileSync(join(root, 'coze-native', 'bundle.sha256'), 'utf8').trim();
  const actualHash = createHash('sha256').update(readFileSync(archive)).digest('hex');
  if (actualHash !== expectedHash) throw new Error('Coze 工作流编辑器静态包校验失败。');

  const destination = join(root, 'public', 'coze-workflow');
  const installed = () => {
    try {
      return readFileSync(join(destination, '.bundle-sha256'), 'utf8') === actualHash
        && existsSync(join(destination, 'index.html'));
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code === 'ENOENT') return false;
      throw error;
    }
  };
  if (installed()) return;

  const staging = mkdtempSync(join(root, '.coze-workflow-'));
  const next = join(staging, 'next');
  const previous = join(staging, 'previous');
  let preservePrevious = false;
  try {
    mkdirSync(next);
    execFileSync('tar', ['-xzf', archive, '-C', next]);
    if (!existsSync(join(next, 'index.html'))) throw new Error('Coze 工作流编辑器静态包缺少入口。');
    writeFileSync(join(next, '.bundle-sha256'), actualHash);
    if (installed()) return;

    try {
      renameSync(destination, previous);
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error;
    }
    try {
      renameSync(next, destination);
    } catch (error) {
      if (installed()) return;
      if (existsSync(previous)) {
        preservePrevious = true;
        renameSync(previous, destination);
        preservePrevious = false;
      }
      throw error;
    }
  } finally {
    if (!preservePrevious) rmSync(staging, { recursive: true, force: true });
  }
}
