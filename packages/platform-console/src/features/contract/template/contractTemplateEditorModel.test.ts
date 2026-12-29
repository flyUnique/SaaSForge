import { describe, expect, it } from 'vitest';
import { parseJsonNumberInput } from '../../../shared/utils/jsonNumber';
import type { ContractSignFieldDefinition } from '../../../entities/contract/types';
import {
  buildDefaultContractSignerSchema, buildVariableSchema, normalizeSignerOrder, readVariableDefinitions,
  reconcileSampleData, reconcileSignFields, reconcileSigningOptions, sampleDataIssues, signFieldKeyErrors
} from './contractTemplateEditorModel';

describe('contract definition edits', () => {
  it('keeps lossy and unfinished samples out of numeric previews without rewriting the input', () => {
    const schema = { properties: { count: { type: 'integer' }, cost: { type: 'number' } }, required: ['count'] };
    expect(parseJsonNumberInput('')).toBeUndefined();
    expect(parseJsonNumberInput('-0.00')).toBe(-0);
    expect(parseJsonNumberInput('1.20e-1')).toBe(0.12);
    for (const input of ['-', '1a', '9007199254740993', '0.1234567890123456789', '1e-400']) {
      const cost = parseJsonNumberInput(input);
      expect(cost).toBe(input);
      expect([...sampleDataIssues(schema, { count: 0, cost }).keys()]).toEqual(['cost']);
    }
    expect(sampleDataIssues(schema, { count: 2.5 }).get('count')).toContain('必须是整数');
    expect(sampleDataIssues(schema, {}).get('count')).toContain('必填变量缺少');
    expect(sampleDataIssues(schema, { count: -5 }).size).toBe(0);
  });

  it('points to the later duplicate key and a blank key by position', () => {
    const field = { fieldKey: 'SEAL' };
    expect([...signFieldKeyErrors([field, { ...field, fieldKey: ' SEAL ' }, { ...field, fieldKey: ' ' }])]).toEqual([
      [1, '签署区 SEAL：区域标识重复'], [2, '签署区第 3 行：区域标识不能为空']
    ]);
  });

  it('keeps defaults per entity, drops unavailable options and leaves ambiguous changes unselected', () => {
    const available = [
      { id: '1', signingEntityId: 'A' }, { id: '2', signingEntityId: 'A' },
      { id: '3', signingEntityId: 'B' }, { id: '4', signingEntityId: 'B' },
      { id: '5', signingEntityId: 'C' }
    ];
    expect(reconcileSigningOptions(['A', 'B'], ['1', '2', '3', '4', '5'], { A: '2', B: '1' }, available))
      .toEqual({ ids: ['1', '2', '3', '4'], defaults: { A: '2' } });
    expect(reconcileSigningOptions(['B'], ['4', 'expired'], { A: '1', B: 'expired' }, available))
      .toEqual({ ids: ['4'], defaults: { B: '4' } });
    expect(reconcileSigningOptions([], ['1'], { A: '1' }, available)).toEqual({ ids: [], defaults: {} });
  });

  it('retains a word separator while rebuilding the schema for an unfinished label', () => {
    const [definition] = readVariableDefinitions({ properties: { contact: { type: 'string' } } });
    const [draft] = readVariableDefinitions(buildVariableSchema([{ ...definition, title: 'Contact ', description: 'Phone ' }]));
    expect(draft).toMatchObject({ title: 'Contact ', description: 'Phone ' });
  });

  it('keeps a required sample while erasing a key and typing its replacement, but removes a deleted variable', () => {
    const before = readVariableDefinitions({ properties: { amount: { type: 'integer' } }, required: ['amount'] });
    const empty = readVariableDefinitions(buildVariableSchema([{ ...before[0], key: '' }]));
    const renamed = readVariableDefinitions(buildVariableSchema([{ ...empty[0], key: 'total' }]));
    const pending = reconcileSampleData({ amount: 0 }, before, empty);
    const result = reconcileSampleData(pending, empty, renamed);
    expect(result).toEqual({ total: 0 });
    expect(renamed[0].required).toBe(true);
    expect(reconcileSampleData(result, renamed, [])).toEqual({});
  });

  it('retains the chosen seal when renaming or moving a signer, and recalculates it when changing source', () => {
    const [ours, customer] = buildDefaultContractSignerSchema();
    const field: ContractSignFieldDefinition = {
      signerKey: ours.signerKey, fieldKey: 'SEAL', actionsBySignerType: { ORGANIZATION: 'ORG_SEAL' },
      positionType: 'COORDINATE', width: '120', height: '48', sealPurpose: 'CONTRACT_SEAL'
    };
    const renamed = { ...ours, signerKey: 'ISSUER' };
    const fields = reconcileSignFields([field], [ours, customer], [renamed, customer]);
    const moved = normalizeSignerOrder([customer, renamed]);
    const reordered = reconcileSignFields(fields, [renamed, customer], moved);
    expect(reordered).toEqual([{ ...field, signerKey: 'ISSUER' }]);
    const changed = reconcileSignFields(reordered, moved, [moved[0], { ...moved[1], source: 'BUSINESS_PARTY' }]);
    expect(changed[0].sealPurpose).toBe('COUNTERPARTY_SIGNATURE');
  });
});
