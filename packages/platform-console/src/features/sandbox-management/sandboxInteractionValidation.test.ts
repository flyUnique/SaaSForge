import { describe, expect, it } from 'vitest';
import { validByteOffset, validPortPath, validProcessField, workspacePath } from './sandboxInteractionValidation';

describe('sandbox interaction validation', () => {
  it('keeps the root and relative workspace paths canonical', () => {
    expect(workspacePath('.')).toBe('.');
    expect(workspacePath('文档\\新文件')).toBe('文档/新文件');
    expect(workspacePath('a'.repeat(4096))).toHaveLength(4096);
    for (const invalid of ['', ' ', '/abs', 'D:file', 'a//b', 'a/', 'a/./b', '..', 'a\\..\\b', 'a'.repeat(4097)])
      expect(workspacePath(invalid)).toBeUndefined();
  });

  it.each([
    ['timeoutSeconds', 1, 2592000],
    ['memoryMib', 16, 16384],
    ['cpuCount', 1, 1024],
    ['outputBytes', 1024, 1048576],
    ['columns', 1, 500],
    ['rows', 1, 200]
  ] as const)('checks the console bounds for %s without normalizing input', (field, min, max) => {
    expect(validProcessField(field, min)).toBe(true);
    expect(validProcessField(field, String(max))).toBe(true);
    for (const value of [min - 1, max + 1, min + 0.5, '1e2', '1.5', '', null, false])
      expect(validProcessField(field, value)).toBe(false);
  });

  it('checks offsets without rounding long strings', () => {
    expect(validByteOffset('0')).toBe(true);
    expect(validByteOffset('9223372036854775807')).toBe(true);
    for (const invalid of ['', '-1', '1.5', '01', '9223372036854775808'])
      expect(validByteOffset(invalid)).toBe(false);
  });

  it('checks the request path before normalization and keeps the query intact', () => {
    for (const path of ['/', '/a%20b', '/search?q=%E4%B8%AD&path=../x', '/' + 'a'.repeat(4095)])
      expect(validPortPath(path)).toBe(true);
    for (const invalid of [
      '', '//host', '/path#fragment', '/a\\b', '/a/%252e%252e/b', '/x/./a', '/%2Fhost', '/%00',
      '/%5Cfoo', '/a%', '/x y', '/é', '/%2525252541', '/' + 'a'.repeat(4096)
    ]) expect(validPortPath(invalid)).toBe(false);
  });
});
