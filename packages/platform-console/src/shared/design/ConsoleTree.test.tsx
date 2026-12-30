import { fireEvent, screen } from '@testing-library/react';
import { Checkbox } from 'antd';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ConsoleTree } from './ConsoleTree';

it('announces the current labels and delegates activation to the specific checkbox, respecting disabled and repeated keys', () => {
  const changed = vi.fn();
  renderWithDesign(<ConsoleTree aria-label="授权范围" selectable={false} defaultExpandAll treeData={[{
    key: 'id:root', title: '报表', children: [
      { key: 'id:read', label: '查阅', title: <Checkbox disabled onChange={changed}>查阅</Checkbox> },
      { key: 'id:edit', label: '编辑', title: <Checkbox onChange={changed}>编辑</Checkbox> }
    ]
  }]} />);
  const keyboard = screen.getByRole('textbox', { name: '授权范围' });
  const tree = screen.getByRole('tree', { name: '授权范围' });
  const down = () => fireEvent.keyDown(keyboard, { key: 'ArrowDown', which: 40, keyCode: 40 });
  fireEvent.focus(keyboard);
  down();
  down();
  expect(screen.getByText('报表 > 查阅')).toBeInTheDocument();
  fireEvent.keyDown(keyboard, { key: ' ', which: 32, keyCode: 32 });
  expect(changed).not.toHaveBeenCalled();
  down();
  expect(screen.getByText('报表 > 编辑')).toBeInTheDocument();
  expect(fireEvent.keyDown(keyboard, { key: ' ', which: 32, keyCode: 32 })).toBe(false);
  expect(changed).toHaveBeenCalledOnce();
  fireEvent.keyDown(keyboard, { key: ' ', which: 32, keyCode: 32, repeat: true });
  fireEvent.keyDown(keyboard, { key: ' ', which: 32, keyCode: 32, ctrlKey: true });
  fireEvent.keyDown(keyboard, { key: ' ', which: 32, keyCode: 32, isComposing: true });
  expect(changed).toHaveBeenCalledOnce();
  expect(screen.getByRole('checkbox', { name: '编辑' })).toBeChecked();
  expect(tree.querySelectorAll('[aria-expanded]')).toHaveLength(1);
  expect(screen.getByRole('treeitem', { name: '报表' })).not.toHaveAttribute('aria-selected');
});
