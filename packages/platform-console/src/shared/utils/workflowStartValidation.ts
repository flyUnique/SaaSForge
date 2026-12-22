const reserved = new Set(['appid', 'tenantid', 'sourceappid', 'principalid', 'actorid', 'sessionid', 'permission', 'permissions', 'role', 'roles', 'createdby', 'updatedby', 'reviewedby', 'securitycontext', 'password', 'accesstoken', 'refreshtoken', 'secret', 'credential']);
const reservedRoots = new Set(['workflow', 'variables', 'evaluation']);
const forbiddenSegments = new Set(['__proto__', 'prototype', 'constructor']);

export const maxStartCodeLength = 256;
export const maxStartVersion = 2_147_483_647;

// A launch must still be identifiable after a reload, using the server's int version.
export function validStartCode(value: unknown): value is string {
  return typeof value === 'string' && value.length <= maxStartCodeLength && value.trim().length > 0;
}

export function validStartVersion(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value > 0 && value <= maxStartVersion;
}

// The designer and manual launch preview must agree on which fields form a single input tree.
export function startFieldPathError(fields: ReadonlyArray<{ path: string }>): string | undefined {
  if (fields.length > 64) return '输入字段不能超过 64 个。';
  const paths: string[] = [];
  for (const { path } of fields) {
    const segments = path.split('.');
    if (path.length > 256 || segments.length > 8 || segments.some(segment => segment.length > 64)) {
      return '字段路径最多 256 个字符、8 层，每层最多 64 个字符。';
    }
    if (!segments.every(segment => /^[A-Za-z_][A-Za-z0-9_]*$/.test(segment) && !forbiddenSegments.has(segment))) {
      return '字段路径必须使用字母、数字或下划线，以字母或下划线开头，层级之间使用点号。';
    }
    if (segments.some((segment, index) => {
      const normalized = segment.toLowerCase().replace(/_/g, '');
      return reserved.has(normalized) || (index === 0 && reservedRoots.has(normalized));
    })) return '字段路径不能声明身份、权限、凭证或系统保留上下文。';
    if (paths.some(other => other === path || other.startsWith(path + '.') || path.startsWith(other + '.'))) {
      return '字段路径不能重复或同时声明父路径与子路径。';
    }
    paths.push(path);
  }
}
