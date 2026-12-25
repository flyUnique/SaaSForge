import { describe, expect, it } from 'vitest';
import { contractTemplatePreviewErrorCodes } from '../../../../entities/contract/types';
import { previewErrorCodeMessage, previewJobErrorMessage } from './contractTemplatePreviewModel';

describe('unknown PDF conversion result', () => {
  it('preserves the explicit unknown code and its reconciliation message', () => {
    expect(contractTemplatePreviewErrorCodes).toContain('CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN');
    expect(previewErrorCodeMessage('CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN'))
      .toBe('PDF 转换结果未知，请核对原请求');
  });
});

describe('contract preview layout failures', () => {
  it.each([
    ['CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID', '匹配序号超出范围，请修改“匹配第几处”'],
    ['CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS', '签署区超出页面范围，请调整位置或尺寸']
  ] as const)('recognizes %s and tells the editor which field to change', (errorCode, text) => {
    expect(contractTemplatePreviewErrorCodes).toContain(errorCode);
    expect(previewJobErrorMessage({
      jobId: '701', status: 'FAILED', errorCode, pages: [], keywordMatches: [], resolvedFields: []
    })).toBe(text);
  });
});
