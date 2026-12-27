import { ActionMenu } from '../../shared/design/ActionMenu';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { DownOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { Navigate, useSearchParams } from 'react-router-dom';
import type { CredentialRecordScope } from '../../entities/credential/types';
import { useAuth } from '../../features/auth/AuthProvider';
import { CredentialManager } from '../../features/credentials/CredentialManager';
import { HttpProviderSettings } from '../../features/credentials/HttpProviderSettings';
import { PlatformStorageTargetSettings } from '../../features/credentials/PlatformStorageTargetSettings';
import { NativeCredentialProviderSettings } from '../../features/credentials/NativeCredentialProviderSettings';
import { usePermission } from '../../features/permissions/usePermission';
import { ExternalSiteAccountWorkspace } from '../../features/external-automation/account/ExternalSiteAccountWorkspace';
import { CREDENTIAL_WORKSPACE_LABEL, visibleCredentialWorkspaceTabs } from '../../menu';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DetailDrawer } from '../../shared/design/DetailDrawer';

const settingsLabels = { http: 'HTTP 服务商', storage: '对象存储目标', native: '原生供应商凭据' } as const;
type SettingsArea = keyof typeof settingsLabels;

function CredentialScopeWorkspace({ scope }: { scope: CredentialRecordScope }) {
  const canReadProviders = usePermission(['credential:http-provider:read']);
  const [settings, setSettings] = useState<{ area: SettingsArea; open: boolean }>();
  const [httpOverlayOpen, setHttpOverlayOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement | null>(null);
  const areas: SettingsArea[] = canReadProviders ? ['http'] : [];
  if (scope === 'platform') areas.push('storage', 'native');

  const actions = scope === 'platform' ? (
    <ActionMenu aria-label="服务配置" icon={<DownOutlined aria-hidden />} iconPosition="end"
      items={areas.map(area => ({
        key: area, label: settingsLabels[area],
        onClick: button => {
          trigger.current = button;
          setSettings({ area, open: true });
        }
      }))}>服务配置</ActionMenu>
  ) : canReadProviders && (
    <Button ref={trigger} onClick={() => setSettings({ area: 'http', open: true })}>{settingsLabels.http}</Button>
  );

  return <>
    <CredentialManager scope={scope} embedded secondaryActions={actions} />
    {settings && (settings.area !== 'http' || canReadProviders) && (
      <DetailDrawer open={settings.open} title={settingsLabels[settings.area]} width="min(736px, 100vw)"
        closable={settings.area !== 'http' || !httpOverlayOpen}
        returnFocusTo={() => trigger.current} destroyOnHidden onClose={() => {
          if (!httpOverlayOpen) setSettings({ ...settings, open: false });
        }}>
        {settings.area === 'http' && <HttpProviderSettings scope={scope} onOverlayChange={setHttpOverlayOpen} />}
        {settings.area === 'storage' && <PlatformStorageTargetSettings />}
        {settings.area === 'native' && <NativeCredentialProviderSettings />}
      </DetailDrawer>
    )}
  </>;
}

export function CredentialsPage() {
  const { me, sessionVersion, permissionsSet, rolesSet } = useAuth();
  const [search, setSearch] = useSearchParams();
  const tabs = visibleCredentialWorkspaceTabs(permissionsSet, rolesSet, me?.tenant.tenantType);
  const requested = search.get('tab');
  const active = requested === null ? tabs[0]?.credentialTab : tabs.find(tab => tab.credentialTab === requested)?.credentialTab;
  const accountId = search.get('accountId') ?? undefined;
  const workspace = useRef<HTMLElement>(null);
  const previous = useRef({ active, accountId, sessionVersion });

  useEffect(() => {
    const prior = previous.current;
    previous.current = { active, accountId, sessionVersion };
    if (prior.sessionVersion !== sessionVersion || (prior.active === active && prior.accountId === accountId)) return;
    // A deep link can replace a drawer without changing pathname. Leave a focused tab or input alone.
    const frame = requestAnimationFrame(() => {
      const root = workspace.current;
      if (!root || root.ownerDocument.activeElement !== root.ownerDocument.body) return;
      root.querySelector<HTMLElement>('[role="tabpanel"][aria-hidden="false"]')?.focus();
    });
    return () => cancelAnimationFrame(frame);
  }, [active, accountId, sessionVersion]);

  if (!active) return <Navigate to="/forbidden" replace />;
  return (
    <section ref={workspace} className="credential-workspace">
      <ConsolePageHeader title={CREDENTIAL_WORKSPACE_LABEL} />
      <ConsoleTabs tabListLabel="凭据与外部账号" activeKey={active} onChange={tab => setSearch({ tab })} destroyOnHidden items={tabs.map(tab => ({
        key: tab.credentialTab!, label: tab.label,
        children: tab.credentialTab !== active ? null : active === 'site'
          ? <ExternalSiteAccountWorkspace key={`${sessionVersion}:site:${accountId ?? ''}`} accountId={accountId} />
          : <CredentialScopeWorkspace key={`${sessionVersion}:${active}`} scope={active} />
      }))} />
    </section>
  );
}
