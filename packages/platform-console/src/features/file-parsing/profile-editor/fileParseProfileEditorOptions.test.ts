import { expect, it } from 'vitest';
import { bytesToMb, mbToBytes } from './fileParseProfileEditorOptions';

it('输入策略按 MB 编辑，重开和保存不丢失原有字节数', () => {
  for (const bytes of [1, 1000, 10_485_759, 13_369_344, 52_428_799, 52_428_800]) {
    expect(mbToBytes(bytesToMb(bytes))).toBe(bytes);
  }
  expect(bytesToMb(mbToBytes(1.23))).toBe(1.23);
});
