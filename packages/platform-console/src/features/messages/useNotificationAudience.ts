import { useCallback, useEffect, useState } from 'react';
import type { IamEmployeeOrganization, IamOrgUnit, IamRole } from '../../shared/api/iamApi';
import { listEmployeeOrganizations, listOrgUnits, listRoles } from '../../shared/api/iamApi';
import { MAX_PAGE_SIZE } from '../../shared/api/pageTypes';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import type { SelectOption } from './notificationRecipientModel';

type DirectoryPage = { options: SelectOption[]; hasNext?: boolean };
type Directory = DirectoryPage & { loading: boolean; failed: boolean; pageNo: number };
const emptyDirectory: Directory = { options: [], hasNext: false, loading: false, failed: false, pageNo: 0 };

async function loadUsers(pageNo: number): Promise<DirectoryPage> {
  const page = await listEmployeeOrganizations({ pageNo, pageSize: MAX_PAGE_SIZE });
  return {
    options: page.items.filter((item) => item.status === 'ACTIVE').map(toEmployeeOption),
    hasNext: page.hasNext
  };
}

async function loadRoles(): Promise<DirectoryPage> {
  const roles = await listRoles();
  return {
    options: roles.filter((item) => item.status === 'ACTIVE' && item.userType === 'INTERNAL').map(toRoleOption)
  };
}

async function loadOrganizations(): Promise<DirectoryPage> {
  const orgs = await listOrgUnits();
  return { options: orgs.filter((item) => item.status === 'ACTIVE').map(toOrgOption) };
}

function useDirectory(active: boolean, fetchPage: (pageNo: number) => Promise<DirectoryPage>) {
  const [state, setState] = useState(emptyDirectory);
  const requests = useRequestEpoch();
  const load = useCallback(
    async (pageNo: number) => {
      const current = requests.begin('directory');
      setState((previous) => ({ ...previous, failed: false, loading: true }));
      try {
        const page = await fetchPage(pageNo);
        if (!current()) return;
        setState((previous) => {
          const items = pageNo > 1 ? [...previous.options, ...page.options] : page.options;
          const options = [...new Map(items.map((item) => [item.value, item])).values()];
          return { options, hasNext: page.hasNext, loading: false, failed: false, pageNo };
        });
      } catch {
        if (current()) setState((previous) => ({ ...previous, loading: false, failed: true }));
      }
    },
    [fetchPage, requests]
  );

  useEffect(() => {
    if (active) void load(1);
    else setState(emptyDirectory);
    return () => requests.invalidate('directory');
  }, [active, requests, load]);

  return {
    ...state,
    loadNext: () => {
      if (active && !state.loading) void load(state.pageNo + 1);
    }
  };
}

export type IamAudienceOptionsState = ReturnType<typeof useNotificationAudience>;

export function useNotificationAudience(enabled: boolean) {
  const { me, rolesSet } = useAuth();
  const allowed = usePermission(['iam:role:read']) && hasAllDataScopes(['iam:role'], me?.dataScopes ?? [], rolesSet);
  const users = useDirectory(enabled && allowed, loadUsers);
  const roles = useDirectory(enabled && allowed, loadRoles);
  const orgs = useDirectory(enabled && allowed, loadOrganizations);
  const failed = [users.failed && '用户', roles.failed && '角色', orgs.failed && '组织'].filter(Boolean);
  return {
    allowed,
    users,
    roles,
    orgs,
    error: !allowed
      ? '无权读取 IAM 受众目录。已配置的受众保留不变。'
      : failed.length
        ? failed.join('、') + '候选加载失败，已保留其他选项。'
        : undefined,
    retry: () => {
      if (users.failed) users.loadNext();
      if (roles.failed) roles.loadNext();
      if (orgs.failed) orgs.loadNext();
    }
  };
}

function toEmployeeOption(employee: IamEmployeeOrganization): SelectOption {
  const primaryLabel = employee.displayName || employee.username || employee.userId;
  const secondaryLabel = employee.username && employee.username !== primaryLabel ? ` · ${employee.username}` : '';
  return {
    label: `${primaryLabel}${secondaryLabel}`,
    value: employee.userId
  };
}

function toRoleOption(role: IamRole): SelectOption {
  return {
    label: `${role.roleName} · ${role.roleCode}`,
    value: role.roleId
  };
}

function toOrgOption(orgUnit: IamOrgUnit): SelectOption {
  return {
    label: orgUnit.orgName,
    value: orgUnit.orgId
  };
}
