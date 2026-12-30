import { ConsoleTabs, ConsoleTree, type ConsoleTreeNode, DraftRouteGuard, useConfirmAction, useDraftNavigationGuard, usePageFeedback, useRequestEpoch, useSubmissionLock } from '@saasforge/platform-console';

import { IamDetailHeader } from '../IamDetailHeader';
import { userTypeName } from '../IamPresentation';
import { Alert, Button, Card, Checkbox, Space, Tag, Typography } from 'antd';
import { forwardRef, useCallback, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { Key, Ref } from 'react';

import { ApiError } from '../../../shared/api/httpClient';
import type { IamPermission, IamRole, IamPermissionArea, IamRoleMenuPermissionView } from '../../../shared/api/iamApi';
import { listRoleMenuPermissions, replaceRolePermissions } from '../../../shared/api/iamApi';
import { RoleDataScopesTab } from './RoleDataScopesTab';
import { RoleUsersTab } from './RoleUsersTab';
import type { IamRolePermissionMenu as RolePermissionMenuGroup } from '../../../shared/api/iamApi';
import { actionInherited, menuBindingState, resolveMenuBinding, selectMenuGrantIds } from './rolePermissionBinding';
import type { MenuPermissionBinding } from './rolePermissionBinding';

type RoleDetailPanelProps = {
  role: IamRole;
  area: IamPermissionArea;
  canManageRole: boolean;
  canGrantRole: boolean;
  onBack: () => void;
};

export type RoleDetailNavigation = { discard: (transition: () => void) => void };

export const RoleDetailPanel = forwardRef<RoleDetailNavigation, RoleDetailPanelProps>(function RoleDetailPanel(props, ref) {
  return <RoleDetailContent key={`${props.area}:${props.role.roleId}`} {...props} navigationRef={ref} />;
});

function RoleDetailContent({ role, area, canManageRole, canGrantRole, onBack, navigationRef }: RoleDetailPanelProps & {
  navigationRef: Ref<RoleDetailNavigation>;
}) {
  const confirm = useConfirmAction();
  const [savedPermissionIds, setSavedPermissionIds] = useState<string[]>([]);
  const { isLocked: isSaving, pending: saving, run: runSave } = useSubmissionLock();
  const leaving = useRef(false);
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [menuGroups, setMenuGroups] = useState<RolePermissionMenuGroup[]>([]);
  const [permissions, setPermissions] = useState<IamPermission[]>([]);
  const [selectedPermissionIds, setSelectedPermissionIds] = useState<string[]>([]);
  const [revision, setRevision] = useState('');
  const [expandedKeys, setExpandedKeys] = useState<Key[]>([]);
  const [saveIssue, setSaveIssue] = useState<'failed' | 'unchanged' | 'unverified'>();
  const verifyOnly = saveIssue === 'unverified';
  const refreshButton = useRef<HTMLButtonElement>(null);
  const saveButton = useRef<HTMLButtonElement>(null);
  const afterSave = useRef(false);
  const [conflict, setConflict] = useState('');
  const [permissionsLoading, setPermissionsLoading] = useState(true);
  const [permissionsError, setPermissionsError] = useState<'forbidden' | 'failed'>();
  const [scopeReviewOpen, setScopeReviewOpen] = useState(false);
  const [activeTab, setActiveTab] = useState('permissions');

  const applyView = useCallback((response: IamRoleMenuPermissionView) => {
    if (response.area !== area) throw new Error('Menu area mismatch');
    setRevision(response.revision);
    setMenuGroups(response.menus);
    setPermissions(response.permissions);
    setSelectedPermissionIds(response.permissionIds);
    setSavedPermissionIds(response.permissionIds);
    setSaveIssue(undefined);
  }, [area]);

  const loadFunctionalPermissions = useCallback(async () => {
    const isCurrent = requests.begin('loadFunctionalPermissions');
    setPermissionsLoading(true);
    setPermissionsError(undefined);
    setConflict('');
    try {
      const response = await listRoleMenuPermissions(role.roleId, area);
      if (isCurrent()) applyView(response);
    } catch (error) {
      if (!isCurrent()) return;
      setPermissionsError(error instanceof ApiError && error.status === 403 ? 'forbidden' : 'failed');
    } finally {
      if (isCurrent()) setPermissionsLoading(false);
    }
  }, [applyView, area, requests, role.roleId]);

  useEffect(() => {
    void loadFunctionalPermissions();
  }, [loadFunctionalPermissions]);

  const permissionByCode = useMemo(
    () => new Map(permissions.map((permission) => [permission.permissionCode, permission])),
    [permissions]
  );
  const selectedPermissionIdSet = useMemo(() => new Set(selectedPermissionIds), [selectedPermissionIds]);

  function matchesSelection(ids: string[]) {
    return ids.length === selectedPermissionIdSet.size && ids.every(id => selectedPermissionIdSet.has(id));
  }
  const dirty = !matchesSelection(savedPermissionIds);
  useLayoutEffect(() => {
    if (saving || !afterSave.current) return;
    afterSave.current = false;
    const save = saveButton.current;
    if (!save || (document.activeElement !== document.body && document.activeElement !== save)) return;
    (save.disabled ? refreshButton.current : save)?.focus();
  }, [saving, dirty, conflict, saveIssue, permissionsLoading]);

  const navigation = useDraftNavigationGuard(dirty, undefined, { pending: saving });

  const discard = useCallback(async (transition: () => void, refresh = false) => {
    if (isSaving() || leaving.current) return;
    const isCurrent = requests.begin('discardPermissions');
    leaving.current = true;
    try {
      if (dirty && !await confirm({
        title: '放弃未保存的权限修改？',
        content: refresh ? '刷新将重新载入已保存的权限。' : '离开后，本次权限修改将丢失。',
        okText: refresh ? '放弃并刷新' : '放弃修改',
        cancelText: '继续编辑',
        danger: true
      })) return;
      if (!isCurrent() || isSaving()) return;
      if (dirty) {
        setSelectedPermissionIds(savedPermissionIds);
        setSaveIssue(undefined);
      }
      transition();
    } finally {
      leaving.current = false;
    }
  }, [confirm, dirty, isSaving, requests, savedPermissionIds]);
  useImperativeHandle(navigationRef, () => ({ discard }), [discard]);

  function changeTab(nextTab: string) {
    if (nextTab !== activeTab) void discard(() => {
      if (verifyOnly) void loadFunctionalPermissions();
      setActiveTab(nextTab);
    });
  }

  function togglePermission(permissionId: string, checked: boolean) {
    if (isSaving() || verifyOnly) return;
    setSaveIssue(undefined);
    setSelectedPermissionIds((current) => {
      if (checked) {
        return current.includes(permissionId) ? current : [...current, permissionId];
      }
      return current.filter((value) => value !== permissionId);
    });
  }

  async function reconcilePermissions(isCurrent: () => boolean, outdated: boolean) {
    try {
      const latest = await listRoleMenuPermissions(role.roleId, area);
      if (!isCurrent()) return;
      if (latest.area !== area) throw new Error('Menu area mismatch');
      if (!outdated && matchesSelection(latest.permissionIds)) {
        applyView(latest);
        message.success('已核对，当前授权与本次选择一致');
        return;
      }
      if (!outdated && latest.revision === revision) {
        setSaveIssue('unchanged');
        return;
      }
      const names = new Map([...permissions, ...latest.permissions].map(p => [p.permissionId, p.permissionName]));
      const labels = (ids: string[]) => ids.map(id => names.get(id) ?? id).join('、');
      const added = latest.permissionIds.filter(id => !savedPermissionIds.includes(id));
      const removed = savedPermissionIds.filter(id => !latest.permissionIds.includes(id));
      setSaveIssue(undefined);
      setConflict([
        added.length && '服务器已授予 ' + labels(added),
        removed.length && '服务器已撤销 ' + labels(removed)
      ].filter(Boolean).join('。') || '权限目录或菜单绑定已更新');
    } catch {
      if (!isCurrent()) return;
      if (outdated) setConflict('暂时无法读取最新权限');
      else setSaveIssue('unverified');
    }
  }

  async function savePermissions() {
    if (!canManageRole || !dirty || !revision || conflict || permissionsLoading || permissionsError || leaving.current) return;
    await runSave(async () => {
      const isCurrent = requests.begin('savePermissions');
      afterSave.current = true;
      if (verifyOnly) return reconcilePermissions(isCurrent, false);
      setSaveIssue(undefined);
      try {
        await replaceRolePermissions(role.roleId, selectedPermissionIds, area, revision);
        if (!isCurrent()) return;
        setSavedPermissionIds(selectedPermissionIds);
        message.success('角色功能权限已保存');
        await loadFunctionalPermissions();
      } catch (error) {
        if (!isCurrent()) return;
        if (error instanceof ApiError && (error.status === 409 || error.kind === 'network' || error.kind === 'server')) {
          await reconcilePermissions(isCurrent, error.status === 409);
        } else {
          setSaveIssue('failed');
        }
      }
    });
  }

  function toggleMenuPermissions(binding: MenuPermissionBinding, checked: boolean) {
    if (isSaving() || verifyOnly) return;
    setSaveIssue(undefined);
    setSelectedPermissionIds(current => selectMenuGrantIds(binding, current, checked));
  }

  function renderPermission(permission: IamPermission, label: string, inheritedFromMenu = false) {
    const disabled = permission.status !== 'ACTIVE';
    return (
      <Checkbox
        key={`${permission.permissionId}-${label}`}
        checked={inheritedFromMenu || selectedPermissionIdSet.has(permission.permissionId)}
        disabled={saving || verifyOnly || inheritedFromMenu || disabled || !canManageRole}
        onChange={(event) => togglePermission(permission.permissionId, event.target.checked)}
      >
        {label}
      </Checkbox>
    );
  }

  function permissionTreeData(): ConsoleTreeNode[] {
    const directories = new Map<string, { title: string; key: string; children: ConsoleTreeNode[] }>();

    menuGroups.forEach((group) => {
      const directory = directories.get(group.directoryName) ?? {
        title: group.directoryName,
        key: `directory:${group.directoryName}`,
        children: []
      };
      directories.set(group.directoryName, directory);

      directory.children.push(toMenuTreeNode(group));
    });

    return Array.from(directories.values());
  }

  function toMenuTreeNode(group: RolePermissionMenuGroup): ConsoleTreeNode {
    const binding = resolveMenuBinding(group, permissionByCode);
    const { checked, partial: indeterminate, canToggle } = menuBindingState(binding, selectedPermissionIdSet, permissionByCode);
    const children = [
      ...binding.childBindings.map((childBinding) => toMenuTreeNode(childBinding.group)),
      ...binding.actionPermissions.map((permission) => ({
        key: `permission:${group.menuKey}:${permission.permissionId}`,
        label: permission.permissionName,
        title: renderPermission(permission, permission.permissionName, actionInherited(permission, selectedPermissionIdSet, permissionByCode))
      }))
    ];

    return {
      key: `menu:${group.menuKey}`,
      label: group.menuName,
      title: (
        <Space direction="vertical" size={4}>
          <Checkbox
            checked={checked}
            indeterminate={indeterminate}
            disabled={saving || verifyOnly || !canToggle || !canManageRole}
            onChange={(event) => toggleMenuPermissions(binding, event.target.checked)}
          >
            {group.menuName}
          </Checkbox>
          {!canToggle && binding.childBindings.length === 0 && (
            <Typography.Text type="secondary">当前未配置资源全部权限，可单独选择操作权限</Typography.Text>
          )}
        </Space>
      ),
      children
    };
  }

  return <>{feedbackError}
    {navigation.hasRouter && <DraftRouteGuard blocked={dirty} pending={saving} />}
    {scopeReviewOpen && <RoleDataScopesTab
      role={role}
      canManageRole={canManageRole}
      permissionsDirty={dirty}
      savedCodes={permissionsLoading || permissionsError || conflict || verifyOnly ? undefined : new Set(permissions.filter(permission => permission.status === 'ACTIVE' && savedPermissionIds.includes(permission.permissionId))
        .map(permission => permission.permissionCode))}
      onClose={() => setScopeReviewOpen(false)}
    />}
    {(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <IamDetailHeader title="角色详情" backLabel="返回角色管理" busy={saving} onBack={() => void discard(onBack)}>
        <Space wrap>
          <Typography.Text strong>{role.roleName}</Typography.Text>
          <Tag color="blue">{role.roleCode}</Tag>
          <Typography.Text type="secondary">{userTypeName(role.userType)}</Typography.Text>
        </Space>
      </IamDetailHeader>
      <ConsoleTabs tabListLabel="角色配置"
        activeKey={activeTab}
        onChange={changeTab}
        items={[
          {
            key: 'permissions',
            label: '功能权限',
            disabled: saving && activeTab !== 'permissions',
            children: (
              <Card
                title="菜单与功能权限"
                extra={(
                  <Space>
                    <Button ref={refreshButton} disabled={saving} onClick={() => void discard(() => void loadFunctionalPermissions(), true)}>刷新</Button>
                    <Button
                      ref={saveButton}
                      type="primary"
                      disabled={!canManageRole || !dirty || !revision || Boolean(conflict) || permissionsLoading || Boolean(permissionsError)}
                      loading={saving}
                      onClick={() => void savePermissions()}
                    >
                      {verifyOnly ? '核对保存结果' : '保存功能权限'}
                    </Button>
                  </Space>
                )}
              >
                <Space direction="vertical" size={16} style={{ width: '100%' }}>
                  <Typography.Text type="secondary">当前维护{area === 'BUSINESS' ? '业务菜单与运行中心' : '平台配置菜单'}。共用菜单及操作权限在任一平台修改均同步生效。勾选菜单授予所属资源当前及未来的全部操作；关联资源仅授予明确列出的操作。数据范围仍需单独配置。</Typography.Text>
                  <Button disabled={saving} onClick={() => setScopeReviewOpen(true)}>核对数据范围</Button>
                  {saveIssue === 'failed' && <Alert type="error" showIcon message="角色功能权限保存失败，已保留本地选择，请重试。" />}
                  {saveIssue === 'unchanged' && <Alert type="warning" showIcon message="已核对，本次修改尚未生效。已保留本地选择，可重新保存。" />}
                  {verifyOnly && <Alert type="warning" showIcon message="未能核对保存结果，请再次核对。核对只读取当前授权，不会重新提交。" />}
                  {conflict && <Alert type="warning" showIcon message="功能权限已变化，本次未保存"
                    description={conflict + '。已保留本地选择，请记录要保留的修改，再刷新核对。'} />}
                  {permissionsError === 'forbidden' && <Alert type="info" showIcon message="无权读取功能权限目录，仍可单独核对数据范围。" />}
                  {permissionsError === 'failed' && <Alert type="error" showIcon message="角色功能权限加载失败，请重试。" />}
                  {permissionsLoading ? <Typography.Text type="secondary">正在加载权限...</Typography.Text> : !permissionsError && (
                    <ConsoleTree
                      aria-label="角色功能权限"
                      expandedKeys={expandedKeys}
                      onExpand={setExpandedKeys}
                      selectable={false}
                      treeData={permissionTreeData()}
                    />
                  )}
                </Space>
              </Card>
            )
          },
          {
            key: 'users',
            label: '用户',
            disabled: saving,
            children: <RoleUsersTab roleId={role.roleId} canGrantRole={canGrantRole} />
          }
        ]}
      />
    </Space>
  )}</>;
}
