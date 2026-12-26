import type { TenantContext } from '../../src/shared/api/authTypes';
import { keywordMatches, MockFailure, type Fields } from './runtime';

type Account = {
  userId: string;
  username: string;
  displayName: string;
  userType: 'INTERNAL';
  status: 'ACTIVE' | 'DISABLED';
  mobile?: string;
  email?: string;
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

  function profileFields(username: string, displayName: string, profile?: Fields, exclude?: string) {
    const mobile = String(profile?.mobile ?? '').trim() || undefined;
    const email = String(profile?.email ?? '').trim() || undefined;
    const identifiers = [username, mobile, email].filter(Boolean);
    if (
      accounts.some(
        (user) =>
          user.userId !== exclude &&
          [user.username, user.mobile, user.email].some((id) => id && identifiers.includes(id))
      )
    ) {
      throw new MockFailure('员工账号或联系方式已存在', 409, 'IAM_ACCOUNT_ALREADY_EXISTS');
    }
    return { username, displayName: displayName.trim(), mobile, email };
  }

  function updateProfile(user: Account, profile: Fields) {
    const fields = profileFields(user.username, String(profile.displayName), profile, user.userId);
    Object.assign(user, fields, { updatedAt: new Date().toISOString() });
  }

  function register(username: string, displayName: string, profile?: Fields) {
    const fields = profileFields(username.trim(), displayName, profile);
    const now = new Date().toISOString();
    const user: Account = {
      userId: String(++sequence),
      ...fields,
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
  return { accounts, members, register, updateProfile };
}

export type TenantAccounts = ReturnType<typeof createTenantAccounts>;
