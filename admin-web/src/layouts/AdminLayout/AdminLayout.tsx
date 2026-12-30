import { NavigationMenu, NavigationSidebar, NavigationToggle, SkipToContent, useConsoleNavigation, UserMenu, useFeedback, useGuardedLogout, useSubmissionLock, useTenantMenu, validateForm } from '@saasforge/platform-console';
import { KeyOutlined, LockOutlined, LogoutOutlined, ToolOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Form, Input, Layout, Modal, Space, Spin, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import { Outlet, useLocation, useMatch, useNavigate } from 'react-router-dom';
import saasforgeMark from '../../assets/brand/saasforge-mark.svg';

import { ACCOUNT_SECURITY_PATH } from '../../features/auth/tenantSwitchLanding';
import { useAuth } from '../../features/auth/AuthProvider';
import { passwordChangeErrorMessage } from '../../features/auth/passwordChangeErrorMessage';
import { changeOwnPassword } from '../../shared/api/authApi';
import {
  adminMenuItems,
  filterMenuItemsByPermissions,
  getMenuItemByPath
} from '../../features/menu/adminMenu';
import {
  canOpenPlatformConsole,
  canOpenRuntimeCenter,
  firstPlatformPath,
  firstRuntimeCenterPath
} from '../../features/menu/platformMenu';


const { Header } = Layout;

type MenuItem = Required<MenuProps>['items'][number];
const MENU_GROUP_ORDER = [
  '概览',
  '系统与权限'
];

type ChangePasswordFormValues = {
  currentPassword: string;
  newPassword: string;
  confirmPassword: string;
};

export function buildMenuItems(
  menuSource = adminMenuItems,
  groupOrder: readonly string[] = MENU_GROUP_ORDER
): MenuItem[] {
  const groups = new Map<string, MenuItem[]>();

  menuSource.forEach((item) => {
    const menuItem: MenuItem = {
      key: item.path,
      icon: item.icon,
      label: item.label,
      title: item.label
    };

    groups.set(item.group, [...(groups.get(item.group) ?? []), menuItem]);
  });

  return Array.from(groups.entries())
    .sort(([left], [right]) => orderedGroupIndex(left, groupOrder) - orderedGroupIndex(right, groupOrder))
    .map(([group, children]) => ({
      key: group,
      type: 'group',
      label: group,
      children
    }));
}

function orderedGroupIndex(group: string, groupOrder: readonly string[]) {
  const index = groupOrder.indexOf(group);
  return index === -1 ? groupOrder.length : index;
}

export function AdminLayout({ preloadPage }: { preloadPage?: (path: string) => void }) {
  const location = useLocation();
  const navigate = useNavigate();
  const [passwordForm] = Form.useForm<ChangePasswordFormValues>();
  const { message } = useFeedback();
  const passwordSubmission = useSubmissionLock();
  const sessionRef = useRef<string | null>(null);
  const [passwordDialogOpen, setPasswordDialogOpen] = useState(false);
  const changingPassword = passwordSubmission.pending;
  const [passwordChangeError, setPasswordChangeError] = useState<string | null>(null);
  const auth = useAuth();
  const {
    me,
    sessionVersion,
    permissionsSet,
    rolesSet,
    logout,
    isInitializing
  } = auth;
  const tenantSelection = useTenantMenu(auth);
  const menuSource = adminMenuItems;
  const visibleMenuItems = useMemo(
    () => filterMenuItemsByPermissions(
      menuSource,
      permissionsSet,
      rolesSet,
      me?.tenant.tenantType
    ),
    [me?.tenant.tenantType, menuSource, permissionsSet, rolesSet]
  );
  const menuItems = useMemo(() => buildMenuItems(visibleMenuItems), [visibleMenuItems]);
  const searchShortcuts = useMemo(() => [
    { path: ACCOUNT_SECURITY_PATH, label: '账号安全 · API Key' },
    ...visibleMenuItems.flatMap(menu => (menu.children ?? []).map(item => ({
      path: item.key === 'rbac-roles' ? menu.path + '?tab=roles' : item.path,
      label: menu.label + ' · ' + item.label
    })))
  ], [visibleMenuItems]);
  const activeMenu = getMenuItemByPath(location.pathname, menuSource);
  const isAccountSecurity = Boolean(useMatch(ACCOUNT_SECURITY_PATH));
  const routeTitle = isAccountSecurity ? '账号安全' : (activeMenu?.label ?? '平台管理后台');
  const navigation = useConsoleNavigation(routeTitle);
  sessionRef.current = sessionVersion;
  const previousSession = useRef(sessionVersion);
  useEffect(() => {
    if (previousSession.current === sessionVersion) return;
    previousSession.current = sessionVersion;
    setPasswordDialogOpen(false);
    setPasswordChangeError(null);
    if (passwordDialogOpen) passwordForm.resetFields();
  }, [sessionVersion, passwordForm, passwordDialogOpen]);
  const tenantType = me?.tenant.tenantType;
  const isAdminTenant = tenantType === 'ADMIN';

  const { requestLogout, logoutBlocked } = useGuardedLogout(() => {
    logout();
    navigate('/login');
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

  return (
    <Layout className="admin-layout" hasSider={!navigation.mobile}>
      <SkipToContent navigation={navigation} />
      <NavigationSidebar navigation={navigation}>
        <div className="admin-layout__brand">
          <img className="admin-layout__brand-mark" src={saasforgeMark} alt="" />
          <div>
            <Typography.Text className="admin-layout__brand-name">
              SaaSForge
            </Typography.Text>
            <div className="admin-layout__brand-subtitle">平台管理后台</div>
          </div>
        </div>
        <NavigationMenu
          key={sessionVersion}
          navigation={navigation}
          theme="light"
          mode="inline"
          selectedKeys={activeMenu?.path ? [activeMenu.path] : []}
          items={menuItems}
          shortcuts={searchShortcuts}
          onPreload={preloadPage}
          onClick={({ key }) => { navigation.closeOnSelect(); navigate(String(key)); }}
        />
      </NavigationSidebar>
      <Layout>
        <Header className="admin-layout__header">
          <NavigationToggle navigation={navigation} />
          <Typography.Text className="admin-layout__title">
            {routeTitle}
          </Typography.Text>
          <Space size={12} className="admin-layout__actions">
            <UserMenu label={me?.principal.displayName ?? '未登录'}
              compact={navigation.mobile} sessionKey={sessionVersion}
              tenantSelection={tenantSelection}
              items={[
                      ...(isAdminTenant && canOpenPlatformConsole(permissionsSet, rolesSet, tenantType)
                        ? [{ key: 'platform-config', icon: <ToolOutlined />, label: '平台配置' }]
                        : []),
                      ...(!isAdminTenant && canOpenRuntimeCenter(permissionsSet, rolesSet, tenantType)
                        ? [{ key: 'runtime-center', icon: <ToolOutlined />, label: '运行中心' }]
                        : []),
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
                      if (key === 'logout') requestLogout();
                      if (key === 'platform-config') {
                        const path = firstPlatformPath(permissionsSet, rolesSet, tenantType);
                        if (path) {
                            navigate(path);
                        }
                      }
                      if (key === 'runtime-center') {
                        const path = firstRuntimeCenterPath(permissionsSet, rolesSet, tenantType);
                        if (path) {
                            navigate(path);
                        }
                      }
                      if (key === 'account-security') {
                        navigate(ACCOUNT_SECURITY_PATH);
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
              <Outlet context={{ ...location, navigate }} />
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
  );
}
