import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkflowNodePicker } from './WorkflowNodePicker';

describe('WorkflowNodePicker', () => {
  it('does not advertise reserved child-workflow nodes', () => {
    render(<WorkflowNodePicker request={{ kind: 'blank' }} onClose={vi.fn()} onSelect={vi.fn()} />);
    expect(screen.queryByRole('button', { name: /子流程/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^等待/  })).toBeEnabled();
  });

  afterEach(cleanup);

  it('returns the source context when adding after an output port', async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();
    render(
      <WorkflowNodePicker
        request={{ kind: 'source', source: { nodeKey: 'start', portKey: 'success' } }}
        onClose={vi.fn()}
        onSelect={onSelect}
      />
    );

    await user.click(screen.getByRole('button', { name: /人工表单/ }));

    expect(onSelect).toHaveBeenCalledWith({
      type: 'FORM',
      source: { nodeKey: 'start', portKey: 'success' }
    });
  });

  it('returns the edge context when inserting into a connection', async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();
    render(
      <WorkflowNodePicker
        request={{ kind: 'edge', edgeKey: 'start-success-collect' }}
        onClose={vi.fn()}
        onSelect={onSelect}
      />
    );

    await user.click(screen.getByRole('button', { name: /AI Agent/ }));

    expect(onSelect).toHaveBeenCalledWith({ type: 'AGENT', edgeKey: 'start-success-collect' });
  });

  it('does not offer start, end, or runtime-disabled nodes that cannot be inserted', () => {
    render(
      <WorkflowNodePicker
        request={{ kind: 'edge', edgeKey: 'edge-1' }}
        onClose={vi.fn()}
        onSelect={vi.fn()}
      />
    );

    expect(screen.queryByRole('button', { name: /^开始/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /结束/ })).toBeDisabled();
    expect(screen.queryByRole('button', { name: /子流程/ })).not.toBeInTheDocument();
  });

  it('does not offer a node type whose backing capability is unavailable', () => {
    render(
      <WorkflowNodePicker
        request={{ kind: 'source', source: { nodeKey: 'start', portKey: 'success' } }}
        unavailableNodeTypes={{ AGENT: 'Agent 能力未启用' }}
        onClose={vi.fn()}
        onSelect={vi.fn()}
      />
    );

    expect(screen.getByRole('button', { name: /AI Agent/ })).toBeDisabled();
    expect(screen.getByText('Agent 能力未启用')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /人工表单/ })).toBeEnabled();
  });
  it('closes with Escape and leaves the graph untouched', async () => {
    const onClose = vi.fn();
    const onSelect = vi.fn();
    render(<WorkflowNodePicker request={{ kind: 'source', source: { nodeKey: 'start', portKey: 'success' } }} onClose={onClose} onSelect={onSelect} />);
    await userEvent.keyboard('{Escape}');
    expect(onClose).toHaveBeenCalledOnce();
    expect(onSelect).not.toHaveBeenCalled();
  });

  it('shows recently used types and filters the picker by name', async () => {
    render(<WorkflowNodePicker request={{ kind: 'source', source: { nodeKey: 'start', portKey: 'success' } }} recentTypes={['AGENT']} onClose={vi.fn()} onSelect={vi.fn()} />);
    expect(screen.getByRole('button', { name: /AI Agent/ })).toHaveTextContent('最近使用');
    await userEvent.type(screen.getByRole('searchbox', { name: '搜索可添加节点' }), '人工');
    expect(screen.queryByRole('button', { name: /AI Agent/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /人工表单/ })).toBeEnabled();
  });
});
