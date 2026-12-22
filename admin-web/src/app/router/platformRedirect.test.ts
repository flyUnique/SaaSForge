import { describe, expect, it } from 'vitest';
import type { RouteObject } from 'react-router-dom';
import { router } from './router';

describe('admin router platform migration', () => {
  it('does not register legacy compatibility routes for platform console pages', () => {
    const routePaths = (routes: RouteObject[]): string[] =>
      routes.flatMap(route => [...(route.path ? [route.path] : []), ...routePaths(route.children ?? [])]);
    const paths = routePaths(router.routes);

    expect(paths).not.toEqual(expect.arrayContaining([
      'scheduled-tasks',
      'async-jobs',
      'managed-function-routes',
      'compliance',
      'contracts',
      'messages',
      'external-site-accounts',
      'settings',
      'bi/*',
      'reports/*'
    ]));
    expect(paths).not.toContain('platform/external-site-accounts');
    expect(paths.filter(path => path === 'platform/credentials')).toHaveLength(1);
    expect(paths).toContain('share/reports/:token');
  });
});
