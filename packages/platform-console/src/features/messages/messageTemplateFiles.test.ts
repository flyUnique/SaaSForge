import { expect, it, vi } from 'vitest';
import { withUploadedPendingEmailFiles } from './messageTemplateFiles';

const upload = vi.hoisted(() => vi.fn());
vi.mock('../../shared/api/fileApi', () => ({ directUploadFile: upload }));

it('inserts local files into their original positions without overwriting existing references', async () => {
  upload.mockImplementation(async (file: File) => ({ fileCode: 'new-' + file.name }));
  const existing = { source: 'CONTEXT_FILE', variableName: 'document', required: true };
  const signature = { cid: 'used', fileCode: 'previous' };
  const body = await withUploadedPendingEmailFiles(
    '9007199254740993',
    {
      ownerScope: 'TENANT',
      templateName: '通知',
      channels: ['EMAIL'],
      contentFormat: 'HTML',
      messageType: 'TRANSACTIONAL',
      bodyTemplate: '内容',
      variablesSchema: '{}',
      configPayload: JSON.stringify({
        email: {
          signature: { mode: 'TEMPLATE_CUSTOM', inlineImages: [signature] },
          attachments: [existing, { source: 'STATIC_FILE', fileCode: 'keep' }]
        }
      })
    },
    [
      { kind: 'STATIC_ATTACHMENT', file: new File(['one'], 'a.txt'), required: true, index: 0 },
      { kind: 'STATIC_ATTACHMENT', file: new File(['two'], 'b.txt'), required: false, displayName: '明细', index: 2 },
      { kind: 'SIGNATURE_IMAGE', file: new File(['logo'], 'logo.png'), cid: 'logo', index: 0 }
    ]
  );
  const { email } = JSON.parse(body.configPayload);
  expect(email.attachments).toEqual([
    { source: 'STATIC_FILE', fileCode: 'new-a.txt', displayName: 'a.txt', required: true },
    existing,
    { source: 'STATIC_FILE', fileCode: 'new-b.txt', displayName: '明细', required: false },
    { source: 'STATIC_FILE', fileCode: 'keep' }
  ]);
  expect(email.signature.inlineImages).toEqual([{ cid: 'logo', fileCode: 'new-logo.png' }, signature]);
  expect(upload).toHaveBeenCalledWith(
    expect.any(File),
    expect.objectContaining({
      bizId: '9007199254740993',
      bizType: 'message_template',
      bizRole: 'email_attachment'
    })
  );
});
