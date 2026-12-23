import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';

const pages = fs.readFileSync('admin-web/preview/prototype-console-pages.js', 'utf8');
const consoleSource = fs.readFileSync('admin-web/preview/prototype-console.js', 'utf8');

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
  assert.match(consoleSource, /if \(action === 'path'\)/);
  assert.match(consoleSource, /const routeItems = \(state\.routes\?\.entries \|\| \[\]\)/);
  assert.match(consoleSource, /document\.addEventListener\('click', event =>/);
  assert.match(consoleSource, /\}, true\); \} const searchInput/);
  assert.match(consoleSource, /if \(action\) \{ state\.actionResult/);
  assert.doesNotMatch(consoleSource, /if \(action\) \{ state\.toast/);
});
