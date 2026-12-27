import { expect, it } from 'vitest';
import { oauthAudienceError, oauthScopeError, validOAuthText } from './oauthPolicy';

it('accepts OAuth scope tokens at the character, length and count boundaries', () => {
  const scopes = Array.from({ length: 100 }, (_, i) => 'api:' + i);
  expect(oauthScopeError(scopes)).toBeUndefined();
  expect(oauthScopeError([...scopes, 'extra'])).toContain('100');
  expect(oauthScopeError(['!#[]~', 'a'.repeat(200)])).toBeUndefined();
  for (const invalid of ['', 'read write', 'a"b', 'a\\b', '读取', 'a'.repeat(201)]) {
    expect(oauthScopeError([invalid])).toContain('Scope');
  }
});

it('checks the chosen audience parameter and accepts absolute URIs including URNs', () => {
  expect(oauthAudienceError(['one', 'two'], 'NONE')).toContain('传递方式');
  expect(oauthAudienceError(['one', 'two'], 'AUDIENCE')).toBeUndefined();
  expect(oauthAudienceError(['urn:service:test', 'https://service.invalid/a?x=1'], 'RESOURCE')).toBeUndefined();
  for (const invalid of ['service', 'urn:', 'https://name@service.invalid', 'urn:a#', 'https://service.invalid/%z']) {
    expect(oauthAudienceError([invalid], 'RESOURCE')).toContain('绝对 URI');
  }
});

it('rejects blank and non-public parameter values and honours per-field limits', () => {
  for (const invalid of ['', '   ', 'a\tb', 'a\u007fb', 'a\u009fb', 'a'.repeat(513)]) {
    expect(validOAuthText(invalid)).toBe(false);
  }
  expect(validOAuthText('b'.repeat(512))).toBe(true);
  expect(validOAuthText('a'.repeat(129), 128)).toBe(false);
});
