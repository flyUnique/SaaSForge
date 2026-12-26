import type { TenantContext } from '../../src/shared/api/authTypes';
import { keywordMatches, MockFailure, type Fields } from './runtime';

type Account = {
  userId: string;
  username: string;
  displayName: string;
  userType: 'INTERNAL';
  status: 'ACTIVE' | 'DISABLED';
  mobile?: unknown;
  email?: unknown;
  createdAt: string;
  updatedAt: string;
};

export function searchAccounts(users: Account[], params: URLSearchParams) {
  return users
    .filter((user) => user.status === 'ACTIVE' && keywordMatches(params, [user.username, user.displayName]))
    .sort((a, b) => a.username.localeCompare(b.username, 'en'));
}

// Unbinding clears the active timestamp but retains the membership for tenant deletion checks.
export function createTenantAccounts(tenants: TenantContext[]) {
  let sequence = 1000;
  const accounts: Account[] = [];
  const members = new Map<string, Map<string, string | null>>();

  function register(username: string, displayName: string, profile?: Fields) {
    if (accounts.some((user) => user.username === username)) throw new MockFailure('员工账号已存在');
    const now = new Date().toISOString();
    const user: Account = {
      userId: String(++sequence),
      username,
      displayName,
      mobile: profile?.mobile,
      email: profile?.email,
      status: 'ACTIVE',
      userType: 'INTERNAL',
      createdAt: now,
      updatedAt: now
    };
    accounts.push(user);
    return user;
  }

  for (let index = 0; index < 29; index++) {
    register(index ? 'employee' + index : 'admin', ['常飞', '周宁', '王珊', '李言'][index] ?? '员工 ' + (index + 1));
  }
  // Two paginated directories with distinct candidates for the binding dialog.
  for (const tenant of tenants) {
    const initial =
      tenant.tenantType === 'ORGANIZATION'
        ? accounts.slice(0, 2)
        : tenant.tenantCode === 'dev'
          ? accounts.slice(0, 28)
          : accounts.filter((user) => user.username !== 'employee3');
    members.set(tenant.tenantId, new Map(initial.map((user) => [user.userId, user.createdAt])));
  }
  return { accounts, members, register };
}

export type TenantAccounts = ReturnType<typeof createTenantAccounts>;
