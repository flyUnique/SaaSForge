import { describe, expect, it } from 'vitest';
import { extractCidReferences, insertCidImage, selectInlineImage } from './emailInlineImageHelpers';
import { validateEmailSignatureVariables } from './useMessageEmailSettings';

describe('mail signature images and variables', () => {
  it('skips untouched rows and avoids collisions when another image has the same filename', () => {
    const pendingFile = new File(['png'], 'Logo.png', { type: 'image/png' });
    const first = selectInlineImage([undefined, undefined], 0, { pendingFile });
    const next = selectInlineImage([first, undefined, { cid: 'LOGO-2' }], 1, { pendingFile });
    expect(first.cid).toBe('logo');
    expect(next.cid).toBe('logo-3');
    expect(extractCidReferences(insertCidImage('<p>团队</p>', next.cid!))).toEqual(['logo-3']);
  });

  it('keeps a custom content ID but drops the previous pending upload on manual selection', () => {
    const pendingFile = new File(['image'], 'Logo.png');
    const selected = selectInlineImage([{ cid: 'team-icon', pendingFile }], 0, { fileCode: 'saved-logo' });
    expect(selected).toEqual({ cid: 'team-icon', fileCode: 'saved-logo' });
  });

  it('checks all placeholders against the email channel variables', async () => {
    await expect(validateEmailSignatureVariables(null, '{{senderName}} {{senderAddress}} {{providerCode}}'))
      .resolves.toBeUndefined();
    await expect(validateEmailSignatureVariables(null, '{{senderName}} {{phone}}')).rejects.toThrow('phone');
  });
});
