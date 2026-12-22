import { useEffect, useId, useState } from 'react';
import { ApiError, StaleAuthSessionError } from '../../shared/api/httpClient';
import { useFeedback } from '../../shared/design/useFeedback';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import type { PlatformConsoleAuthState } from '../../types';

type TenantMenuAuth = Pick<PlatformConsoleAuthState,
  'me' | 'sessionVersion' | 'availableTenants' | 'loadAvailableTenants' | 'isSwitchingTenant' | 'switchTenant'>;

export function useTenantMenu({
  me, sessionVersion, availableTenants, loadAvailableTenants, isSwitchingTenant, switchTenant
}: TenantMenuAuth) {
  const { message } = useFeedback();
  const messageKey = useId();
  const switching = useSubmissionLock();
  const currentTenantId = me?.tenant.tenantId;
  const [attempt, setAttempt] = useState(0);
  const [failure, setFailure] = useState<{ session: string; attempt: number }>();

  useEffect(() => () => { message.destroy(messageKey); }, [message, messageKey, sessionVersion]);

  useEffect(() => {
    if (!currentTenantId || !sessionVersion || availableTenants.length) {
      setFailure(undefined);
      return;
    }
    let active = true;
    const session = sessionVersion;
    async function load() {
      if (!active) return;
      try {
        await loadAvailableTenants();
        if (active) {
          if (attempt) message.destroy(messageKey);
          setFailure(undefined);
        }
      } catch (error) {
        if (!active || error instanceof StaleAuthSessionError) return;
        if (error instanceof ApiError && (error.kind === 'auth' || error.kind === 'permission')) {
          setFailure(undefined);
          if (error.kind === 'permission') message.error({ key: messageKey, content: '当前账号无权查看租户列表' });
          return;
        }
        setFailure({ session, attempt });
        message.error({ key: messageKey, content: '租户列表加载失败' });
      }
    }
    // Defer until the effect survives the initial Strict Mode cleanup.
    void Promise.resolve().then(load);
    return () => { active = false; };
  }, [attempt, availableTenants.length, currentTenantId, loadAvailableTenants, message, messageKey, sessionVersion]);

  function onSelect(tenantId: string) {
    if (isSwitchingTenant) return;
    return switching.run(async () => {
      try { await switchTenant(tenantId); }
      catch (error) {
        if (!(error instanceof StaleAuthSessionError)) message.error('租户切换失败');
      }
    });
  }

  return {
    tenants: availableTenants,
    currentTenantId,
    pending: isSwitchingTenant || switching.pending,
    onSelect,
    // Repeated activation of the same failed attempt schedules only one new load.
    recovery: failure && failure.session === sessionVersion && !availableTenants.length
      ? { retry: () => setAttempt(failure.attempt + 1), pending: failure.attempt !== attempt }
      : undefined
  };
}
