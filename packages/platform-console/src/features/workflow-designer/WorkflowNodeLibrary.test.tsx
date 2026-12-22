import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WORKFLOW_NODE_DEFINITIONS } from './workflowNodeRegistry';

import {
  WORKFLOW_NODE_DRAG_MIME,
  WorkflowNodeLibrary
} from './WorkflowNodeLibrary';

describe('WorkflowNodeLibrary', () => {
  afterEach(cleanup);

  it('searches by type and label', async () => {
    const user = userEvent.setup();
    render(<WorkflowNodeLibrary editable onAdd={vi.fn()} />);

    await user.type(screen.getByRole('searchbox', { name: '搜索节点' }), 'Agent');

    expect(screen.getByRole('button', { name: /AI Agent/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /人工表单/ })).not.toBeInTheDocument();
  });

  it('filters the catalog by category', async () => {
    const user = userEvent.setup();
    render(<WorkflowNodeLibrary editable onAdd={vi.fn()} />);

    await user.click(screen.getByRole('button', { name: '控制流' }));

    expect(screen.getByRole('button', { name: /条件判断/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /循环/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /AI Agent/ })).not.toBeInTheDocument();
  });

  it('offers every registered node and omits reserved node placeholders', () => {
    render(<WorkflowNodeLibrary editable onAdd={vi.fn()} />);

    expect(screen.queryByRole('button', { name: /子流程/ })).not.toBeInTheDocument();
    expect(screen.queryByText('运行时暂未支持')).not.toBeInTheDocument();
    for (const definition of WORKFLOW_NODE_DEFINITIONS.filter(node => node.availability === 'available')) {
      const control = screen.getByRole('button', { name: new RegExp(`^[^\\p{L}]*${definition.label}`, 'u') });
      if (definition.type === 'START') expect(control).toBeDisabled();
      else expect(control).toBeEnabled();
    }
  });

  it('disables a node type whose backing capability is unavailable', async () => {
    const user = userEvent.setup();
    const onAdd = vi.fn();
    render(
      <WorkflowNodeLibrary
        editable
        unavailableNodeTypes={{ AGENT: 'Agent 能力未启用' }}
        onAdd={onAdd}
      />
    );

    const agent = screen.getByRole('button', { name: /AI Agent/ });
    expect(agent).toBeDisabled();
    expect(screen.getByText('Agent 能力未启用')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /人工表单/ })).toBeEnabled();
    await user.click(agent);
    expect(onAdd).not.toHaveBeenCalled();
  });

  it('adds on click and exposes a stable drag payload', async () => {
    const user = userEvent.setup();
    const onAdd = vi.fn();
    const setData = vi.fn();
    render(<WorkflowNodeLibrary editable onAdd={onAdd} />);

    const form = screen.getByRole('button', { name: /人工表单/ });
    await user.click(form);
    fireEvent.dragStart(form, { dataTransfer: { setData, effectAllowed: '' } });

    expect(onAdd).toHaveBeenCalledWith('FORM');
    expect(setData).toHaveBeenCalledWith(WORKFLOW_NODE_DRAG_MIME, 'FORM');
  });
});
