import { describe, expect, it } from 'vitest';
import { parseWorkflowDesignerAnalysis, parseWorkflowDesignerNodeTest } from './workflowDesignerAnalysisApi';

export const analysisFixture = {
  templateId: '900719925474099312', flowCode: 'TEST', version: 2, authoringDigest: 'author', revisionDigest: 'revision',
  nativeConditionAvailable: false, nativeConditionUnavailableReason: '原生运行未启用',
  nodes: [{ nodeKey: 'tool', inputFields: [], outputPorts: [], argumentsSchema: {}, argumentFields: [], availableInputs: [{
    path: 'output.name', referenceKey: null, sourceNodeKey: 'start', sourcePort: null, type: 'STRING', elementType: null,
    required: true, nullable: false, available: true, argumentReference: false, reason: '需顶层别名'
  }], inputAvailable: true, unavailableReason: null, testModes: ['ARGUMENTS'] }], edges: [],
  diagnostics: [{ code: 'MISSING', message: '缺少字段', nodeKey: 'tool', field: 'arguments.name', ruleKey: 'r1', jsonPointer: '/config/arguments/name' }]
};
describe('workflowDesignerAnalysisApi', () => {
  it('accepts native condition previews without losing the rest of the analysis response', () => {
    const result = parseWorkflowDesignerAnalysis({ ...analysisFixture, nativeConditionAvailable: true, nodes: [
      ...analysisFixture.nodes, { ...analysisFixture.nodes[0], nodeKey: 'gate', runtimeAvailable: true, runtimeUnavailableReason: null, testModes: ['CONDITION'] }
    ] });
    expect(result.nodes).toHaveLength(2);
    expect(result.nodes[1]).toMatchObject({ runtimeAvailable: true, testModes: ['CONDITION'] });
    expect(parseWorkflowDesignerNodeTest({ mode: 'CONDITION', status: 'SUCCEEDED', templateId: '1', authoringDigest: 'a', nodeKey: 'gate',
      output: { ok: true }, selectedPorts: ['true'], diagnostics: [] })).toMatchObject({ mode: 'CONDITION', selectedPorts: ['true'] });
  });
  it('preserves source availability, large string identity and field diagnostic coordinates', () => {
    const result = parseWorkflowDesignerAnalysis(analysisFixture);
    expect(result.templateId).toBe('900719925474099312');
    expect(result.nodes[0].availableInputs[0]).toMatchObject({ argumentReference: false, path: 'output.name', referenceKey: undefined });
    expect(result.diagnostics[0]).toMatchObject({ field: 'arguments.name', ruleKey: 'r1', jsonPointer: '/config/arguments/name' });
  });
  it.each([
    { ...analysisFixture, templateId: 123 },
    { ...analysisFixture, nativeConditionAvailable: 'false' },
    { ...analysisFixture, nodes: [{ ...analysisFixture.nodes[0], testModes: ['UNSAFE_RUN'] }] },
    { ...analysisFixture, nodes: [{ ...analysisFixture.nodes[0], availableInputs: [{ ...analysisFixture.nodes[0].availableInputs[0], available: 'yes' }] }] }
  ])('rejects malformed or unsupported analysis data %#', (value) => {
    expect(() => parseWorkflowDesignerAnalysis(value)).toThrow();
  });
  it('keeps unsupported test responses distinct from successful empty output', () => {
    expect(parseWorkflowDesignerNodeTest({ mode: 'TOOL', status: 'UNSUPPORTED', templateId: '1', authoringDigest: 'a',
      nodeKey: 'tool', jobId: null, output: {}, selectedPorts: [], diagnostics: [], unavailableReason: '该能力需要审批' }))
      .toMatchObject({ status: 'UNSUPPORTED', unavailableReason: '该能力需要审批' });
  });
});
