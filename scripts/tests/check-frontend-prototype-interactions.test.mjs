import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const pages = fs.readFileSync('admin-web/preview/prototype-console-pages.js', 'utf8');
const consoleSource = fs.readFileSync('admin-web/preview/prototype-console.js', 'utf8');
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

test('prototype console keeps explicit handlers and a mock fallback for new actions', () => {
  for (const action of ['workflow-panel', 'workflow-node', 'workflow-add-end', 'select-item', 'confirm', 'cancel-confirm', 'accept-confirm', 'form', 'import', 'drawer', 'refresh', 'query', 'reset']) {
    assert.match(consoleSource, new RegExp(`action === '${action}'`));
  }
  for (const action of ['change-password', 'close-password', 'save-password', 'page-size']) {
    assert.match(consoleSource + pages, new RegExp(`(?:action === '${action}'|data-action="${action}")`));
  }
  assert.match(consoleSource, /if \(action === 'path'\)/);
  assert.match(consoleSource, /data-path="\/platform\/reports"/);
  assert.match(consoleSource, /data-path="\/dashboard"/);
  assert.match(consoleSource, /const routeItems = \(state\.routes\?\.entries \|\| \[\]\)/);
  assert.match(consoleSource, /document\.addEventListener\('click', event =>/);
  assert.match(consoleSource, /\}, true\); \} const searchInput/);
  assert.match(consoleSource, /if \(action\) \{ state\.actionResult/);
  assert.doesNotMatch(consoleSource, /toast/);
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
  assert.match(pages, /http-callback-drawer/);
  assert.match(pages, /发送异步请求/);
  assert.match(consoleSource, /send-http-callback/);
  assert.match(consoleSource, /activeMenuPath/);
  assert.match(pages, /MCP Server/);
  assert.match(pages, /mcp-editor-drawer/);
  assert.match(pages, /工具参数结构/);
  assert.match(consoleSource, /mcp-tool-usage/);
  assert.match(pages, /报表资源/);
  assert.match(pages, /report-detail-drawer/);
  assert.match(pages, /运行运维/);
  assert.match(pages, /新增报表定时计划/);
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
  assert.match(pages, /http-profile-modal/);
  assert.match(pages, /Billing API/);
  assert.match(pages, /Agent 定义/);
  assert.match(menuManifest, /"key": "credentials"/);
  assert.match(menuManifest, /"label": "凭据与外部账号"/);
  assert.doesNotMatch(menuManifest, /"key": "tenant-credentials"/);
  assert.doesNotMatch(menuManifest, /"key": "messaging-bindings"/);
});
