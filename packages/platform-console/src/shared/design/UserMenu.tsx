import { ArrowLeftOutlined, LogoutOutlined, ReloadOutlined, SwapOutlined, UserOutlined } from '@ant-design/icons';
import { Alert, Button, Modal, Select, Space } from 'antd';
import type { RefSelectProps } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { ReactNode, Ref } from 'react';
import { MenuButton } from './MenuButton';
import { useNavigationFocusReturn } from '../hooks/useNavigationFocusReturn';
import { takeTenantMenuFocus } from '../utils/tenantSwitchFocus';
import type { TenantContext } from '../api/authTypes';

export type UserMenuItem = { key: string; label: ReactNode; icon?: ReactNode; disabled?: boolean; danger?: boolean };

type TenantSelection = {
  tenants: TenantContext[];
  currentTenantId?: string;
  pending: boolean;
  recovery?: { retry: () => void; pending: boolean };
  onSelect: (tenantId: string) => void | Promise<void>;
};

function TenantSelect({ selection, selectRef }: { selection: TenantSelection; selectRef?: Ref<RefSelectProps> }) {
  return <Select ref={selectRef} aria-label="当前租户" className="console-tenant-select"
    showSearch virtual listHeight={256} optionFilterProp="label"
    value={selection.currentTenantId} loading={selection.pending} disabled={selection.pending}
    options={selection.tenants.map(tenant => ({
      value: tenant.tenantId, label: tenant.tenantName || tenant.tenantCode, tenantCode: tenant.tenantCode
    }))}
    filterOption={(input, option) => {
      const needle = input.trim().toLowerCase();
      return String(option?.label ?? '').toLowerCase().includes(needle)
        || String(option?.tenantCode ?? '').toLowerCase().includes(needle);
    }}
    onChange={tenantId => void selection.onSelect(tenantId)} />;
}

export function UserMenu({ label, items, onSelect, compact = false, tenantSelection: selection, sessionKey, backAction, logoutAction }: {
  label: ReactNode; items: UserMenuItem[]; onSelect: (key: string) => void;
  compact?: boolean;
  tenantSelection?: TenantSelection;
  sessionKey?: string | null;
  backAction?: { label: string; onClick: () => void };
  logoutAction?: { disabled: boolean; onClick: () => void };
}) {
  const [tenantOpen, setTenantOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const menuFocus = useNavigationFocusReturn(trigger, compact ? 'mobile' : 'expanded', sessionKey);
  const tenantSelector = useRef<RefSelectProps>(null);
  const headerSelector = useRef<RefSelectProps>(null);
  const retryButton = useRef<HTMLButtonElement>(null);
  const switchFocus = useRef<{ session?: string | null; target?: string }>();
  const tenantSelection = selection && {
    ...selection,
    onSelect(tenantId: string) {
      switchFocus.current = { session: sessionKey, target: tenantId };
      return selection.onSelect(tenantId);
    }
  };
  const retryFocus = useRef<{ session?: string | null }>();
  const recovery = tenantSelection?.recovery;
  const canSelectTenant = tenantSelection && tenantSelection.tenants.length > 1;
  useLayoutEffect(() => {
    // A compact selector stays mounted during validation and can lose focus only
    // when the later directory failure replaces it inside the open dialog.
    if (recovery) {
      if (tenantOpen && document.activeElement === document.body) retryButton.current?.focus();
      return;
    }
    const source = retryFocus.current;
    if (!source) return;
    retryFocus.current = undefined;
    if (source.session !== sessionKey || document.activeElement !== document.body) return;
    if (tenantOpen) tenantSelector.current?.focus();
    else if (!compact && canSelectTenant) headerSelector.current?.focus();
    else trigger.current?.focus();
  }, [canSelectTenant, compact, recovery, sessionKey, tenantOpen]);

  const menuItems = (compact ? [
    ...(canSelectTenant ? [{ key: 'switch-tenant', label: '切换租户', icon: <SwapOutlined />, disabled: tenantSelection.pending }] : []),
    ...(backAction ? [{ key: 'business-home', label: backAction.label, icon: <ArrowLeftOutlined /> }] : []),
    ...items,
    ...(logoutAction ? [{ key: 'logout', label: '退出', icon: <LogoutOutlined />, danger: true, disabled: logoutAction.disabled }] : [])
  ] : items).map(item => ({ ...item, icon: item.icon && <span aria-hidden="true">{item.icon}</span> }));
  useEffect(() => {
    setTenantOpen(false);
    if (sessionKey && takeTenantMenuFocus(sessionKey)) switchFocus.current = { session: sessionKey };
  }, [sessionKey]);
  useEffect(() => {
    if (selection?.pending) {
      switchFocus.current ??= { session: sessionKey };
      return;
    }
    const request = switchFocus.current;
    switchFocus.current = undefined;
    if (!request || !selection) return;
    const changed = request.session !== sessionKey;
    // Only the requested transition may carry focus to the replacement menu.
    if (changed && (!request.target || request.target !== selection.currentTenantId)) return;
    if (document.activeElement !== document.body) return;
    if (tenantOpen && changed) return; // The closing modal restores its trigger.
    if (recovery) retryButton.current?.focus();
    else if (!selection.tenants.length) {
      // The directory is cleared before the new tenant's selector can mount.
      switchFocus.current = { session: sessionKey };
    } else if (tenantOpen) tenantSelector.current?.focus();
    else if (compact || !canSelectTenant) trigger.current?.focus();
    else headerSelector.current?.focus();
  }, [canSelectTenant, compact, recovery, selection, sessionKey, tenantOpen]);
  const closeTenant = () => { if (!tenantSelection?.pending) setTenantOpen(false); };
  const retry = recovery && <Button ref={retryButton} icon={compact ? undefined : <ReloadOutlined aria-hidden="true" />}
      aria-label="重试加载租户" title={recovery.pending ? '正在加载租户' : '租户列表加载失败'}
      loading={!compact && recovery.pending} aria-busy={recovery.pending} aria-disabled={recovery.pending}
      onClick={event => {
        if (recovery.pending) return;
        if (document.activeElement === event.currentTarget) retryFocus.current = { session: sessionKey };
        recovery.retry();
      }} onBlur={event => { if (event.relatedTarget) retryFocus.current = undefined; }}>
      {recovery.pending ? '正在加载租户' : '重试加载租户'}
    </Button>;
  return <><Space size={12} className="admin-layout__actions" {...menuFocus}>
    {!compact && backAction && <Button onClick={backAction.onClick}>{backAction.label}</Button>}
    <Space size={12} className="console-user-actions">
      {!tenantOpen && retry}
      {!compact && canSelectTenant && <TenantSelect selection={tenantSelection} selectRef={headerSelector} />}
      <MenuButton key={`${compact}-${sessionKey}`} buttonRef={trigger} placement="bottomRight"
        overlayClassName={`console-user-dropdown${compact ? ' console-user-dropdown--compact' : ''}`}
        type={compact ? 'text' : 'default'} className="console-user-trigger"
        aria-label={compact ? `打开用户菜单${typeof label === 'string' ? `：${label}` : ''}` : undefined}
        title={typeof label === 'string' ? label : undefined}
        icon={<UserOutlined aria-hidden />}
        menu={{ 'aria-label': '用户操作', items: compact ? [{
          key: 'user-actions', type: 'group', label: <div className="console-user-dropdown__identity">
            <div>{label}</div>
            {tenantSelection && <div className="console-user-dropdown__tenant">
              {tenantSelection.tenants.find(tenant => tenant.tenantId === tenantSelection.currentTenantId)?.tenantName}
            </div>}
          </div>, children: menuItems
        }] : menuItems, selectedKeys: [],
          onClick: ({ key }) => {
            if (key === 'switch-tenant' && compact && canSelectTenant) setTenantOpen(true);
            else if (key === 'business-home' && backAction) backAction.onClick();
            else if (key === 'logout' && logoutAction) logoutAction.onClick();
            else onSelect(key);
          }
        }}>
        {!compact && <span className="console-user-trigger__label">{label}</span>}
      </MenuButton>
    </Space>
    {!compact && logoutAction && <Button icon={<LogoutOutlined aria-hidden />} disabled={logoutAction.disabled}
      onClick={logoutAction.onClick}>退出</Button>}
  </Space>
    {tenantSelection && <Modal title="切换租户" open={tenantOpen}
      onCancel={closeTenant} afterClose={() => trigger.current?.focus()} focusTriggerAfterClose={false}
      afterOpenChange={visible => { if (visible) tenantSelector.current?.focus(); }}
      closable={!tenantSelection.pending} maskClosable={!tenantSelection.pending} keyboard={!tenantSelection.pending}
      destroyOnHidden footer={<Button aria-label="关闭" disabled={tenantSelection.pending} onClick={closeTenant}>关闭</Button>}>
      {recovery
        ? <Alert type="error" message="租户列表加载失败" description={retry} />
        : <TenantSelect selection={tenantSelection} selectRef={tenantSelector} />}
    </Modal>}
  </>;
}
