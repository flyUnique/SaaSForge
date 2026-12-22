import { describe, expect, it } from 'vitest';
import { getPlatformMenuItemByPath } from './menu';

describe('workspace navigation identity', () => {
  it.each([
    ['/platform/file-parsing/profiles/90071992547409931', '/platform/file-parsing/profiles'],
    ['/platform/file-parsing/profiles/90071992547409931/editor', '/platform/file-parsing/profiles'],
    ['/platform/bi/data-exchange/sources/90071992547409931', '/platform/bi/data-exchange'],
    ['/platform/bi/data-exchange/queries/90071992547409931', '/platform/bi/data-exchange'],
    ['/platform/bi/data-exchange/templates/90071992547409931', '/platform/bi/data-exchange']
  ])('keeps %s under its actual menu and heading', (path, parent) => {
    expect(getPlatformMenuItemByPath(path)?.path).toBe(parent);
  });
});
