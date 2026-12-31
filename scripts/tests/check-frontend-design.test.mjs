import { test } from 'node:test';
import assert from 'node:assert/strict';
import { inspectSource } from '../check-frontend-design.mjs';

test('inventories shared menu buttons and flags icon-only menus without a name', () => {
  const view = `<>
    <MenuButton aria-label="工作表操作" menu={sheets} icon={<MoreOutlined />} />
    <MenuButton menu={formats}>更多格式</MenuButton>
    <ActionMenu aria-label="更多操作" items={items} />
    <MenuButton menu={other} icon={<MoreOutlined />} />
  </>`;
  const result = inspectSource('toolbar.tsx', view, []);
  assert.deepEqual(result.controls.map(item => item.tag), ['MenuButton', 'MenuButton', 'ActionMenu', 'MenuButton']);
  assert.deepEqual(result.candidates.map(item => [item.tag, item.rule]), [['MenuButton', 'icon-button-name']]);
});

test('catches the empty native select from the signing panel without matching comments or strings', () => {
  const result = inspectSource('feature.tsx', '// <select/>\nconst help = "<input/>"; const view = <label>主体<select aria-label="主体" /></label>');
  assert.equal(result.failures.length, 1);
  assert.equal(result.failures[0].rule, 'standard-control');
});
test('accepts standard named form fields and reports unlabeled fields for review', () => {
  const result = inspectSource('feature.tsx', 'const view = <><Form.Item label="主体"><Select /></Form.Item><Input aria-label="搜索" /><Input /></>');
  assert.equal(result.failures.length, 0);
  assert.equal(result.candidates.length, 1);
});
test('allows only registered, named file protocol inputs excluded from the tab order', () => {
  const exceptions = [{ file: 'file.tsx', tag: 'input', reason: 'Button-triggered file protocol' }];
  assert.equal(inspectSource('file.tsx', 'const view = <input type="file" tabIndex={-1} aria-label="文件选择" />', exceptions).failures.length, 0);
  assert.equal(inspectSource('file.tsx', 'const view = <input type="file" />', exceptions).failures.length, 2);
  assert.equal(inspectSource('other.tsx', 'const view = <input type="file" tabIndex={-1} aria-label="文件选择" />', exceptions).failures[0].rule, 'registered-exception');
});
test('requires explicit native button type even in a professional workbench exception', () => {
  const exceptions = [{ file: 'canvas.tsx', tag: 'button', reason: 'Canvas toolbar' }];
  assert.equal(inspectSource('canvas.tsx', 'const view = <button type="button">缩放</button>', exceptions).failures.length, 0);
  assert.equal(inspectSource('canvas.tsx', 'const view = <button>缩放</button>', exceptions).failures[0].rule, 'button-type');
});

test('does not authorize additional native controls through an existing file exception', () => {
  const exceptions = [{ file: 'cards.tsx', tag: 'button', reason: 'One registered selection card', maxCount: 1 }];
  const result = inspectSource('cards.tsx', 'const view = <><button type="button">选择卡</button><button type="button">普通操作</button></>', exceptions);
  assert.equal(result.failures.length, 1);
  assert.equal(result.failures[0].rule, 'registered-exception');
});
