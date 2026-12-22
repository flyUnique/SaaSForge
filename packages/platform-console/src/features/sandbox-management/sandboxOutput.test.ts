import { describe, expect, it } from 'vitest';
import { createSandboxOutputDecoder, encodeSandboxText } from './sandboxOutput';

describe('sandbox output bytes', () => {
  it('decodes UTF-8 split across stdout chunks independently of stderr', () => {
    const decoder = createSandboxOutputDecoder();
    expect(
      decoder.read({
        stdoutBase64: '4oI=',
        stderrBase64: 'ZXJy',
        eof: false,
        gap: false
      })
    ).toEqual({ stdout: '', stderr: 'err' });
    expect(
      decoder.read({
        stdoutBase64: 'rA==',
        stderrBase64: '',
        eof: true,
        gap: false
      })
    ).toEqual({ stdout: '€', stderr: '' });
  });
  it('discards an incomplete byte sequence after a cursor gap', () => {
    const decoder = createSandboxOutputDecoder();
    decoder.read({
      stdoutBase64: '4oI=',
      stderrBase64: '',
      eof: false,
      gap: false
    });
    expect(
      decoder.read({
        stdoutBase64: 'bmV3',
        stderrBase64: '',
        eof: true,
        gap: true
      }).stdout
    ).toBe('new');
    expect(encodeSandboxText('你好')).toBe('5L2g5aW9');
  });
});
