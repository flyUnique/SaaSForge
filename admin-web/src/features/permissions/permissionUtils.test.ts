import { describe, expect, it } from 'vitest';
import { hasPlatformPermission, hasPlatformPermissionCode } from '@saasforge/platform-console';

import { hasPermission, hasPermissionCode, hasPermissionUnderPrefix } from './permissionUtils';

describe('permissionUtils', () => {
  it('uses the platform evaluator for host permissions', () => {
    expect(hasPermission).toBe(hasPlatformPermission);
    expect(hasPermissionCode).toBe(hasPlatformPermissionCode);
  });
  it('allows empty requirements', () => {
    expect(hasPermission({}, new Set(), new Set())).toBe(true);
  });

  it('supports any and all modes', () => {
    const permissions = new Set(['iam:role:manage']);

    expect(
      hasPermission(
        { permissions: ['iam:role:manage', 'iam:permission:manage'], mode: 'any' },
        permissions,
        new Set()
      )
    ).toBe(true);
    expect(
      hasPermission(
        { permissions: ['iam:role:manage', 'iam:permission:manage'], mode: 'all' },
        permissions,
        new Set()
      )
    ).toBe(false);
  });

  it('treats SUPER_ADMIN as allowed', () => {
    expect(
      hasPermission(
        { permissions: ['missing:permission'], mode: 'all' },
        new Set(),
        new Set(['SUPER_ADMIN'])
      )
    ).toBe(true);
  });

  it('matches concrete permission requirements through resource wildcard grants', () => {
    const permissions = new Set(['sample:configuration:*']);

    expect(
      hasPermission(
        { permissions: ['sample:configuration:update'], mode: 'all' },
        permissions,
        new Set()
      )
    ).toBe(true);
    expect(
      hasPermission(
        { permissions: ['sample:attachment:update'], mode: 'any' },
        permissions,
        new Set()
      )
    ).toBe(false);
  });

  it('detects menu visibility from wildcard or concrete permissions under a resource prefix', () => {
    expect(hasPermissionUnderPrefix('sample:configuration:', new Set(['sample:configuration:*']), new Set())).toBe(true);
    expect(hasPermissionUnderPrefix('sample:configuration:', new Set(['sample:configuration:update']), new Set())).toBe(true);
    expect(hasPermissionUnderPrefix('sample:configuration:', new Set(['sample:attachment:update']), new Set())).toBe(false);
    expect(hasPermissionUnderPrefix('sample:configuration:', new Set(), new Set(['SUPER_ADMIN']))).toBe(true);
  });
});
