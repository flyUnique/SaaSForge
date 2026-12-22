import type { AdminDataScope } from '../../shared/api/authTypes';

export function hasAllDataScopes(
  resources: readonly string[],
  dataScopes: readonly AdminDataScope[],
  roles: ReadonlySet<string>
) {
  return roles.has('SUPER_ADMIN') || resources.every(resource =>
    dataScopes.some(scope => scope.resourceCode === resource && scope.scopeType === 'ALL')
  );
}
