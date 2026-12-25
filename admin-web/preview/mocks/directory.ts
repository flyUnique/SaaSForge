import type {
  IamDataScope,
  IamTenantAppInitializationTemplateVersion
} from '../../../packages/platform-console/src/shared/api/iamApi';
import type { PermissionCatalog } from './security';
import { dataScopeKey } from '../../../packages/platform-console/src/features/tenant-initialization/initializationModel';
import { normalizeIamAudienceConfig } from '../../../packages/platform-console/src/features/messages/notificationRecipientModel';
import {
  businessMenuDefinitions,
  platformMenuDefinitions,
  type MenuDefinition
} from '../../../packages/platform-console/src/iam/consoleMenuCatalog';
import { advance, keywordMatches, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();
const active = () => ({ status: 'ACTIVE', createdAt: now(), updatedAt: now() });

export function createDirectory(tenantId: string, permissionsFor: PermissionCatalog, appId: string) {
  const permissions = permissionsFor(appId);
  let sequence = 3000;
  const next = () => String(++sequence);
  const orgs = ['总部', '产品部', '研发部', '运营部'].map((orgName, i) => ({
    ...active(),
    tenantId,
    orgId: String(11 + i),
    orgName,
    orgCode: 'org-' + i,
    orgType: i ? 'DEPARTMENT' : 'PLATFORM',
    path: i ? '/11/' + (11 + i) + '/' : '/11/',
    level: i ? 2 : 1,
    parentId: i ? '11' : undefined,
    sortNo: i,
    leaderUserId: i ? undefined : '1001'
  }));
  const positions: Fields[] = orgs.map((org, index) => ({
    ...active(),
    tenantId,
    orgId: org.orgId,
    positionId: String(index + 101),
    positionName: '成员',
    positionCode: 'member-' + index
  }));
  const roles: Fields[] = [
    ['SUPER_ADMIN', '超级管理员'],
    ['MEMBER', '成员'],
    ['AUDITOR', '审计员']
  ].map(([roleCode, roleName], i) => ({
    ...active(),
    tenantId,
    roleId: String(i + 101),
    roleCode,
    roleName,
    userType: 'INTERNAL'
  }));
  const scopes: IamDataScope[] = (['SELF', 'DEPARTMENT', 'ALL'] as const).map((scopeType, i) => ({
    tenantId,
    dataScopeId: String(i + 21),
    resourceCode: 'bi:dashboard',
    scopeType
  }));
  const roleScopes = new Map<string, string[]>([['102', ['21']]]);
  type RoleAccess = Map<string, { revision: string; permissionIds: string[] }>;
  const accessByApp = new Map<string, RoleAccess>();
  function permissionAccess(targetAppId: string) {
    let grants = accessByApp.get(targetAppId);
    if (!grants) {
      grants = new Map();
      accessByApp.set(targetAppId, grants);
    }
    return grants;
  }
  const access = permissionAccess(appId);
  // Roles and data scopes belong to the tenant. Permission grants also carry the target app.
  function applyInitialization(version: IamTenantAppInitializationTemplateVersion) {
    const plannedRoles = new Map<string, Fields>();
    const plannedScopes = new Map<string, IamDataScope>();
    for (const definition of version.roles) {
      const role = roles.find((row) => row.roleCode === definition.roleCode);
      if (role && role.userType !== definition.userType)
        throw new MockFailure(
          `initialization conflict for template version ${version.versionId}, role ${definition.roleCode}: expected ${definition.userType}, found ${role.userType}`,
          409,
          'IAM_TENANT_APP_INIT_ROLE_CONFLICT'
        );
      plannedRoles.set(definition.roleCode, role ?? { ...definition, ...active(), tenantId, roleId: next() });
    }
    for (const definition of version.dataScopes) {
      const key = dataScopeKey(definition);
      const existing = scopes.find((row) => dataScopeKey(row) === key);
      plannedScopes.set(key, existing ?? { ...definition, tenantId, dataScopeId: next() });
    }
    const roleIdFor = (code: string) => {
      const role = plannedRoles.get(code);
      if (!role) throw new MockFailure('初始化配置引用的角色未定义：' + code);
      return String(role.roleId);
    };
    const scopeGrants = version.roleDataScopeGrants.map((grant) => {
      const scope = plannedScopes.get(dataScopeKey(grant));
      if (!scope) throw new MockFailure('初始化配置引用的数据范围未定义');
      return { roleId: roleIdFor(grant.roleCode), id: scope.dataScopeId };
    });
    const targetPermissions = permissionsFor(version.appId);
    const permissionGrants = version.rolePermissionGrants.map((grant) => {
      const permission = record(targetPermissions, (item) => item.permissionCode === grant.permissionCode);
      return { roleId: roleIdFor(grant.roleCode), id: String(permission.permissionId) };
    });

    for (const role of plannedRoles.values()) if (!roles.includes(role)) roles.push(role);
    for (const scope of plannedScopes.values()) if (!scopes.includes(scope)) scopes.push(scope);
    let roleDataScopeGrantCount = 0;
    for (const { roleId, id } of scopeGrants) {
      const ids = roleScopes.get(roleId) ?? [];
      if (ids.includes(id)) continue;
      roleScopes.set(roleId, [...ids, id]);
      roleDataScopeGrantCount++;
    }
    const selectedApp = permissionAccess(version.appId);
    let rolePermissionGrantCount = 0;
    for (const { roleId, id } of permissionGrants) {
      const selection = selectedApp.get(roleId) ?? { revision: '1', permissionIds: [] };
      if (selection.permissionIds.includes(id)) continue;
      selectedApp.set(roleId, {
        revision: String(Number(selection.revision) + 1),
        permissionIds: [...selection.permissionIds, id]
      });
      rolePermissionGrantCount++;
    }
    return {
      roleCount: plannedRoles.size,
      dataScopeCount: plannedScopes.size,
      rolePermissionGrantCount,
      roleDataScopeGrantCount
    };
  }

  function menuCatalog(area: unknown) {
    const allowed = area === 'BUSINESS' ? 'RUNTIME_CENTER' : 'PLATFORM_CONFIG';
    const source: MenuDefinition[] = platformMenuDefinitions.filter(
      (item) => item.consoleAreas?.includes(allowed) ?? item.consoleArea === allowed
    );
    if (area === 'BUSINESS') source.unshift(...businessMenuDefinitions);
    const codes = new Set<string>();
    const resources = new Set<string>();
    function menu(item: MenuDefinition): Fields {
      const menuPermissionCodes = item.requiredPermissions ?? (item.permissionCode ? [item.permissionCode] : []);
      const actionPermissionCodes = item.actionPermissionCodes ?? [];
      menuPermissionCodes.forEach((code) => resources.add(code.split(':').slice(0, -1).join(':')));
      actionPermissionCodes.forEach((code) => codes.add(code));
      return {
        directoryName: item.group,
        menuKey: item.key,
        menuName: item.label,
        menuPermissionCodes,
        actionPermissionCodes,
        children: item.children?.map(menu) ?? []
      };
    }
    const menus = source.map(menu);
    const directory = permissions.filter(
      (item) => codes.has(String(item.permissionCode)) || resources.has(String(item.resourceCode))
    );
    return { menus, permissions: directory };
  }
  const users = Array.from({ length: 28 }, (_, index) => ({
    ...active(),
    tenantId,
    userId: String(index + 1001),
    username: index ? 'employee' + index : 'admin',
    displayName: ['常飞', '周宁', '王珊', '李言'][index] ?? '员工 ' + (index + 1),
    userType: 'INTERNAL'
  }));
  const assignments = new Map(
    users.map((user, i) => [user.userId, new Set([i === 0 ? '101' : i === 1 ? '103' : '102'])])
  );
  const adminRoleId = String(record(roles, (role) => role.roleCode === 'SUPER_ADMIN').roleId);
  const isAdmin = (userId: string) => assignments.get(userId)?.has(adminRoleId);

  function checkRoleUpdate(userId: string, selected: Set<string>) {
    const user = record(users, (row) => row.userId === userId);
    for (const roleId of selected) {
      const role = record(roles, (row) => row.roleId === roleId);
      if (role.userType !== user.userType)
        throw new MockFailure('角色与用户类型不一致', 400, 'IAM_ROLE_USER_TYPE_MISMATCH');
    }
    if (
      isAdmin(userId) &&
      !selected.has(adminRoleId) &&
      !users.some((other) => other.userId !== userId && other.status === 'ACTIVE' && isAdmin(other.userId))
    ) {
      throw new MockFailure('至少保留一位已启用的超级管理员', 409, 'IAM_LAST_SUPER_ADMIN_REQUIRED');
    }
  }

  function replaceRoles(userId: string, selected: Set<string>) {
    checkRoleUpdate(userId, selected);
    assignments.set(userId, selected);
  }
  const members: Fields[] = users.map((user, i) => ({
    ...active(),
    tenantId,
    userId: user.userId,
    memberId: String(100 + i),
    orgId: orgs[i % orgs.length].orgId,
    primaryMember: true,
    leader: i === 0,
    positionId: positions[i % positions.length].positionId
  }));

  const orgById = (id: unknown) => record(orgs, (org) => org.orgId === id);
  function employee(user: (typeof users)[number]) {
    const organizationMemberships = members
      .filter((member) => member.userId === user.userId)
      .map((member) => ({
        primaryMember: member.primaryMember,
        ...member,
        orgName: orgById(member.orgId).orgName,
        positionName: positions.find((position) => position.positionId === member.positionId)?.positionName
      }));
    return {
      ...user,
      organizationMemberships,
      primaryOrganization: organizationMemberships.find((item) => item.primaryMember)
    };
  }
  function assign(input: Fields) {
    orgById(input.orgId);
    const current = members.filter((member) => member.userId === input.userId);
    const primaryMember = !current.length || !!input.primaryMember;
    if (primaryMember)
      current.forEach((member) => {
        member.primaryMember = false;
      });
    let member = current.find((item) => item.orgId === input.orgId);
    if (!member) {
      member = { ...active(), tenantId, memberId: next(), userId: input.userId, orgId: input.orgId, leader: false };
      members.push(member);
    }
    Object.assign(member, input, { primaryMember, updatedAt: now() });
    return member;
  }
  function removeMember(userId: unknown, orgId: unknown) {
    const index = members.findIndex((row) => row.userId === userId && row.orgId === orgId);
    if (index !== -1) members.splice(index, 1);
    const rest = members.filter((member) => member.userId === userId);
    if (rest.length && !rest.some((member) => member.primaryMember)) rest[0].primaryMember = true;
  }
  function organization({ method, path, body, params }: DemoRequest) {
    const [, , kind, id, operation] = path.split('/');
    if (kind === 'positions' && method === 'POST') {
      const position = { ...active(), tenantId, ...body, positionId: next() };
      positions.unshift(position);
      return position;
    }
    if (kind === 'org-members' && method === 'POST') {
      if (!id) return assign(body);
      if (id === 'switch') {
        orgById(body.targetOrgId);
        if (body.sourceOrgId) removeMember(body.userId, body.sourceOrgId);
        assign({
          userId: body.userId,
          orgId: body.targetOrgId,
          positionId: body.targetPositionId,
          primaryMember: true
        });
        return null;
      }
    }
    if (kind !== 'org-units') return;
    if (method === 'GET' && !id)
      return orgs.map((org) => {
        const leader = users.find((user) => user.userId === org.leaderUserId);
        return { ...org, leader };
      });
    if (operation === 'positions') return positions.filter((item) => item.orgId === id);
    if (operation === 'members') return members.filter((item) => item.orgId === id);
    if (!id && method === 'POST') {
      const parent = body.parentId ? orgById(body.parentId) : undefined;
      const orgId = next();
      const org = {
        ...active(),
        tenantId,
        orgId,
        orgCode: 'org-' + orgId,
        orgName: String(body.orgName),
        orgType: String(body.orgType ?? 'DEPARTMENT'),
        parentId: parent?.orgId,
        path: (parent?.path ?? '/') + orgId + '/',
        sortNo: orgs.length,
        level: (parent?.level ?? 0) + 1,
        leaderUserId: body.leaderUserId as string | undefined
      };
      orgs.push(org);
      return org;
    }
    const org = orgById(id);
    if (method === 'PUT') return Object.assign(org, { leaderUserId: undefined }, body, { updatedAt: now() });
    if (method === 'DELETE') {
      if (!org.parentId) throw new MockFailure('不能删除根组织', 400, 'IAM_ORG_ROOT_DELETE_FORBIDDEN');
      const target = orgById(params.get('targetOrgId'));
      if (target.status !== 'ACTIVE' || target.path.startsWith(org.path))
        throw new MockFailure('请选择组织及其下级以外的迁移目标', 400, 'IAM_ORG_TARGET_INVALID');
      for (const child of orgs) {
        if (child.orgId === id || !child.path.startsWith(org.path)) continue;
        if (child.parentId === id) child.parentId = target.orgId;
        child.path = target.path + child.path.slice(org.path.length);
        child.level += target.level - org.level;
        child.updatedAt = now();
      }
      for (const position of positions)
        if (position.orgId === id) Object.assign(position, { orgId: target.orgId, updatedAt: now() });
      for (const member of members.filter((item) => item.orgId === id)) {
        const existing = members.find((row) => row.orgId === target.orgId && row.userId === member.userId);
        members.splice(members.indexOf(member), 1);
        assign({
          userId: member.userId,
          orgId: target.orgId,
          positionId: existing ? existing.positionId : member.positionId,
          primaryMember: !!member.primaryMember || !!existing?.primaryMember
        });
      }
      orgs.splice(orgs.indexOf(org), 1);
      return null;
    }
  }

  function employees({ method, body, params, path }: DemoRequest) {
    const [, , , id, op, orgId, action] = path.split('/');
    if (!id && method === 'GET') {
      const org = params.get('orgId');
      const selected = org && orgById(org);
      return pageOf(
        users
          .filter(
            (user) =>
              !selected ||
              members.some(
                (member) => member.userId === user.userId && orgById(member.orgId).path.startsWith(selected.path)
              )
          )
          .map(employee),
        params
      );
    }
    if (!id && method === 'POST') {
      if (users.some((item) => item.username === body.username)) throw new MockFailure('员工账号已存在');
      orgById(body.orgId);
      const user = {
        ...active(),
        tenantId,
        userId: next(),
        username: String(body.username),
        displayName: String(body.displayName),
        email: body.email,
        mobile: body.mobile,
        userType: 'INTERNAL'
      };
      users.unshift(user);
      assignments.set(user.userId, new Set());
      assign({ orgId: body.orgId, userId: user.userId, positionId: body.positionId, primaryMember: true });
      return user;
    }
    const user = record(users, (item) => item.userId === id);
    if (op === 'organizations') {
      const membership = record(members, (item) => item.userId === id && item.orgId === orgId);
      if (action === 'primary' && method === 'PUT') assign({ ...membership, primaryMember: true });
      else if (method === 'DELETE') {
        if (members.filter((row) => row.userId === id).length <= 1)
          throw new MockFailure('至少保留一个部门', 400, 'IAM_ORG_MEMBER_LAST_REMOVAL_FORBIDDEN');
        removeMember(id, orgId);
      } else return;
      return null;
    }
    if (method === 'GET')
      return { employee: employee(user), roles: roles.filter((role) => assignments.get(id)?.has(String(role.roleId))) };
    if (method === 'PUT')
      return Object.assign(user, {
        displayName: body.displayName,
        mobile: body.mobile,
        email: body.email,
        updatedAt: now()
      });
    if (method === 'DELETE') {
      if (isAdmin(id)) throw new MockFailure('不能删除超级管理员', 409, 'IAM_SUPER_ADMIN_DELETE_FORBIDDEN');
      assignments.delete(id);
      for (const member of members.filter((item) => item.userId === id)) removeMember(id, member.orgId);
      users.splice(users.indexOf(user), 1);
      return null;
    }
  }

  function roleActions({ path, method, params, body }: DemoRequest) {
    const [, , , roleId, action, userId] = path.split('/');
    if (!roleId && method === 'GET') return roles;
    if (!roleId && method === 'POST') {
      if (roles.some((row) => row.roleCode === body.roleCode)) throw new MockFailure('角色编码重复');
      const role = { ...active(), tenantId, roleId: next(), ...body };
      roles.unshift(role);
      return role;
    }
    const role = record(roles, (item) => item.roleId === roleId);
    if (!action && method === 'DELETE') {
      if ([...assignments.values()].some((ids) => ids.has(roleId)))
        throw new MockFailure('角色仍有关联用户，无法删除', 409, 'IAM_ROLE_IN_USE');
      roles.splice(roles.indexOf(role), 1);
      roleScopes.delete(roleId);
      for (const grants of accessByApp.values()) grants.delete(roleId);
      return null;
    }
    if (action === 'data-scopes') {
      const ids = roleScopes.get(roleId) ?? [];
      if (method === 'GET') return ids;
      if (method !== 'PUT') return;
      if (JSON.stringify([...ids].sort()) !== JSON.stringify([...(body.expectedDataScopeIds as string[])].sort()))
        throw new MockFailure('角色的数据范围已更新，请刷新重试', 409);
      roleScopes.set(roleId, body.dataScopeIds as string[]);
      return null;
    }
    if (action === 'menu-permissions' || action === 'permissions') {
      const area = params.get('area') ?? body.area;
      const selection = access.get(roleId) ?? { revision: '1', permissionIds: [] };
      if (action === 'permissions' && method === 'GET') return selection.permissionIds;
      const catalog = menuCatalog(area);
      const available = new Set(catalog.permissions.map((item) => String(item.permissionId)));
      if (method === 'POST') {
        const incoming = body.permissionIds as string[];
        if (incoming.some((id) => !available.has(id))) throw new MockFailure('所选权限不在当前授权目录中');
        const retained = selection.permissionIds.filter((id) => !available.has(id));
        access.set(roleId, {
          revision: advance(selection.revision, body.expectedRevision),
          permissionIds: [...new Set([...retained, ...incoming])]
        });
        return null;
      }
      return {
        area,
        ...catalog,
        revision: selection.revision,
        permissionIds: selection.permissionIds.filter((id) => available.has(id))
      };
    }
    if (!['users', 'assignable-users', 'employees'].includes(action)) return;
    if (method === 'POST') {
      const ids = body.userIds as string[];
      for (const id of ids) checkRoleUpdate(id, new Set([...(assignments.get(id) ?? []), roleId]));
      for (const id of ids) assignments.get(id)?.add(roleId);
      return null;
    }
    if (method === 'DELETE') {
      const selected = new Set(assignments.get(userId));
      if (selected.delete(roleId)) replaceRoles(userId, selected);
      return null;
    }
    const selected = users.filter(
      (user) =>
        user.userType === role.userType &&
        assignments.get(user.userId)?.has(roleId) === (action !== 'assignable-users') &&
        keywordMatches(params, [user.displayName, user.username])
    );
    return pageOf(
      selected.map((user) => ({
        ...employee(user),
        primaryOrganizationName: employee(user).primaryOrganization?.orgName
      })),
      params
    );
  }

  function handle(request: DemoRequest) {
    const { path, body, method } = request;
    const [, domain, resource, id, action] = path.split('/');
    if (domain !== 'iam') return;
    if (resource === 'data-scopes' && method === 'GET') return scopes;
    if (resource === 'employees') return employees(request);
    if (resource === 'roles') return roleActions(request);
    if (resource === 'users' && action === 'roles' && method === 'POST') {
      replaceRoles(id, new Set(body.roleIds as string[]));
      return null;
    }
    return organization(request);
  }
  function audience(value: Fields) {
    const { audienceMode, userIds, orgIds, roleIds, includeChildOrgs } = normalizeIamAudienceConfig(value);
    const activeRoles = roles.filter((r) => r.status === 'ACTIVE' && roleIds.includes(String(r.roleId)));
    const selectedOrgs = orgs.filter((org) => orgIds.includes(org.orgId));
    const includedOrgs = new Set(
      orgs
        .filter(
          (org) =>
            org.status === 'ACTIVE' &&
            selectedOrgs.some(
              (selected) => selected.orgId === org.orgId || (includeChildOrgs && org.path.startsWith(selected.path))
            )
        )
        .map((org) => org.orgId)
    );
    return users
      .filter(
        (user) =>
          user.status === 'ACTIVE' &&
          (audienceMode === 'ALL_ACTIVE_USERS' ||
            userIds.includes(user.userId) ||
            activeRoles.some((role) => assignments.get(user.userId)?.has(String(role.roleId))) ||
            members.some((m) => m.userId === user.userId && m.status === 'ACTIVE' && includedOrgs.has(String(m.orgId))))
      )
      .map(employee);
  }
  return { handle, users, audience, applyInitialization };
}

export type Directory = ReturnType<typeof createDirectory>;
