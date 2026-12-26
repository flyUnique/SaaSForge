import { cleanup, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { NotificationTemplatePreview } from './NotificationTemplatePreview';

afterEach(cleanup);

it('resolves embedded images from the picker and leaves unresolved references readable without requesting them', () => {
  const content = '<p>通知</p><img src="cid:logo" alt="图标"><img src="cid:unknown" alt="备用图">';
  const renderPreview = (previewUrl?: string) => (
    <NotificationTemplatePreview channel="EMAIL" contentFormat="HTML" body="正文"
      emailSignature={{ content, inlineImages: [{ cid: 'logo', filename: 'logo.png', previewUrl }] }} />
  );
  const { rerender } = renderWithDesign(renderPreview('blob:preview'));
  const frame = () => screen.getByTitle('邮件签名预览');
  expect(frame()).toHaveAttribute('sandbox', 'allow-same-origin');
  expect(frame().getAttribute('srcdoc')).toContain('src="blob:preview"');
  expect(frame().getAttribute('srcdoc')).toContain('备用图');
  expect(frame().getAttribute('srcdoc')).not.toContain('src="cid:');
  rerender(renderPreview());
  expect(frame().getAttribute('srcdoc')).not.toContain('<img');
  expect(frame().getAttribute('srcdoc')).toContain('图标');
});
