import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const pages = fs.readFileSync('admin-web/preview/prototype-console-pages.js', 'utf8');
const consoleSource = fs.readFileSync('admin-web/preview/prototype-console.js', 'utf8');
const lists = fs.readFileSync('admin-web/preview/prototype-lists.ts', 'utf8');
const workspaces = fs.readFileSync('admin-web/preview/workspaces.tsx', 'utf8');
const transport = fs.readFileSync('admin-web/preview/mocks/runtime.ts', 'utf8');
const menuManifest = fs.readFileSync('admin-web/preview/prototype-menu-manifest.json', 'utf8');

test('prototype buttons expose a route or interaction contract', () => {
  const unbound = [];
  for (const match of pages.matchAll(/<button\b([^>]*)>/g)) {
    const attributes = match[1];
    if (!attributes.includes('data-action') && !attributes.includes('data-path')) {
      unbound.push(match[0]);
    }
  }
  assert.deepEqual(unbound, []);
});

test('prototype binds explicit navigation and list actions without an unknown-action success fallback', () => {
  const templates = pages + consoleSource + lists;
  const actions = new Set([
    ...Array.from(templates.matchAll(/data-action="([a-z-]+)"/g), match => match[1]),
    ...Array.from(pages.matchAll(/actionButton\(\s*'[^']*',\s*'([a-z-]+)'/g), match => match[1])
  ]);
  const handled = new Set([
    ...Array.from(consoleSource.matchAll(/action === '([a-z-]+)'/g), match => match[1]),
    ...Array.from((consoleSource + lists.slice(lists.indexOf('function connect'))).matchAll(/querySelector(?:All)?(?:<[^>]+>)?\('\[data-action="([a-z-]+)"\]'/g), match => match[1])
  ]);
  assert.deepEqual([...actions].filter(action => !handled.has(action)), []);
  for (const action of ['change-password', 'cancel-confirm', 'accept-confirm', 'query', 'reset', 'page-size', 'page-prev', 'page-next']) {
    assert.ok(actions.has(action), action);
  }
  assert.ok(!/state\.actionResult|toast|rows\.length\s*\*\s*6/.test(templates));
  assert.ok(consoleSource.includes('activeMenuPath'));
  assert.ok(lists.includes('filtered.slice('));
});

test('production workspaces run under the prototype history and a local-only API transport', () => {
  for (const name of ['createHashRouter', 'createPlatformConsoleRouteChildren', 'DraftNavigationProvider', 'installMockTransport']) {
    assert.ok(workspaces.includes(name), name);
  }
  for (const path of ['bi/datasets', 'bi/semantics', 'bi/charts', 'bi/dashboards', 'reports', 'http-endpoint-profiles', 'mcp-servers', 'todos', 'async-jobs']) {
    assert.ok(workspaces.includes(`'platform/${path}'`), path);
  }
  assert.ok(transport.includes("url.origin === location.origin && !url.pathname.startsWith('/api/')"));
  assert.ok(transport.includes('data === undefined'));
  const harness = fs.readFileSync('admin-web/preview/tests/console.ts', 'utf8');
  assert.ok(harness.includes('route.abort()') && harness.includes('expect(unexpected).toEqual([])'));
});

test('page-specific interactions and menu entries remain registered', () => {
  assert.match(pages, /workflow-runtime-page/);
  assert.match(pages, /file-profile-editor-workspace/);
  assert.match(pages, /输入策略/);
  assert.match(pages, /质量与留存/);
  assert.match(pages, /email-settings-card/);
  assert.match(pages, /发送消息记录/);
  assert.match(pages, /外部站点账号/);
  assert.match(pages, /security-account-summary/);
  assert.match(pages, /配置 API Key 权限/);
  assert.match(consoleSource, /renderRawApiKey/);
  assert.match(consoleSource, /copy-api-key/);
  assert.match(pages, /App 管理模型/);
  assert.match(pages, /全局网关模型/);
  assert.match(pages, /修订历史 · gateway\/default/);
  assert.match(pages, /消息集群连接/);
  assert.match(pages, /messaging-detail-drawer/);
  assert.match(pages, /新增消费订阅/);
  assert.match(consoleSource, /sync-models/);
  assert.match(pages, /IM 渠道管理/);
  assert.match(pages, /im-detail-drawer/);
  assert.match(pages, /自助绑定外部身份/);
  assert.match(pages, /更换签名凭据/);
  assert.match(pages, /查询指标管理/);
  assert.match(pages, /bi-exchange-detail-drawer/);
  assert.match(pages, /打开查询工作区/);
  assert.match(pages, /导入导出任务/);
  assert.match(pages, /解析 SQL 并填充 Schema/);
  assert.match(pages, /insert-email-variable/);
  assert.match(pages, /metadata-release-card/);
  assert.match(pages, /metadata-installation-progress/);
  assert.match(pages, /返回运行查询/);
  assert.match(pages, /im-workbench-mock/);
  assert.match(pages, /im-list-header/);
  assert.match(pages, /Agent 定义/);
  assert.match(menuManifest, /"key": "credentials"/);
  assert.match(menuManifest, /"label": "凭据与外部账号"/);
  assert.doesNotMatch(menuManifest, /"key": "tenant-credentials"/);
  assert.doesNotMatch(menuManifest, /"key": "messaging-bindings"/);
});
