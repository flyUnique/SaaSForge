import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { test } from 'node:test';

const preview = new URL('../../admin-web/preview/', import.meta.url);
const read = (name) => readFileSync(new URL(name, preview), 'utf8');
const app = read('app.tsx');
const { entries } = JSON.parse(read('prototype-page-map.json'));
const menus = JSON.parse(read('prototype-menu-manifest.json')).areas.flatMap((area) => area.menus);

test('the hub mounts the production router and design providers with an isolated session', () => {
  assert.match(read('prototype-hub.html'), /src="\.\/app\.tsx"/);
  assert.match(app, /import \{ adminRoutes \} from '\.\.\/src\/app\/router\/router'/);
  assert.match(app, /createHashRouter\(\[\.\.\.adminRoutes,/);
  assert.match(app, /path: scanRoute, element: <DemoScan \/>/);
  assert.match(app, /<DesignProvider [^>]*theme=\{adminTheme\}/);
  assert.match(app, /<DraftNavigationProvider>/);
  assert.match(app, /const linkedTenant = installDemo\(\);/);
  assert.match(app, /<SessionProvider linkedTenant=\{linkedTenant\}>/);
  assert.match(app, /configureAuthSessionStorage\([\s\S]*?storage: 'memory'/);
  assert.match(read('SessionProvider.tsx'), /<AuthContext.Provider/);
  assert.ok(app.indexOf('installDemo();') >= 0 && app.indexOf('installDemo();') < app.indexOf('createHashRouter('));
});

test('manual and automated preview builds have separate output and no development API proxy', () => {
  const script = read('serve-prototype.mjs');
  const commands = JSON.parse(read('../package.json')).scripts;
  assert.equal(commands['preview:prototype'], 'node preview/serve-prototype.mjs');
  assert.match(read('../playwright.prototype.config.ts'), /node preview\/serve-prototype\.mjs --test/);
  assert.match(script, /testing \? 'node_modules\/\.cache\/prototype-dist' : 'node_modules\/\.cache\/prototype-live'/);
  assert.match(script, /await preview\(\{\s*configFile: false,/);
  assert.doesNotMatch(script, /\bproxy\s*:/);
});

test('unknown business calls fail locally and the browser fixture fails on leaks or script errors', () => {
  const transport = read('mocks/runtime.ts');
  assert.match(transport, /url.origin === location.origin && !url.pathname.startsWith\('\/api\/'\)/);
  assert.match(transport, /if \(data === undefined\) \{\s*console.error\([^)]+\);\s*throw new MockFailure/);
  const harness = read('tests/console.ts');
  assert.match(harness, /page.context\(\).route\(/);
  assert.match(harness, /route.abort\(\)/);
  assert.match(harness, /on\('pageerror'/);
  assert.match(harness, /expect\(unexpected\).toEqual\(\[\]\)/);
});

test('overlay validation is linked to the five pages that open the tested editors', () => {
  const pages = entries.filter((entry) => entry.tests.includes('overlayValidation.spec.ts'));
  assert.deepEqual(new Set(pages.map((entry) => entry.previewPath)), new Set([
    '/platform/scheduled-tasks',
    '/platform/workflow-templates',
    '/platform/file-parsing/requests',
    '/platform/metadata-releases',
    '/platform/agents'
  ]));
});

test('draft navigation is exercised on the specific editor entry pages', () => {
  const paths = entries.filter((page) => page.tests.includes('draftNavigation.spec.ts')).map((page) => page.previewPath);
  assert.deepEqual(new Set(paths), new Set([
    '/rbac', '/account/security', '/platform/rbac', '/platform/account/security', '/platform/reports',
    '/platform/scheduled-tasks', '/platform/workflow-templates', '/platform/contracts', '/platform/document-templates',
    '/platform/data-retention', '/platform/file-parsing/delivery-subscriptions', '/platform/metadata-releases',
    '/platform/agents', '/platform/ai/use-cases', '/platform/http-endpoint-profiles'
  ]));
});

test('business and platform menus have production components and browser interaction tests', () => {
  const byPath = new Map(entries.map((entry) => [entry.previewPath, entry]));
  for (const parent of menus.filter((menu) => menu.key === 'rbac')) {
    assert.equal(parent.children.length, 2);
    for (const tab of parent.children) {
      assert.equal(tab.path, parent.path);
      assert.equal(tab.group, parent.group);
    }
  }
  for (const menu of menus.flatMap((item) => [item, ...(item.children ?? [])])) {
    const page = byPath.get(menu.path);
    assert.ok(page, menu.path);
    assert.equal(page.rendering, 'production-component');
    assert.ok(page.tests.length > 0);
    for (const suite of page.tests) assert.ok(existsSync(new URL('tests/' + suite, preview)), suite);
  }
  assert.equal(byPath.get('/account/security').pageSource, 'admin-web/src/pages/account-security/AccountSecurityPage.tsx');
  assert.equal(byPath.get('/platform/account/security').pageSource, 'packages/platform-console/src/pages/account-security/AccountSecurityPage.tsx');
  assert.ok(byPath.has('/'));
  assert.ok(!byPath.has('//'));
  const designer = entries.find((entry) => entry.componentName === 'WorkflowTemplateDesignerPage');
  assert.match(designer.previewPath, /\/versions\/\d+\/designer\?metadataScope=(APP|GLOBAL)$/);
});

test('file parsing tools match the registered v1 catalog and its standalone input contract', () => {
  const catalog = JSON.parse(read('mocks/parseToolCatalog.json'));
  const builtins = read('../../backend/saasforge-modules/file-parsing/src/main/java/io/saasforge/fileparsing/adapter/tooldebug/BuiltinToolDebugOperations.java');
  const cases = builtins.matchAll(/case\s+("[\w.-]+"(?:\s*,\s*"[\w.-]+")*)\s*->\s*tool\.getClass\(\)/g);
  const codes = Array.from(cases, ([, names]) => JSON.parse('[' + names + ']')).flat().sort();
  assert.ok(codes.length);
  assert.deepEqual(catalog.map(({ descriptor }) => descriptor.code), codes);
  for (const { descriptor, debug } of catalog) {
    const { code, portGrants } = descriptor;
    assert.equal(descriptor.version, '1', code);
    assert.deepEqual(debug.targetKinds, portGrants.filter((grant) => ['OCR', 'AI'].includes(grant)), code);
    assert.equal(debug.requiresOutputSchema, ['document.ai-extract', 'document.layout-extract'].includes(code), code);
    assert.equal(debug.parameterSchema.properties?.executionProfile, undefined, code);
    assert.equal(typeof debug.maximumInputBytes, 'string', code);
  }
});
