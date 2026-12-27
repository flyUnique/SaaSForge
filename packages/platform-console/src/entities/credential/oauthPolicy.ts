import type { OAuthConfiguration } from './types';

// Match the public values accepted by OAuthValues and OAuthScopes.
export function validOAuthText(value: string, maxLength = 512) {
  return value.trim().length > 0 && value.length <= maxLength && !Array.from(value).some(character => {
    const code = character.charCodeAt(0);
    return code < 32 || (code >= 127 && code <= 159);
  });
}

export function oauthScopeError(scopes: readonly string[]) {
  if (scopes.length > 100) return '最多允许 100 个不同的 Scope';
  if (scopes.some(scope => !/^[\x21\x23-\x5b\x5d-\x7e]{1,200}$/.test(scope))) {
    return 'Scope 仅支持 1 至 200 个可见 ASCII 字符，不能包含双引号或反斜杠';
  }
}

function validResource(value: string) {
  // RESOURCE admits absolute URIs such as urn:service:reports as well as HTTPS endpoints.
  if (/[\s#\\<>"{}|^\x60]|%(?![\da-f]{2})/i.test(value) || /^[^:]+:$/.test(value)) return false;
  try {
    const uri = new URL(value);
    return !uri.username && !uri.password && !/^[^:]+:\/\/[^/?]*@/.test(value);
  } catch {
    return false;
  }
}

export function oauthAudienceError(
  audiences: readonly string[], parameter: OAuthConfiguration['authorizationPolicy']['audienceParameter']
) {
  if (audiences.length > 100) return '最多允许 100 个不同的 Audience';
  if (audiences.some(value => !validOAuthText(value))) return '每个 Audience 不能包含控制字符或超过 512 个字符';
  if (parameter === 'NONE' && audiences.length > 1) return '多个 Audience 需在下方设置中选择传递方式';
  if (parameter === 'RESOURCE' && !audiences.every(validResource)) {
    return 'resource 参数要求每个 Audience 为绝对 URI，不能包含用户信息或片段';
  }
}
