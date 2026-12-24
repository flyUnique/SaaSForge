import type { CredentialBindingSummary } from '../../../packages/platform-console/src/entities/credential/types';

// Match CredentialBindingReferences. Scoped consumers without a reference reader
// (storage, native OCR, WeChat and SMS) are visible only in their own settings.
type Binding = CredentialBindingSummary & { credentialId: string };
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
    forCredential: (id: string) => rows.filter((row) => row.credentialId === id)
  };
}
