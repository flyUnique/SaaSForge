import { getAuthTabStorage } from '../api/authSessionStorage';

// A tenant switch replaces the document. Only the new session in this tab should
// restore focus. The client-side revision contains no credentials or tenant data.
const key = 'saasforge.tenantSwitchFocus';

export function takeTenantMenuFocus(sessionKey: string) {
  try {
    const storage = getAuthTabStorage();
    const revision = storage.getItem(key);
    if (revision === null) return false;
    storage.removeItem(key);
    return revision === sessionKey;
  } catch {
    return false;
  }
}

export function reloadWithTenantMenuFocus(sessionKey: string, reload: () => void) {
  try {
    getAuthTabStorage().setItem(key, sessionKey);
  } catch {
    // Storage may be unavailable. Switching tenants must still work.
  }
  try {
    reload();
  } catch (error) {
    takeTenantMenuFocus(sessionKey);
    throw error;
  }
}
