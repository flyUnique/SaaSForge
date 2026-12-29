import { expect, it, vi } from 'vitest';
import { createEmailRenderer, renderFragment, type DescribeUpload } from './notificationEmail';

const descriptor = { filename: 'statement.txt', contentType: 'text/plain', sizeBytes: '1024' };
const fixed = { source: 'STATIC_FILE', fileCode: 'statement' };

function template(email: unknown, contentFormat = 'PLAIN_TEXT') {
  return { id: '901', contentFormat, configPayload: JSON.stringify({ email }) };
}

it('renders only the exact placeholders used by SimpleMessageTemplateRenderer and inserts plain-text signatures literally', () => {
  const body = renderFragment('总额{{amount}} {{ amount }} ${amount}', { amount: '$&' });
  const render = createEmailRenderer(vi.fn(), () => ({
    account: { id: '701', senderName: '运营', senderAddress: 'mail@example.invalid', providerCode: 'SMTP' },
    signature: { textTemplate: '{{senderName}} {{providerCode}}' }
  }));
  const message = render(template({ signature: { mode: 'ACCOUNT_DEFAULT' } }), body, { senderName: 'other' });
  expect(message.body).toBe('总额$& {{ amount }} ${amount}\n\n运营 SMTP');
});

it('uses the supplied business binding for a context attachment and keeps the same name for skipped files', () => {
  const describe: DescribeUpload = (code, binding) => {
    if (code === 'file-3' && binding.bizType === 'report' && binding.bizId === '123' && binding.bizRole === 'export')
      return descriptor;
  };
  const render = createEmailRenderer(describe, () => undefined);
  const item = template({
    attachments: [
      {
        source: 'CONTEXT_FILE',
        variableName: 'exported',
        displayName: '对账单.txt',
        required: false,
        binding: { bizTypeField: 'type', bizIdField: 'id', bizRole: 'export' }
      }
    ]
  });
  const input = { exported: 'file-3', type: 'report', id: '123' };
  expect(render(item, '正文', input).attachments).toEqual([
    { ...descriptor, filename: '对账单.txt', resolutionStatus: 'RESOLVED' }
  ]);
  expect(render(item, '正文', { ...input, id: '124' }).attachments).toEqual([
    { filename: '对账单.txt', resolutionStatus: 'SKIPPED', errorCode: 'EMAIL_ATTACHMENT_FORBIDDEN' }
  ]);
  expect(render(item, '正文', { ...input, id: ' ' }).attachments[0]).toMatchObject({
    errorCode: 'EMAIL_ATTACHMENT_CONTEXT_MISSING'
  });
});

it('counts resolved attachments exactly up to 15 MiB and rejects the next byte', () => {
  const render = createEmailRenderer(
    (code) => {
      if (code === 'missing') return;
      return { ...descriptor, sizeBytes: code === 'statement' ? String(15 * 1024 * 1024) : '1' };
    },
    () => undefined
  );
  const attachments = [fixed, { ...fixed, fileCode: 'missing', required: false }];
  expect(render(template({ attachments }), '正文').attachments).toHaveLength(2);
  expect(() => render(template({ attachments: [...attachments, { ...fixed, fileCode: 'one' }] }), '正文')).toThrow(
    expect.objectContaining({ code: 'EMAIL_ATTACHMENT_LIMIT_EXCEEDED' })
  );
});

it('checks the inline image MIME type only for HTML mail and never treats text as an image', () => {
  const lookup = vi.fn(() => descriptor);
  const render = createEmailRenderer(lookup, () => undefined);
  const signature = {
    mode: 'TEMPLATE_CUSTOM',
    contentTemplate: '签名',
    inlineImages: [{ cid: 'logo', fileCode: 'text' }]
  };
  expect(render(template({ signature }), '正文').inlineImages).toEqual([]);
  expect(lookup).not.toHaveBeenCalled();
  expect(() => render(template({ signature }, 'HTML'), '<p>正文</p>')).toThrow(
    expect.objectContaining({ code: 'EMAIL_INLINE_IMAGE_FORBIDDEN' })
  );
  expect(lookup).toHaveBeenCalledWith('text', {
    bizType: 'message_template',
    bizId: '901',
    bizRole: 'email_signature_image'
  });
});

it('renders case-insensitive signatures and resolves lower-case sources with their original file owner', () => {
  const tenant = vi.fn(() => descriptor);
  const shared = vi.fn(() => descriptor);
  const render = createEmailRenderer(tenant, vi.fn(), shared);
  const email = template({
    signature: { mode: 'template_custom', contentTemplate: '结算中心' },
    attachments: [
      { source: 'static_file', fileCode: 'statement' },
      {
        source: 'Context_File',
        variableName: 'receipt',
        binding: { bizTypeField: 'kind', bizIdField: 'ref', bizRole: 'receipt' }
      }
    ]
  });
  const result = render({ ...email, tenantId: null }, '对账', { receipt: 'bill', kind: 'invoice', ref: '12' });
  expect(result.emailSignatureMode).toBe('TEMPLATE_CUSTOM');
  expect(result.body).toBe('对账\n\n结算中心');
  expect(shared).toHaveBeenCalledWith('statement', {
    bizType: 'message_template',
    bizId: '901',
    bizRole: 'email_attachment'
  });
  expect(tenant).toHaveBeenCalledWith('bill', { bizType: 'invoice', bizId: '12', bizRole: 'receipt' });
});
