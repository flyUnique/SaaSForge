import { act, renderHook, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { useWorkflowDesignerAnalysis } from './useWorkflowDesignerAnalysis';
import { analyzeWorkflowDesigner } from '../../shared/api/workflowDesignerAnalysisApi';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
function createEmptyDesignerDocument(flowCode: string, flowName: string, version: number): WorkflowDesignerDocument { return { flowCode, flowName, version, metadataScope: 'APP', flowMode: 'GRAPH', status: 'DRAFT', nodes: [], edges: [], limits: {} }; }
vi.mock('../../shared/api/workflowDesignerAnalysisApi', () => ({ analyzeWorkflowDesigner: vi.fn() }));
const response = { templateId: '1', flowCode: 'TEST', version: 1, authoringDigest: 'a', revisionDigest: 'r', nativeConditionAvailable: false, nodes: [], edges: [], diagnostics: [] };
describe('useWorkflowDesignerAnalysis', () => {
  afterEach(() => { vi.clearAllMocks(); });
  it('never uses old metadata as the current draft analysis after editing or changing session', async () => {
    const pending: Array<(value: typeof response) => void> = [];
    vi.mocked(analyzeWorkflowDesigner).mockImplementation(() => new Promise<typeof response>((resolve) => pending.push(resolve)));
    const document = createEmptyDesignerDocument('TEST', '测试', 1);
    const { result, rerender } = renderHook(({ doc, metadataScope }) => useWorkflowDesignerAnalysis(doc, metadataScope, true, 0), { initialProps: { doc: document, metadataScope: 'app1:user1' } });
    await waitFor(() => expect(pending).toHaveLength(1));
    rerender({ doc: { ...document, flowName: '修改' }, metadataScope: 'app1:user1' });
    await waitFor(() => expect(pending).toHaveLength(2));
    await act(async () => pending[0](response));
    expect(result.current.analysis).toBeUndefined();
    await act(async () => pending[1]({ ...response, authoringDigest: 'new' }));
    expect(result.current.analysis?.authoringDigest).toBe('new');
    rerender({ doc: document, metadataScope: 'app2:user2' });
    expect(result.current.analysis).toBeUndefined();
    expect(result.current.contracts).toBeUndefined();
  });
  it('does not request contracts when permission is missing', () => {
    renderHook(() => useWorkflowDesignerAnalysis(createEmptyDesignerDocument('TEST', '测试', 1), 's', false, 0));
    expect(analyzeWorkflowDesigner).not.toHaveBeenCalled();
  });
});
