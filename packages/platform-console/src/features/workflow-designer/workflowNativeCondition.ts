export function createNativeCondition(loop = false): Record<string, unknown> {
  return { schemaVersion: 1, mode: 'EXCLUSIVE', defaultPort: loop ? 'done' : 'false', rules: [] };
}

export function createNativeConditionRule(index: number, loop = false): Record<string, unknown> {
  return { ruleKey: `rule_${index}`, portKey: loop ? 'body' : 'true', priority: index * 10,
    authoringMode: 'BUILDER', expression: { providerCode: 'AVIATOR', providerContractVersion: '1', dialectVersion: 'SAFE_V1' },
    builderDefinition: { field: '', operator: 'EQUALS', value: '' } };
}
