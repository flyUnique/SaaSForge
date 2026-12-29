import { describe, expect, it } from 'vitest';
import { schemaWithTemplateVariables } from './messageTemplateVariables';

const attachment = {
  source: 'CONTEXT_FILE',
  variableName: ' summary ',
  bizTypeField: 'kind',
  bizIdField: 'reference',
  required: false
} as const;

describe('email attachment variables', () => {
  it('collects only the current context bindings and preserves explicit definitions and event types', () => {
    const current = { kind: { type: 'enum', required: false, description: '分类' } };
    const schema = schemaWithTemplateVariables(current, [], [
      { fieldName: 'reference', fieldType: 'LONG_ID', required: true, description: '来源' }
    ], [attachment, { ...attachment, source: 'STATIC_FILE', variableName: 'oldFile' }]);
    expect(schema).toEqual({
      summary: { type: 'string', required: false },
      reference: { type: 'long_id', required: true, description: '来源' },
      kind: current.kind
    });
    expect(current).not.toHaveProperty('summary');
  });

  it('combines required flags across multiple uses of a field without modifying a manual override', () => {
    const required = { ...attachment, variableName: 'second', required: true };
    const schema = schemaWithTemplateVariables({ kind: { type: 'string', required: false } },
      ['{{summary}}'], [], [attachment, required]);
    expect(schema).toEqual({
      summary: { type: 'string', required: true },
      second: { type: 'string', required: true },
      kind: { type: 'string', required: false },
      reference: { type: 'string', required: true }
    });
  });
});
