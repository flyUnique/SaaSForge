import { useEffect, useMemo, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthProvider';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';

import { captureListSource, readListSource } from '../../../shared/utils/listReturn';

export function useBiWorkspaceOwner() {
  const auth = useAuth();
  return JSON.stringify([auth.sessionVersion, auth.me?.app, auth.me?.tenant, auth.me?.principal,
    [...auth.permissionsSet].sort(), [...auth.rolesSet].sort()]);
}

/** Native BI editors keep their lifecycle; this hook only carries their local route source. */
export function useBiWorkspaceNavigation(listHref: string) {
  const location = useLocation();
  const navigate = useNavigate();
  const requests = useRequestEpoch();
  const [activity, reportActivity] = useState({ dirty: false, busy: false });
  const [destination, setDestination] = useState<string>();
  const state = location.state?.biWorkspaceSource;
  // Match the list route independently of the default tab for direct links.
  const listPath = listHref.split(/[?#]/, 1)[0];
  const source = useMemo(() => readListSource(state, listPath), [state, listPath]);
  const returnTo = source?.href ?? listHref;
  const navigation = useDraftNavigationGuard(activity.dirty || activity.busy, () => {
    navigate(returnTo, { state: { biRestoreScrollY: source?.scrollY } });
  }, { pending: activity.busy });

  useEffect(() => {
    if (destination === undefined || activity.dirty || activity.busy) return;
    navigate(destination, { replace: true, state: { biWorkspaceSource: source ?? { href: listHref, scrollY: 0 } } });
    setDestination(undefined);
  }, [activity.busy, activity.dirty, destination, listHref, navigate, source]);

  function open(href: string) {
    navigate(href, { state: { biWorkspaceSource: captureListSource(location) } });
  }

  return { open, deferSaved: setDestination, onBack: navigation.onBack, activity, reportActivity, requests, returnTo };
}
