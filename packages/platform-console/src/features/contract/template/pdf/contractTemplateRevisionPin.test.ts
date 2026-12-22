import { describe, expect, it } from 'vitest';
import { contractTemplatePreviewFingerprint } from './contractTemplatePreviewModel';

describe('contract document revision pin', () => {
  it('requires a new preview when choosing a new published revision of the same document', () => {
    const input = { templateId: '31', versionId: '41', documentTemplateId: '51',
      documentRevisionId: '9007199254741001', documentMappingId: '61', sampleData: {}, signFields: [] };
    const original = contractTemplatePreviewFingerprint(input);
    expect(contractTemplatePreviewFingerprint({ ...input, documentRevisionId: '9007199254741002' })).not.toBe(original);
    expect(original).toContain('9007199254741001');
    expect(input.documentRevisionId).toBe('9007199254741001');
  });
});
