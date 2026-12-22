import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { StaleAuthSessionError } from '../../shared/api/httpClient';
import { loadSessionRecovery, removeSessionRecovery, saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';

const prefix = 'metadata-release-push';
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

/** Only the operation key survives a lost reply. Never store the bundle, credentials or receipt. */
export function releasePushIntent(owner: string, bundleId: string, targetId: string) {
  const session = getAuthSessionVersion();
  const name = JSON.stringify([owner, bundleId, targetId]);
  const wizard = `metadata-promotion:${bundleId}:${targetId}:`;
  const history = `metadata-promotion:history:${bundleId}:${targetId}`;

  function read() {
    if (session !== getAuthSessionVersion()) throw new StaleAuthSessionError();
    if (!session) return undefined;
    return loadSessionRecovery(prefix, name, value => {
      if (value === history) return history;
      if (typeof value === 'string' && value.startsWith(wizard) && uuid.test(value.slice(wizard.length))) return value;
      throw new Error('推送记录与当前发布包或目标不匹配');
    });
  }

  function reserve(mode: 'wizard' | 'history', previous?: string) {
    const existing = read();
    if (existing) return existing;
    const key = previous ?? (mode === 'history' ? history : wizard + crypto.randomUUID());
    if (session) saveSessionRecovery(prefix, name, key);
    return key;
  }

  function acknowledge(key: string) {
    if (read() === key) removeSessionRecovery(prefix, name);
  }

  return { read, reserve, acknowledge };
}
