#!/usr/bin/env node
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const manifestPath = resolve(root, 'admin-web/preview/prototype-manifest.json');
const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
const menuManifest = JSON.parse(readFileSync(resolve(root, 'admin-web/preview/prototype-menu-manifest.json'), 'utf8'));
const menuCatalog = JSON.parse(readFileSync(resolve(root, 'packages/platform-console/src/iam/console-menus.json'), 'utf8'));
const routeSource = readFileSync(resolve(root, 'packages/platform-console/src/routes.tsx'), 'utf8');
const hostSource = readFileSync(resolve(root, 'admin-web/src/app/router/router.tsx'), 'utf8');

const routePatterns = [
  ...routeSource.matchAll(/platform(?:Permission|Admin)Route\(\s*(['"])([^'"]+)\1/g),
  ...hostSource.matchAll(/path:\s*(['"])([^'"]+)\1/g)
].map((match) => match[2]).filter((path) => path !== '*' && path !== 'platform/reports/test-canvas');
const expected = new Set(routePatterns);
const entries = manifest.entries ?? [];
const actual = new Set(entries.map((entry) => entry.routePattern));
const duplicateIds = entries.map((entry) => entry.id).filter((id, index, values) => values.indexOf(id) !== index);
const duplicateRoutes = entries.map((entry) => entry.routePattern).filter((path, index, values) => values.indexOf(path) !== index);
const missing = [...expected].filter((path) => !actual.has(path));
const stale = [...actual].filter((path) => !expected.has(path));
const missingSources = entries.filter((entry) => !entry.pageSource || !existsSync(resolve(root, entry.pageSource)));
const rbacMenu = menuCatalog.businessMenus.find((item) => item.key === 'rbac');
const expectedMenus = [...menuCatalog.businessMenus, ...menuCatalog.platformMenus, { ...rbacMenu, path: '/platform/rbac' }];
const expectedMenuKeys = new Set(expectedMenus.flatMap(flattenMenu).map((item) => `${item.key}|${item.path}`));
const actualMenuItems = (menuManifest.areas ?? []).flatMap((area) => area.menus ?? []).flatMap(flattenMenu);
const actualMenuKeys = new Set(actualMenuItems.map((item) => `${item.key}|${item.path}`));
const missingMenus = [...expectedMenuKeys].filter((key) => !actualMenuKeys.has(key));
const staleMenus = [...actualMenuKeys].filter((key) => !expectedMenuKeys.has(key));
const invalid = entries.filter((entry) => (
  !entry.id || !entry.title || !entry.group || !entry.routePattern || !entry.previewPath
  || entry.implementation !== 'real-route'
  || !Array.isArray(entry.states) || entry.states.length === 0
  || !['admin-web', 'platform-console'].includes(entry.sourceProject)
  || !entry.pageLayer || !entry.sourceModule || !entry.componentName
  || !Array.isArray(entry.featureRoots) || !Array.isArray(entry.sharedRoots)
));

if (missing.length || stale.length || duplicateIds.length || missingSources.length
  || missingMenus.length || staleMenus.length || duplicateRoutes.length || invalid.length) {
  if (missing.length) console.error(`Missing prototype entries: ${missing.join(', ')}`);
  if (stale.length) console.error(`Stale prototype entries: ${stale.join(', ')}`);
  if (missingSources.length) console.error(`Missing production sources: ${missingSources.map((entry) => entry.pageSource ?? entry.routePattern).join(', ')}`);
  if (missingMenus.length) console.error(`Missing prototype menus: ${missingMenus.join(', ')}`);
  if (staleMenus.length) console.error(`Stale prototype menus: ${staleMenus.join(', ')}`);
  if (duplicateIds.length) console.error(`Duplicate prototype IDs: ${duplicateIds.join(', ')}`);
  if (duplicateRoutes.length) console.error(`Duplicate prototype routes: ${duplicateRoutes.join(', ')}`);
  if (invalid.length) console.error(`Invalid prototype entries: ${invalid.map((entry) => entry.routePattern ?? '<unknown>').join(', ')}`);
  process.exitCode = 1;
} else {
  console.log(`Frontend prototype manifest: ${entries.length} production routes and ${actualMenuItems.length} production menu entries mapped to source.`);
}

function flattenMenu(item) {
  return [item, ...(item.children ?? [])];
}
