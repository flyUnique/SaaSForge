import { renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { useWorkflowDesignerViewport } from './useWorkflowDesignerViewport';
describe('workflow designer viewport', () => {
  afterEach(() => document.documentElement.classList.remove('workflow-designer-route'));
  it('restores the console width policy after leaving the designer', () => {
    const { unmount } = renderHook(useWorkflowDesignerViewport);
    expect(document.documentElement).toHaveClass('workflow-designer-route');
    unmount();
    expect(document.documentElement).not.toHaveClass('workflow-designer-route');
  });
  it('does not clear a width policy owned by another mounted surface', () => {
    document.documentElement.classList.add('workflow-designer-route');
    const { unmount } = renderHook(useWorkflowDesignerViewport);
    unmount();
    expect(document.documentElement).toHaveClass('workflow-designer-route');
  });
});
