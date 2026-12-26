import { describe, expect, it } from 'vitest';
import type { ContractSignFieldDefinition } from '../../../entities/contract/types';
import {
  buildDefaultContractSignerSchema, buildVariableSchema, normalizeSignerOrder, readVariableDefinitions,
  reconcileSampleData, reconcileSignFields
} from './contractTemplateEditorModel';

describe('contract definition edits', () => {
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
