import { CaretDownFilled } from '@ant-design/icons';
import { Tree } from 'antd';
import type { DataNode, TreeProps } from 'antd/es/tree';
import type { KeyboardEvent } from 'react';

export type ConsoleTreeNode = Omit<DataNode, 'children'> & {
  /** Plain text for the keyboard path when the displayed title contains a checkbox. */
  label?: string;
  children?: ConsoleTreeNode[];
};

type ConsoleTreeProps = Pick<TreeProps, 'expandedKeys' | 'onExpand' | 'selectedKeys' | 'onSelect' | 'defaultExpandAll' | 'selectable'> & {
  'aria-label': string;
  treeData: ConsoleTreeNode[];
};

function activeNode(input: HTMLElement) {
  return input.closest('.ant-tree')?.querySelector<HTMLElement>('.ant-tree-treenode-active');
}

// Permission trees render their own checkboxes. Keep rc-tree in charge of
// arrow navigation and let the same controls enforce saving and inheritance.
function activatePermission(event: KeyboardEvent<HTMLDivElement>) {
  if ((event.key !== ' ' && event.key !== 'Enter') || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey
    || event.nativeEvent.isComposing || event.defaultPrevented) return;
  const node = activeNode(event.currentTarget);
  if (!node) return;
  event.preventDefault();
  if (event.repeat) return;
  const checkbox = node.querySelector<HTMLInputElement>('input[type="checkbox"]');
  const branch = node.querySelector<HTMLElement>('.ant-tree-switcher:not(.ant-tree-switcher-noop)');
  if (branch && (!checkbox || event.key === 'Enter')) branch.click();
  else checkbox?.click();
}

export function ConsoleTree(props: ConsoleTreeProps) {
  function handleKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key.startsWith('Arrow')) {
      // rc-tree scrolls its virtual list, but a full-height tree can also be
      // clipped by the document, an organization sidebar or a modal body.
      const input = event.currentTarget;
      input.ownerDocument.defaultView?.requestAnimationFrame(() => {
        if (input.ownerDocument.activeElement === input) {
          activeNode(input)?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
        }
      });
    } else if (props.selectable === false) activatePermission(event);
  }

  return <Tree {...props} className="console-tree" motion={false} blockNode switcherIcon={<CaretDownFilled aria-hidden />}
    onKeyDown={handleKeyDown} />;
}
