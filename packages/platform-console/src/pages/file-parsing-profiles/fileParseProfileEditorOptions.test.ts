import { describe, expect, it } from 'vitest';
import type { FileParseStageDefinition } from '../../entities/file-parsing/types';
import { allocateStageWeights, createDefaultStageConfig, createStageDefinition, normalizeStageConfig, stageLabel } from '../../features/file-parsing/profile-editor/fileParseProfileEditorOptions';
const stage = (stageCode: FileParseStageDefinition['stageCode'], weight: number): FileParseStageDefinition => ({
  stageCode, weight, processorCode: `registered.${stageCode}`, processorVersion: '3', routePolicyCode: 'local', skipped: false, safeParameters: { source: stageCode }
});
describe('composable parsing profile stages', () => {
  it('defaults preprocessing to the registered local route instead of an unconfigured remote target', () => {
    const preprocess = createStageDefinition('PREPROCESS', {
      processors: [{ processorCode: 'builtin.document-preprocess', processorVersion: '1', stageCode: 'PREPROCESS', allowedTargets: ['IN_PROCESS', 'MANAGED_FUNCTION'], safeParameterSchema: { type: 'object' }, skippable: true }],
      routePolicies: [{ policyCode: 'managed-function-only-v1' }, { policyCode: 'local-only-v1' }],
      contentTypes: [], businessHandlers: []
    });
    expect(preprocess.routePolicyCode).toBe('local-only-v1');
  });

  it('leaves the route explicit for a remote-only processor instead of defaulting to an unsupported local target', () => {
    const definition = createStageDefinition('PREPROCESS', {
      processors: [{ processorCode: 'registered.remote', processorVersion: '1', stageCode: 'PREPROCESS', allowedTargets: ['MANAGED_FUNCTION'], safeParameterSchema: { type: 'object' }, skippable: true }],
      routePolicies: [{ policyCode: 'managed-function-only-v1' }, { policyCode: 'local-only-v1' }],
      contentTypes: [], businessHandlers: []
    });
    expect(definition.processorCode).toBe('registered.remote');
    expect(definition.routePolicyCode).toBe('');
  });

  it('does not fall back to the first route when the supported local policy is not registered', () => {
    const definition = createStageDefinition('PREPROCESS', {
      processors: [{ processorCode: 'registered.local', processorVersion: '1', stageCode: 'PREPROCESS', allowedTargets: ['IN_PROCESS'], safeParameterSchema: { type: 'object' }, skippable: true }],
      routePolicies: [{ policyCode: 'managed-function-only-v1' }],
      contentTypes: [], businessHandlers: []
    });
    expect(definition.routePolicyCode).toBe('');
  });

  it('preserves a reduced configured pipeline including weights and parameters', () => {
    const stages = [stage('INPUT_VALIDATE', 10), stage('EXTRACT', 60), stage('BUSINESS_VALIDATE', 20), stage('BUILD_CANDIDATE', 10)];
    expect(normalizeStageConfig(stages)).toEqual(stages);
    expect(normalizeStageConfig(stages)[1]).not.toBe(stages[1]);
  });
  it.each([1, 4, 9, 13])('allocates positive weights for %i configured stages and zero for skipped stages', count => {
    const flags = Array.from({ length: count }, (_, index) => count > 1 && index === 1);
    const weights = allocateStageWeights(flags);
    expect(weights).toHaveLength(count);
    expect(weights.reduce((sum, weight) => sum + weight, 0)).toBe(100);
    weights.forEach((weight, index) => expect(flags[index] ? weight === 0 : Number.isInteger(weight) && weight > 0).toBe(true));
  });
  it('rejects duplicate stages instead of silently discarding configuration', () => {
    expect(() => normalizeStageConfig([stage('EXTRACT', 50), stage('EXTRACT', 50)])).toThrow(/重复/);
  });
  it('does not invent unregistered processors when a capability catalog is empty', () => {
    const stages = createDefaultStageConfig({ processors: [], routePolicies: [], contentTypes: [], businessHandlers: [] });
    expect(stages.map(item => item.stageCode)).toEqual(['INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE']);
    expect(stages.every(item => item.processorCode === '' && item.processorVersion === '' && item.routePolicyCode === '')).toBe(true);
  });
  it('provides user labels for the new preparation and transformation stages', () => {
    expect(['INITIALIZE', 'PREPARSE', 'ROUTE', 'CLEAN', 'MAP', 'AGGREGATE'].map(code => stageLabel(code as FileParseStageDefinition['stageCode'])))
      .toEqual(['上下文初始化', '预解析', '路由', '清洗', '字段映射', '聚合']);
  });
});
