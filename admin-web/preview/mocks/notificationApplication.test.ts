import { expect, it, vi } from 'vitest';
import { createNotificationApplication } from './notificationApplication';
import { createEmailRenderer } from './notificationEmail';

const draft = {
  channels: ['EMAIL'],
  templateCode: 'summary',
  templateName: '月报',
  bodyTemplate: '已完成',
  contentFormat: 'PLAIN_TEXT',
  configPayload: '{}'
};

it('publishes an App template to an already open tenant, preserves local precedence and isolates the same IDs in another App', async () => {
  const app = createNotificationApplication('10');
  const a = app.forTenant('101', vi.fn());
  const other = createNotificationApplication('20').forTenant('101', vi.fn());
  const local = await a.catalog.save(draft, '101');
  const first = await other.catalog.save(draft, '101');
  expect(first.id).toBe(local.id);
  const b = app.forTenant('102', vi.fn());
  const shared = await a.catalog.save({ ...draft, version: 3 }, null);
  b.catalog.changeStatus(shared, 'PUBLISHED');
  const current = () => a.catalog.requirePublished('101', 'EMAIL', 'summary');
  expect(current()).toBe(shared);
  a.catalog.changeStatus(local, 'PUBLISHED');
  expect(current()).toBe(local);
  expect(b.catalog.requirePublished('102', 'EMAIL', 'summary')).toBe(shared);
  expect(() => b.catalog.scoped('101')).toThrow();
  expect(() => other.catalog.requirePublished('101', 'EMAIL', 'summary')).toThrow();
  expect(() => other.catalog.changeStatus(shared, 'ARCHIVED')).toThrow();
  await expect(other.catalog.save(draft, '101', local)).rejects.toThrow();
  expect(other.catalog.scoped('101').find((row) => row.id === first.id)).toMatchObject({
    appId: '20',
    status: 'DRAFT'
  });
  a.catalog.changeStatus(local, 'ARCHIVED');
  expect(current()).toBe(shared);
  expect(a.metadata(null).ruleHistory).toBe(b.metadata(null).ruleHistory);
  expect(a.metadata(null).ruleHistory).not.toBe(other.metadata(null).ruleHistory);
  expect(a.metadata('101').ruleHistory).not.toBe(b.metadata('102').ruleHistory);
});

it('uses the original uploader only for shared static files and resolves context attachments in the receiving tenant', async () => {
  const app = createNotificationApplication('10');
  const file = { filename: 'summary.pdf', contentType: 'application/pdf', sizeBytes: '1000' };
  const lookup = vi.fn(() => file);
  const owner = app.forTenant('101', lookup);
  const peer = app.forTenant('102', () => undefined);
  const other = createNotificationApplication('20').forTenant('102', () => undefined);
  const payload = {
    ...draft,
    variablesSchema: JSON.stringify({
      attachment: { type: 'STRING' },
      type: { type: 'STRING' },
      id: { type: 'STRING' }
    }),
    configPayload: JSON.stringify({
      email: {
        attachments: [
          { source: 'STATIC_FILE', fileCode: 'summary' },
          {
            source: 'CONTEXT_FILE',
            variableName: 'attachment',
            required: false,
            binding: { bizRole: 'document', bizTypeField: 'type', bizIdField: 'id' }
          }
        ]
      }
    })
  };
  const shared = await owner.catalog.save(payload, null);
  const local = await peer.catalog.save(payload, '102');
  const item = await other.catalog.save(payload, null);
  const render = (target: typeof peer, template: typeof shared) =>
    createEmailRenderer(target.describe, () => undefined, target.sharedFile)(template, '正文', {
      attachment: 'summary',
      type: 'report',
      id: '3'
    });
  expect(render(peer, shared).attachments).toMatchObject([
    { filename: 'summary.pdf', resolutionStatus: 'RESOLVED' },
    { resolutionStatus: 'SKIPPED', errorCode: 'EMAIL_ATTACHMENT_FORBIDDEN' }
  ]);
  expect(() => render(peer, local)).toThrow();
  expect(() => render(other, item)).toThrow();
  expect(lookup).toHaveBeenCalledTimes(1);
  expect(lookup).toHaveBeenCalledWith('summary', {
    bizType: 'message_template',
    bizId: shared.id,
    bizRole: 'email_attachment'
  });
});
