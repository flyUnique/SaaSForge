import * as w from './wire';
import type { AuthMeResponse } from './authTypes';

export const parseTenantContext = w.record({ tenantId: w.id, tenantCode: w.text,
  tenantType: w.oneOf(['ADMIN', 'PLATFORM', 'ORGANIZATION'] as const), tenantName: w.nullable(w.string), tenantVersion: w.long });
const parsePrincipal = w.record({ principalType: w.oneOf(['SYS_USER', 'CUSTOMER', 'SYSTEM', 'GRANT'] as const),
  principalId: w.id, displayName: w.nullable(w.string), userType: w.nullable(w.oneOf(['INTERNAL', 'EXTERNAL'] as const)) });
const authContext = w.record({ tenant: parseTenantContext,
  app: w.record({ appId: w.id, appCode: w.text, appName: w.text, appVersion: w.long }),
  principal: parsePrincipal, roleCodes: w.list(w.text), permissionCodes: w.list(w.text),
  dataScopes: w.list(w.record({ resourceCode: w.text, scopeType: w.oneOf(['ALL', 'DEPARTMENT', 'SELF', 'ASSIGNED'] as const), bindingId: w.nullable(w.string) })),
  primaryOrgId: w.nullable(w.id), orgIds: w.list(w.id), positionIds: w.list(w.id), traceId: w.nullable(w.string),
  authMethod: w.oneOf(['BEARER', 'API_KEY', 'SHARE_LINK', 'SYSTEM_EXECUTION', 'ANONYMOUS'] as const) });
export function parseAuthContext(value: unknown): AuthMeResponse {
  const context = authContext(value);
  if ((context.principal.principalType === 'SYS_USER') !== (context.principal.userType !== null)) throw new w.WireContractError('principal.userType');
  return context;
}
export const parseAuthTokenSession = w.record({ accessToken: w.text, accessTokenExpiresAt: w.webTime,
  refreshToken: w.text, refreshTokenExpiresAt: w.webTime, sessionId: w.id });

export function parseIssuedSession(value: unknown) {
  const raw = w.object(value);
  w.oneOf(['AUTHENTICATED'] as const)(raw.status);
  w.oneOf(['Bearer'] as const)(raw.tokenType);
  return parseAuthTokenSession(raw);
}
