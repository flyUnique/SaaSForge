import { imPage, type createImChannels } from './imChannels';
import type { createFilesDemo } from './files';
import { imConversation, type ConversationSample } from './imConversation';
import { demoAdminUserId, isDevelopmentTenant } from './tenants';
import { MockFailure, record, type DemoRequest } from './runtime';

export function createIm(
  tenantId: string,
  directory: ReturnType<typeof createImChannels>,
  files: ReturnType<typeof createFilesDemo>
) {
  let sequence = 600;
  const next = () => String(++sequence);
  const rooms: ReturnType<typeof imConversation>[] = [];
  function create(id: string, channelId: string, sample?: ConversationSample) {
    record(directory.channels, (c) => c.id === channelId && c.status === 'ACTIVE');
    const room = imConversation({ tenantId, id, channelId, next, directory, sample });
    rooms.push(room);
    return room.conversation;
  }
  const people = directory.users();
  if (people.some((user) => user.id === '1002') && people.some((user) => user.id === demoAdminUserId)) {
    create('61', '41', 'review');
    create('62', '42', 'handoff');
  }
  // Exercise real 20-item cursors without changing the first tenant's short list.
  if (isDevelopmentTenant(tenantId)) {
    for (let n = 63; n < 82; n++) create(String(n), '41', 'archive');
    create('82', '41', 'team');
  }
  const drafts = new Set<string>();
  function handle(request: DemoRequest) {
    if (!request.path.startsWith('/im/')) return;
    const control = directory.handle(request);
    if (control !== undefined) return control;
    const { method, body, path, params } = request;
    const [, , resource, id, action] = path.split('/');
    if (resource === 'attachment-drafts' && ['discard', 'reply-discard'].includes(action)) {
      if (drafts.delete(id)) files.discard('IM_ATTACHMENT_DRAFT', id, body.fileCode);
      return { draftId: id, fileCode: body.fileCode, state: 'DELETED', cleanupComplete: true };
    }
    if (resource === 'conversations' && !id) {
      if (method === 'GET')
        return imPage(
          rooms.filter((r) => r.isMember()).map((r) => r.conversation),
          params
        );
      const channelId = String(body.channelId);
      directory.requireNative(channelId);
      return create(next(), channelId);
    }
    if (!['conversations', 'messages', 'deliveries', 'actions'].includes(resource)) return;
    const room = record(rooms, (r) =>
      resource === 'conversations'
        ? r.conversation.id === id
        : resource === 'actions'
          ? r.cards.some((c) => c.actionId === id)
          : resource === 'messages'
            ? r.messages.some((m) => m.id === id)
            : r.deliveries.some((d) => d.id === id)
    );
    if (!room.isMember()) throw new MockFailure('你已不在该会话中', 403, 'IM_MEMBERSHIP_REQUIRED');
    if (resource === 'conversations' && ['attachment-drafts', 'reply-attachment-drafts'].includes(action)) {
      if (action === 'reply-attachment-drafts') room.requireHandler();
      else if (!directory.channels.some((c) => c.id === room.conversation.channelId && c.type === 'NATIVE'))
        throw new MockFailure('只有原生渠道支持上传消息附件', 400, 'IM_NATIVE_ORIGIN_REQUIRED');
      const draftId = next();
      drafts.add(draftId);
      return {
        id: draftId,
        conversationId: id,
        bizType: 'IM_ATTACHMENT_DRAFT',
        bizId: draftId,
        bizRole: 'IM_ATTACHMENT',
        visibility: 'INTERNAL',
        sensitivityLevel: 'INTERNAL',
        expiresAt: new Date(Date.now() + 86400000).toISOString()
      };
    }
    return room.handle(request);
  }
  function close() {
    rooms.forEach((room) => room.close());
  }
  return { handle, close };
}
