import type { ReactNode } from 'react';
import { useContext, useEffect } from 'react';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { BiEditorActivity } from './BiEditorModal';

import './analyticsWorkspace.css';

export type AnalyticsEditorShellProps = {
  title: string;
  showHeading?: boolean;
  dirty?: boolean;
  busy?: boolean;
  manageNavigation?: boolean;
  actions: ReactNode;
  children: ReactNode;
};

export function AnalyticsEditorShell({ title, showHeading = true, dirty = false, busy = false, manageNavigation = true, actions, children }: AnalyticsEditorShellProps) {
  const blocked = dirty || busy;
  const navigation = useDraftNavigationGuard(manageNavigation && blocked, undefined, { pending: manageNavigation && busy });
  const reportActivity = useContext(BiEditorActivity);
  useEffect(() => {
    reportActivity?.({ dirty, busy });
    return () => reportActivity?.({ dirty: false, busy: false });
  }, [reportActivity, dirty, busy]);
  return (
    <section className="analytics-editor-shell" aria-label={title}>
      {manageNavigation && navigation.hasRouter && <DraftRouteGuard blocked={blocked} pending={busy} />}
      {showHeading && <div className="analytics-editor-shell__heading"><h2>{title}</h2></div>}
      <div className="analytics-editor-shell__content">{children}</div>
      <div className="analytics-editor-shell__actions">{actions}</div>
    </section>
  );
}
