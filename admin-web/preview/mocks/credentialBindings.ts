import { isCredentialActive } from '../../../packages/platform-console/src/entities/credential/expiry';
import { MockFailure, nextRevision, record } from './runtime';
import type {
  Credential,
  CredentialKind,
  CredentialBindingSummary
} from '../../../packages/platform-console/src/entities/credential/types';

export { isCredentialActive };

export function requireActiveCredential(entries: Credential[], id: unknown, kind?: CredentialKind) {
  const entry = record(entries, (row) => row.id === id && (!kind || row.kind === kind));
  if (!isCredentialActive(entry)) throw new MockFailure('请先更换不可用的凭据', 409, 'CREDENTIAL_INACTIVE');
  return entry;
}

// Scoped consumers keep their own references. They block rotation even when there is no
// reference reader for the credential drawer. Each owner has its own set, shared only within that scope.
export function createMaterialPins(entries: Credential[]) {
  const slots = new Map<string, Pick<Credential, 'id' | 'currentVersion' | 'policyGeneration'>>();
  return {
    find: (resource: string) => slots.get(resource),
    bind(resource: string, id: unknown, kind: CredentialKind) {
      const entry = requireActiveCredential(entries, id, kind);
      const pin = { id: entry.id, currentVersion: entry.currentVersion, policyGeneration: entry.policyGeneration };
      slots.set(resource, pin);
      return pin;
    },
    assertUnpinned(credential: Credential) {
      for (const active of slots.values()) {
        if (active.id === credential.id && active.currentVersion === credential.currentVersion)
          throw new MockFailure('当前材料版本仍被资源固定引用', 409, 'CREDENTIAL_MATERIAL_PINNED');
      }
    }
  };
}

// Match CredentialBindingReferences. Scoped consumers without a reference reader
// (storage, native OCR, WeChat and SMS) are visible only in their own settings.
type Binding = CredentialBindingSummary & { credentialId: string; policyGeneration?: string };
export function createVisibleBindings(next: () => string) {
  const rows: Binding[] = [];
  function unbind(id: unknown) {
    const row = rows.find((item) => item.id === id && item.status === 'ACTIVE');
    if (row) {
      row.status = 'UNBOUND';
      row.versionNo = nextRevision(row.versionNo);
    }
  }
  function bind(input: Omit<Binding, 'id' | 'status' | 'versionNo'>) {
    const row = { ...input, id: next(), status: 'ACTIVE', versionNo: '1' };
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
