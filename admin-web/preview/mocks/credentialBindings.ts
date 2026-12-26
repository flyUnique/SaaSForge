import { MockFailure, record } from './runtime';
import type {
  Credential,
  CredentialKind,
  CredentialBindingSummary
} from '../../../packages/platform-console/src/entities/credential/types';

export function isCredentialActive(credential: Credential) {
  return credential.status === 'ACTIVE' && (!credential.expiresAt || Date.parse(credential.expiresAt) > Date.now());
}

export function requireActiveCredential(entries: Credential[], id: unknown, kind?: CredentialKind) {
  const entry = record(entries, (row) => row.id === id && (!kind || row.kind === kind));
  if (!isCredentialActive(entry)) throw new MockFailure('请先更换不可用的凭据');
  return entry;
}

// Match CredentialBindingReferences. Scoped consumers without a reference reader
// (storage, native OCR, WeChat and SMS) are visible only in their own settings.
type Binding = CredentialBindingSummary & { credentialId: string; policyGeneration?: string };
export function createVisibleBindings() {
  const rows: Binding[] = [];
  let sequence = 22000;
  function unbind(id: unknown) {
    const row = rows.find((item) => item.id === id && item.status === 'ACTIVE');
    if (row) {
      row.status = 'UNBOUND';
      row.versionNo = String(Number(row.versionNo) + 1);
    }
  }
  function bind(input: Omit<Binding, 'id' | 'status' | 'versionNo'>) {
    const row = { ...input, id: String(++sequence), status: 'ACTIVE', versionNo: '1' };
    rows.unshift(row);
    return row;
  }
  return {
    bind,
    unbind,
    find: (id: unknown) => rows.find((row) => row.id === id),
    active: (type: string, id: string, purpose: string) =>
      rows.find(
        (row) =>
          row.consumer.type === type && row.consumer.id === id && row.purpose === purpose && row.status === 'ACTIVE'
      ),
    forConsumer: (type: string, id: string) =>
      rows.filter((row) => row.consumer.type === type && row.consumer.id === id),
    forgetConsumer(type: string, id: string) {
      for (let i = rows.length - 1; i >= 0; i--) {
        if (rows[i].consumer.type === type && rows[i].consumer.id === id) rows.splice(i, 1);
      }
    },
    forCredential: (id: string) => rows.filter((row) => row.credentialId === id)
  };
}
