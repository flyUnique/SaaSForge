import { describe, expect, it } from 'vitest';
import { contractTemplatePreviewErrorCodes } from '../../../../entities/contract/types';
import { previewErrorCodeMessage } from './contractTemplatePreviewModel';

describe('unknown PDF conversion result', () => {
  it('preserves the explicit unknown code and its reconciliation message', () => {
    expect(contractTemplatePreviewErrorCodes).toContain('CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN');
    expect(previewErrorCodeMessage('CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN'))
      .toBe('PDF 转换结果未知，请核对原请求');
  });
});
