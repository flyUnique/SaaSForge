#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const manifestPath = path.join(root, 'admin-web/preview/prototype-manifest.json');
const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
const platformRoutes = fs.readFileSync(path.join(root, 'packages/platform-console/src/routes.tsx'), 'utf8');
const platformPages = fs.readFileSync(path.join(root, 'packages/platform-console/src/pages.ts'), 'utf8');
const hostRouter = fs.readFileSync(path.join(root, 'admin-web/src/app/router/router.tsx'), 'utf8');

const sourceByComponent = new Map();
const platformSources = new Map();
for (const match of platformPages.matchAll(/^const\s+(\w+)\s*=\s*lazyPage[^\n]*import\(['"]([^'"]+)['"]\).*?module\.([A-Za-z0-9_]+)/gm)) {
  platformSources.set(match[1], resolveSource('packages/platform-console/src', match[2]));
}
for (const match of hostRouter.matchAll(/^const\s+(\w+)\s*=\s*lazyPage[^\n]*import\(['"]([^'"]+)['"]\).*?module\.([A-Za-z0-9_]+)/gm)) {
  sourceByComponent.set(match[1], resolveSource('admin-web/src/app/router', match[2]));
}
for (const match of hostRouter.matchAll(/^import\s+\{[^}]*\b(\w+)\b[^}]*\}\s+from\s+['"]([^'"]+)['"]/gm)) {
  if (match[2].includes('/pages/') || match[2].includes('/features/')) {
    sourceByComponent.set(match[1], resolveSource('admin-web/src/app/router', match[2]));
  }
}
sourceByComponent.set('PublicReportSharePage', 'packages/platform-console/src/features/reporting/sharing/PublicReportSharePage.tsx');

const platformRouteComponents = new Map();
for (const match of platformRoutes.matchAll(/(?:platformPermissionRoute|platformAdminRoute)\(\s*(['"])([^'"]+)\1,[\s\S]*?pages\.([A-Za-z0-9_]+),/g)) {
  platformRouteComponents.set(match[2], match[3]);
}
platformRouteComponents.set('platform/account/security', 'AccountSecurityPage');
const hostRouteComponents = new Map([
  ['/', 'ConsoleHomeRedirect'],
  ['login', 'LoginPage'],
  ['login/external/:provider/callback', 'ExternalCallbackPage'],
  ['forbidden', 'ForbiddenPage'],
  ['share/bi/dashboard/:shareToken', 'DashboardShareViewerPage'],
  ['share/reports/:token', 'PublicReportSharePage'],
  ['dashboard', 'DashboardPage'],
  ['dashboard/:dashboardCode', 'DashboardViewerPage'],
  ['account/security', 'AccountSecurityPage'],
  ['rbac', 'RbacPage'],
  ['platform/rbac', 'RbacPage']
]);
sourceByComponent.set('ConsoleHomeRedirect', 'admin-web/src/app/router/router.tsx');
sourceByComponent.set('RbacPage', 'admin-web/src/pages/rbac/RbacPage.tsx');
sourceByComponent.set('LoginPage', 'admin-web/src/pages/login/LoginPage.tsx');
sourceByComponent.set('ExternalCallbackPage', 'admin-web/src/pages/login/ExternalCallbackPage.tsx');
sourceByComponent.set('ForbiddenPage', 'admin-web/src/pages/forbidden/ForbiddenPage.tsx');
sourceByComponent.set('DashboardPage', 'admin-web/src/pages/dashboard/DashboardPage.tsx');
sourceByComponent.set('DashboardViewerPage', 'admin-web/src/pages/dashboard/DashboardViewerPage.tsx');
sourceByComponent.set('DashboardShareViewerPage', 'admin-web/src/pages/dashboard/DashboardShareViewerPage.tsx');
sourceByComponent.set('AccountSecurityPage', 'admin-web/src/pages/account-security/AccountSecurityPage.tsx');

for (const entry of manifest.entries) {
  const component = platformRouteComponents.get(entry.routePattern) ?? hostRouteComponents.get(entry.routePattern);
  if (!component) throw new Error(`No production component mapping for ${entry.routePattern}`);
  const sources = platformRouteComponents.has(entry.routePattern) ? platformSources : sourceByComponent;
  const source = sources.get(component);
  if (!source) throw new Error(`No production source mapping for ${entry.routePattern} (${component})`);
  const sourcePath = path.join(root, source);
  if (!fs.existsSync(sourcePath)) throw new Error(`Missing production source ${source}`);
  const sourceText = fs.readFileSync(sourcePath, 'utf8');
  const sourceProject = source.startsWith('admin-web/') ? 'admin-web' : 'platform-console';
  const sourceRoot = sourceProject === 'admin-web' ? 'admin-web/src' : 'packages/platform-console/src';
  const sourceRelative = source.slice(`${sourceRoot}/`.length);
  const sourceParts = sourceRelative.split('/');
  const pageLayer = sourceParts[0] === 'pages' ? 'page' : sourceParts[0] === 'features' ? 'feature' : 'app';
  const sourceModule = sourceParts.slice(0, -1).join('/');
  const imports = [...sourceText.matchAll(/(?:from|import)\s*['"]([^'"]+)['"]/g)].map((match) => match[1]);
  const featureRoots = new Set();
  const sharedRoots = new Set();
  for (const importPath of imports) {
    if (!importPath.startsWith('.')) continue;
    const resolved = path.normalize(path.join(path.dirname(source), importPath)).replaceAll('\\', '/');
    const featureIndex = resolved.indexOf('/src/features/');
    if (featureIndex >= 0) {
      const suffix = resolved.slice(featureIndex + '/src/features/'.length).split('/');
      if (suffix[0]) featureRoots.add(`${resolved.slice(0, featureIndex + '/src/features'.length)}/${suffix[0]}`);
    }
    const sharedIndex = resolved.indexOf('/src/shared/');
    if (sharedIndex >= 0) {
      const suffix = resolved.slice(sharedIndex + '/src/shared/'.length).split('/');
      if (suffix[0]) sharedRoots.add(`${resolved.slice(0, sharedIndex + '/src/shared'.length)}/${suffix[0]}`);
    }
  }
  entry.componentName = component;
  entry.sourceProject = sourceProject;
  entry.pageLayer = pageLayer;
  entry.pageSource = source;
  entry.sourceModule = sourceModule;
  entry.featureRoots = [...featureRoots].sort();
  entry.sharedRoots = [...sharedRoots].sort();
}
manifest.organization = 'production-code';
manifest.generatedFrom = [
  'admin-web/src/app/router/router.tsx',
  'packages/platform-console/src/routes.tsx',
  'packages/platform-console/src/pages.ts'
];
fs.writeFileSync(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`);
console.log(`Generated production-code prototype metadata for ${manifest.entries.length} routes.`);

function resolveSource(base, importPath) {
  const candidate = path.normalize(path.join(base, importPath)).replaceAll('\\', '/');
  return `${candidate}.tsx`;
}
