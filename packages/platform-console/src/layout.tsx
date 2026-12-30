import { useTenantMenu } from './features/auth/useTenantMenu';
import { platformSearchShortcuts } from './features/navigation/platformSearchShortcuts';
import { NavigationMenu, NavigationSidebar, NavigationToggle, SkipToContent, useConsoleNavigation } from './shared/design/ConsoleNavigation';
import { UserMenu } from './shared/design/UserMenu';
import { useFeedback } from './shared/design/useFeedback';
import { validateForm } from './shared/utils/formValidation';
import { useGuardedLogout } from './shared/hooks/useDraftNavigationGuard';
import { useListReturnFocus } from './shared/hooks/useListReturnFocus';
import { useSubmissionLock } from './shared/hooks/useSubmissionLock';
import { ArrowLeftOutlined, KeyOutlined, LockOutlined, LogoutOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Form, Input, Layout, Modal, Space, Spin, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import { matchPath, Outlet, useLocation, useNavigate } from 'react-router-dom';

import './layout.css';

import {
  firstPlatformPath,
  getPlatformMenuItemByPath,
  platformMenuItems,
  platformMenuGroups
} from './menu';
import {
  filterPlatformMenuItemsByPermissions,
  firstAllowedPlatformConsoleArea,
  platformTenantTypeAllowed
} from './permissions';
import { AgentWorkspace } from './features/agent-workspace/AgentWorkspace';
import { AGENT_WORKSPACE_KEY, AGENT_WORKSPACE_LABEL, getAgentWorkspaceSections, isAgentWorkspaceMenu } from './features/agent-workspace/agentWorkspaceNavigation';
import { PlatformConsoleAuthProvider } from './features/auth/AuthProvider';
import type {
  ChangeOwnPasswordRequest,
  PlatformConsoleArea,
  PlatformConsoleAuthState,
  PlatformConsoleMenuItem,
  PlatformTenantType
} from './types';

const { Header } = Layout;

const PLATFORM_GROUP_ORDER = platformMenuGroups.map(group => group.label);
const INSTANT_MENU_MOTION = { motionAppear: false, motionEnter: false, motionLeave: false };

type MenuItem = Required<MenuProps>['items'][number];

type ChangePasswordFormValues = {
  currentPassword: string;
  newPassword: string;
  confirmPassword: string;
};

export type PlatformConsoleLayoutProps = {
  auth: PlatformConsoleAuthState;
  changeOwnPassword: (request: ChangeOwnPasswordRequest) => Promise<unknown>;
  brand: {
    logoSrc: string;
    name: string;
    subtitle?: string;
  };
  businessHomePath?: string;
  businessHomeLabel?: string;
  loginPath?: string;
  accountSecurityPath?: string;
  preloadPage?: (path: string) => void;
  passwordChangeErrorMessage?: (error: unknown) => string;
};

export function PlatformConsoleLayout({
  auth,
  changeOwnPassword,
  brand,
  businessHomePath = '/dashboard',
  businessHomeLabel = '返回业务后台',
  loginPath = '/login',
  accountSecurityPath = '/platform/account/security',
  preloadPage,
  passwordChangeErrorMessage = defaultPasswordChangeErrorMessage
}: PlatformConsoleLayoutProps) {
  const location = useLocation();
  const navigate = useNavigate();
  const [passwordForm] = Form.useForm<ChangePasswordFormValues>();
  const { message } = useFeedback();
  const passwordSubmission = useSubmissionLock();
  const sessionRef = useRef<string | null>(null);
  const [passwordDialogOpen, setPasswordDialogOpen] = useState(false);
  const changingPassword = passwordSubmission.pending;
  const [passwordChangeError, setPasswordChangeError] = useState<string | null>(null);
  const {
    me,
    sessionVersion,
    permissionsSet,
    rolesSet,
    logout,
    isInitializing
  } = auth;
  const tenantSelection = useTenantMenu(auth);
  const activeMenu = getPlatformMenuItemByPath(location.pathname, platformMenuItems);
  const isAccountSecurity = Boolean(matchPath(accountSecurityPath, location.pathname));
  const routeTitle = isAccountSecurity ? '账号安全' : activeMenu?.label ?? '控制台';
  const navigation = useConsoleNavigation(routeTitle);
  useListReturnFocus(navigation.contentRef, sessionVersion);
  sessionRef.current = sessionVersion;
  const previousSession = useRef(sessionVersion);
  useEffect(() => {
    if (previousSession.current === sessionVersion) return;
    previousSession.current = sessionVersion;
    setPasswordDialogOpen(false);
    setPasswordChangeError(null);
    if (passwordDialogOpen) passwordForm.resetFields();
  }, [sessionVersion, passwordForm, passwordDialogOpen]);
  const currentTenantType = me?.tenant.tenantType;
  const activeConsoleArea = firstAllowedPlatformConsoleArea(activeMenu, currentTenantType)
    ?? defaultConsoleArea(currentTenantType);
  const visibleMenuItems = useMemo(
    () => {
      return filterPlatformMenuItemsByPermissions(
        platformMenuItems,
        permissionsSet,
        rolesSet,
        currentTenantType,
        activeConsoleArea
      );
    },
    [activeConsoleArea, currentTenantType, permissionsSet, rolesSet]
  );
  const menuItems = useMemo(
    () => buildPlatformConsoleMenuItems(visibleMenuItems, PLATFORM_GROUP_ORDER),
    [visibleMenuItems]
  );
  const searchShortcuts = useMemo(
    () => platformSearchShortcuts(visibleMenuItems, accountSecurityPath, permissionsSet, rolesSet),
    [visibleMenuItems, accountSecurityPath, permissionsSet, rolesSet]
  );
  const workspaceSections = useMemo(() => getAgentWorkspaceSections(visibleMenuItems), [visibleMenuItems]);
  const activeWorkspaceSection = workspaceSections.find(section => section.entries.some(entry => entry.key === activeMenu?.key));
  const visibleGroups = useMemo(() => new Set(menuItems.map(item => item?.key)), [menuItems]);
  const activeGroup = isAgentWorkspaceMenu(activeMenu) && workspaceSections.length > 0
    ? AGENT_WORKSPACE_KEY
    : activeMenu && visibleMenuItems.some(item => item.path === activeMenu.path) ? activeMenu.group : undefined;
  const defaultOpenGroup = navigation.mobile || !navigation.collapsed ? activeGroup : undefined;
  const [openGroup, setOpenGroup] = useState<string | undefined>(defaultOpenGroup);

  useEffect(() => {
    setOpenGroup(defaultOpenGroup);
  }, [defaultOpenGroup, location.pathname, sessionVersion, me?.tenant.tenantId]);

  const platformFallbackPath = firstPlatformPath(permissionsSet, rolesSet, currentTenantType) ?? businessHomePath;
  const shouldLeavePlatformConsole = currentTenantType !== undefined
    && location.pathname.startsWith('/platform')
    && activeMenu !== undefined
    && !platformTenantTypeAllowed(activeMenu, currentTenantType);

  useEffect(() => {
    if (shouldLeavePlatformConsole && location.pathname.startsWith('/platform')) {
      navigate(platformFallbackPath, { replace: true });
    }
  }, [location.pathname, navigate, platformFallbackPath, shouldLeavePlatformConsole]);

  const { requestLogout, logoutBlocked } = useGuardedLogout(() => {
    logout();
    navigate(loginPath);
  }, sessionVersion);

  function openPasswordDialog() {
    setPasswordChangeError(null);
    passwordForm.resetFields();
    setPasswordDialogOpen(true);
  }

  function closePasswordDialog() {
    if (passwordSubmission.isLocked()) return;
    setPasswordDialogOpen(false);
    setPasswordChangeError(null);
    passwordForm.resetFields();
  }

  async function handlePasswordSubmit() {
    await passwordSubmission.run(async () => {
      const startedSession = sessionRef.current;
      const values = await validateForm(passwordForm);
      if (!values || sessionRef.current !== startedSession) return;
      setPasswordChangeError(null);
      try {
        await changeOwnPassword({ currentPassword: values.currentPassword, newPassword: values.newPassword });
        if (sessionRef.current !== startedSession) return;
        message.success('密码已修改');
        setPasswordDialogOpen(false);
        passwordForm.resetFields();
      } catch (error) {
        if (sessionRef.current === startedSession) setPasswordChangeError(passwordChangeErrorMessage(error));
      }
    });
  }

  if (isInitializing) {
    return <Spin fullscreen tip="正在恢复登录态" />;
  }

  if (shouldLeavePlatformConsole) {
    return null;
  }

  return (
    <PlatformConsoleAuthProvider auth={auth}>
      <Layout className="admin-layout" hasSider={!navigation.mobile}>
      <SkipToContent navigation={navigation} />
      <NavigationSidebar navigation={navigation}>
        <div className="admin-layout__brand">
          <img className="admin-layout__brand-mark" src={brand.logoSrc} alt="" />
          <div>
            <Typography.Text className="admin-layout__brand-name">
              {brand.name}
            </Typography.Text>
            <div className="admin-layout__brand-subtitle">{brand.subtitle ?? '控制台'}</div>
          </div>
        </div>
        <NavigationMenu
          key={sessionVersion}
          navigation={navigation}
          className="platform-console-menu"
          aria-label="平台导航"
          theme="light"
          mode="inline"
          motion={INSTANT_MENU_MOTION}
          openKeys={openGroup && visibleGroups.has(openGroup) ? [openGroup] : []}
          onOpenChange={(keys) => setOpenGroup(keys.find(key => key !== openGroup))}
          selectedKeys={activeWorkspaceSection ? [activeWorkspaceSection.entries[0].path] : activeMenu?.path ? [activeMenu.path] : []}
          items={menuItems}
          shortcuts={searchShortcuts}
          onPreload={preloadPage}
          onClick={({ key, keyPath }) => {
            navigation.closeOnSelect();
            // Preserve the active subtab only when a section has multiple secondary pages.
            const keepSubtab = activeWorkspaceSection && activeWorkspaceSection.entries.length > 1
              && key === activeWorkspaceSection.entries[0].path && keyPath.length > 1;
            if (!keepSubtab) navigate(String(key));
          }}
        />
      </NavigationSidebar>
      <Layout>
        <Header className="admin-layout__header">
          <NavigationToggle navigation={navigation} />
          <Typography.Text className="admin-layout__title">
            {routeTitle}
          </Typography.Text>
          <Space size={12} className="admin-layout__actions">
            {!navigation.mobile && <Button aria-label={businessHomeLabel} onClick={() => navigate(businessHomePath)}>
              {businessHomeLabel}
            </Button>}
            <UserMenu label={me?.principal.displayName ?? '未登录'}
              compact={navigation.mobile} sessionKey={sessionVersion}
              tenantSelection={tenantSelection}
              items={[
                      ...(navigation.mobile ? [{ key: 'business-home', icon: <ArrowLeftOutlined />, label: businessHomeLabel }] : []),
                      {
                        key: 'account-security',
                        icon: <KeyOutlined />,
                        label: '账号安全'
                      },
                      {
                        key: 'change-password',
                        icon: <LockOutlined />,
                        label: '修改密码'
                      },
                      ...(navigation.mobile ? [{ key: 'logout', icon: <LogoutOutlined />, label: '退出', danger: true, disabled: logoutBlocked }] : [])
                    ]}
              onSelect={(key) => {
                      if (key === 'business-home') navigate(businessHomePath);
                      if (key === 'logout') requestLogout();
                      if (key === 'account-security') {
                        navigate(accountSecurityPath);
                      }
                      if (key === 'change-password') {
                        openPasswordDialog();
                      }
              }} />
            {!navigation.mobile && <Button
              icon={<LogoutOutlined aria-hidden />}
              disabled={logoutBlocked}
              onClick={requestLogout}
            >
              退出
            </Button>}
          </Space>
        </Header>
        <main id="console-main" ref={navigation.contentRef} onClickCapture={navigation.onContentClickCapture} tabIndex={-1} aria-label={routeTitle} className="admin-layout__content">
          {visibleMenuItems.length === 0 && !isAccountSecurity ? (
            <Empty description="暂无可访问菜单" />
          ) : (
            <Fragment key={sessionVersion}>
              {isAgentWorkspaceMenu(activeMenu) ? (
                <AgentWorkspace key={`${me?.app?.appId}:${me?.tenant.tenantId}`} visibleMenus={visibleMenuItems} activeMenu={activeMenu}><Outlet context={{ ...location, navigate }} /></AgentWorkspace>
              ) : <Outlet context={{ ...location, navigate }} />}
            </Fragment>
          )}
        </main>
        <Modal
          title="修改密码"
          open={passwordDialogOpen}
          onCancel={closePasswordDialog}
          onOk={() => void handlePasswordSubmit()}
          confirmLoading={changingPassword}
          cancelButtonProps={{ disabled: changingPassword }}
          closable={!changingPassword}
          maskClosable={!changingPassword}
          keyboard={!changingPassword}
          destroyOnHidden
        >
          <Form
            scrollToFirstError={{ focus: true }} form={passwordForm}
            layout="vertical"
            onValuesChange={() => setPasswordChangeError(null)}
          >
            {passwordChangeError && (
              <Alert message={passwordChangeError} showIcon type="error" style={{ marginBottom: 16 }} />
            )}
            <Form.Item
              label="当前密码"
              name="currentPassword"
              rules={[{ required: true, message: '请输入当前密码' }]}
            >
              <Input.Password autoComplete="current-password" />
            </Form.Item>
            <Form.Item
              label="新密码"
              name="newPassword"
              rules={[{ required: true, message: '请输入新密码' }]}
            >
              <Input.Password autoComplete="new-password" />
            </Form.Item>
            <Form.Item
              label="确认新密码"
              name="confirmPassword"
              dependencies={['newPassword']}
              rules={[
                { required: true, message: '请再次输入新密码' },
                ({ getFieldValue }) => ({
                  validator(_, value) {
                    if (!value || getFieldValue('newPassword') === value) {
                      return Promise.resolve();
                    }
                    return Promise.reject(new Error('两次输入的新密码不一致'));
                  }
                })
              ]}
            >
              <Input.Password autoComplete="new-password" />
            </Form.Item>
          </Form>
        </Modal>
      </Layout>
      </Layout>
    </PlatformConsoleAuthProvider>
  );
}

export function buildPlatformConsoleMenuItems(
  menuSource: PlatformConsoleMenuItem[],
  groupOrder: readonly string[] = PLATFORM_GROUP_ORDER
): MenuItem[] {
  const groups = new Map<string, MenuItem[]>();

  [...menuSource].filter(item => !isAgentWorkspaceMenu(item)).sort((left, right) => (left.navigationOrder ?? 0) - (right.navigationOrder ?? 0)).forEach((item) => {
    const menuItem: MenuItem = {
      key: item.path,
      icon: item.icon,
      label: item.label,
      title: item.label
    };

    groups.set(item.group, [...(groups.get(item.group) ?? []), menuItem]);
  });

  const workspaceSections = getAgentWorkspaceSections(menuSource);
  const workspaceEntry: MenuItem[] = workspaceSections.length ? [{
    key: AGENT_WORKSPACE_KEY,
    icon: platformMenuGroups.find(group => group.label === AGENT_WORKSPACE_LABEL)?.icon,
    label: AGENT_WORKSPACE_LABEL,
    children: workspaceSections.map(section => ({
      key: section.entries[0].path,
      icon: menuSource.find(menu => menu.key === section.entries[0].key)?.icon,
      label: section.label,
      title: section.label
    }))
  }] : [];

  return [...workspaceEntry, ...Array.from(groups.entries())
    .sort(([left], [right]) => orderedGroupIndex(left, groupOrder) - orderedGroupIndex(right, groupOrder))
    .map(([group, children]) => ({
      key: group,
      icon: platformMenuGroups.find(item => item.label === group)?.icon,
      label: group,
      children
    }))];
}

function orderedGroupIndex(group: string, groupOrder: readonly string[]) {
  const index = groupOrder.indexOf(group);
  return index === -1 ? groupOrder.length : index;
}

function defaultConsoleArea(tenantType?: PlatformTenantType): PlatformConsoleArea {
  return tenantType === 'ADMIN' ? 'PLATFORM_CONFIG' : 'RUNTIME_CENTER';
}

function defaultPasswordChangeErrorMessage(error: unknown) {
  return error instanceof Error ? error.message : '密码修改失败，请重试。';
}
