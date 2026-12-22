import { expect, it } from 'vitest';
import type { ContractSignFieldDefinition } from '../../../../entities/contract/types';
import { createCoordinateSignField } from './contractPdfEditorModel';

const first = createCoordinateSignField({ currentPage: 1, existingFields: [], signers: [] });
const page = { pageNo: 1, width: '320', height: '300', rotation: 0 } as const;
const preview = { pages: [page], keywordMatches: [], resolvedFields: [] };

it('leaves the first rectangle in place and starts a new row when a column would overflow', () => {
  const adjacent = createCoordinateSignField({ currentPage: 1, existingFields: [first], signers: [] });
  expect(first).toMatchObject({ x: '72', y: '72', width: '120', height: '48' });
  expect(adjacent).toMatchObject({ x: '204', y: '72' });
  const next = createCoordinateSignField({ currentPage: 1, existingFields: [first], signers: [], preview });
  expect(next).toMatchObject({ x: '72', y: '132', coordinateOrigin: 'PDF_BOTTOM_LEFT' });
  expect(next.fieldKey).not.toBe(first.fieldKey);
});

it('accounts for resolved keyword positions and ignores other pages', () => {
  const keyword: ContractSignFieldDefinition = { ...first, positionType: 'KEYWORD', keyword: '签章' };
  const existingFields = [keyword, { ...first, fieldKey: 'OTHER', pageNo: 2, y: '132' }];
  const result = createCoordinateSignField({
    existingFields, currentPage: 1, signers: [],
    preview: { ...preview, keywordMatches: [{ fieldKey: keyword.fieldKey, occurrence: 1, pageNo: 1, x: '72', y: '72' }] }
  });
  expect(result).toMatchObject({ x: '72', y: '132' });
});

it('keeps even a fully occupied small page inside the PDF bounds', () => {
  const tiny = { ...page, width: '90', height: '45' };
  const result = createCoordinateSignField({
    existingFields: [{ ...first, x: '0', y: '0' }], currentPage: 1, signers: [], preview: { ...preview, pages: [tiny] }
  });
  expect(result).toMatchObject({ x: '0', y: '0', width: '90', height: '45' });
});
