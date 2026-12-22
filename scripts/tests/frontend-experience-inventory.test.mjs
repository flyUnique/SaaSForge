import assert from 'node:assert/strict';
import { test } from 'node:test';
import { inspectInteractions, inspectRoutes, missingInteractions } from '../frontend-experience-inventory.mjs';

test('records aliased package components and every event without treating text as executable input', () => {
  const source = `import { DetailDrawer as Drawer } from './DetailDrawer';
    export function Editor(){return <Drawer title="详情" onClose={close}><Button disabled={busy} onClick={() => save(id)}>保存</Button><Form onFinish={submit}><Input onChange={change} /></Form></Drawer>}`;
  const result = inspectInteractions('Editor.tsx', source);
  assert.equal(result.components.find(x => x.tag === 'Drawer').component, 'DetailDrawer');
  assert.deepEqual(result.events.map(x => [x.event, x.handler]), [['onClose', 'close'], ['onClick', '() => save(id)'], ['onFinish', 'submit'], ['onChange', 'change']]);
});

test('inventories explicit routes and route factories without counting permission sample paths', () => {
  const source = `const routes=[platformAdminRoute('platform/items/:id','/platform/items/1',pages.Editor,guards),
    {path:'login',element:<Login/>},{index:true,element:<Navigate/>},{path:'*',element:<Missing/>}];`;
  assert.deepEqual(inspectRoutes('routes.tsx', source).map(x => x.path), ['/platform/items/:id', '/login', '/', '*']);
});

test('detects removed action occurrences but tolerates source reformatting and added actions', () => {
  const before = inspectInteractions('Editor.tsx', '<><Button onClick={save}/><Button onClick={save}/><Input onChange={change}/></>');
  const after = inspectInteractions('Editor.tsx', '<><Button\n onClick={save}/><Input onChange={change}/><Button onClick={reload}/></>');
  const missing = missingInteractions(before.events, after.events);
  assert.equal(missing.length, 1);
  assert.equal(missing[0].handler, 'save');
});

test('fails the CLI when a business action disappeared even if no protected file changed', async () => {
  const { spawnSync } = await import('node:child_process');
  const removed = { file: 'removed-business-editor.tsx', component: 'Button', event: 'onClick', handler: 'deleteRecord' };
  const run = spawnSync(process.execPath, ['scripts/frontend-experience-inventory.mjs', '--compare', '/dev/stdin'], {
    cwd: new URL('../../', import.meta.url), encoding: 'utf8', input: JSON.stringify({ files: [], routes: [], events: [removed] })
  });
  assert.match(run.stdout, /deleteRecord/);
  assert.equal(run.status, 1);
});
