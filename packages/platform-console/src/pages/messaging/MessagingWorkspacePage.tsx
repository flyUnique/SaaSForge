import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../features/auth/AuthProvider';
import { MessagingManager } from '../../features/messaging/MessagingManager';
import { MESSAGING_WORKSPACE_LABEL, MESSAGING_WORKSPACE_PATH, visibleMessagingWorkspaceTabs } from '../../menu';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';

export function MessagingWorkspacePage() {
  const { me, sessionVersion, permissionsSet, rolesSet } = useAuth();
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const tabs = visibleMessagingWorkspaceTabs(permissionsSet, rolesSet, me?.tenant.tenantType);
  const path = pathname.replace(/\/+$/, '');
  const active = path === MESSAGING_WORKSPACE_PATH ? tabs[0] : tabs.find(tab => tab.path === path);
  if (!active?.messagingTab) return <Navigate to="/forbidden" replace />;
  const kind = active.messagingTab;

  return <section>
    <ConsolePageHeader title={MESSAGING_WORKSPACE_LABEL} description="已有消息仍使用受理时的目标修订。" />
    <ConsoleTabs tabListLabel="消息治理" activeKey={active.path} onChange={next => navigate(next)} destroyOnHidden items={tabs.map(tab => ({
      key: tab.path,
      label: tab.label,
      children: tab.path === active.path ? <MessagingManager key={`${sessionVersion}:${kind}`} kind={kind} /> : null
    }))} />
  </section>;
}
