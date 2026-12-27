export type PublicationAccess = (permission: string, adminOnly: boolean) => boolean;

// IntelligencePublicationSupport returns an unavailable capability with a reason
// for a readable version, including versions outside the current management scope.
export function intelligenceAction(
  action: 'PUBLISH' | 'RETIRE' | 'ENABLE' | 'DISABLE',
  label: string,
  authorized: boolean,
  allowed: boolean
) {
  const reason = !authorized ? '缺少资源操作权限或管理范围' : !allowed ? '当前版本状态不允许此操作' : undefined;
  return [{ action, label, available: authorized && allowed, reason }];
}
