import { imPage, type createImChannels } from './imChannels';
import type { createFilesDemo } from './files';
import { imConversation } from './imConversation';
import { record, type DemoRequest } from './runtime';

export function createIm(
  tenantId: string,
  directory: ReturnType<typeof createImChannels>,
  files: ReturnType<typeof createFilesDemo>
) {
  let sequence = 600;
  const next = () => String(++sequence);
  const rooms: ReturnType<typeof imConversation>[] = [];
  function create(id: string, channelId: string) {
    record(directory.channels, (c) => c.id === channelId && c.status === 'ACTIVE');
    const room = imConversation({ tenantId, id, channelId, next, directory });
    rooms.push(room);
    return room.conversation;
  }
  create('61', '41');
  create('62', '42');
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
    if (resource === 'conversations' && !id)
      return method === 'GET'
        ? imPage(
            rooms.map((r) => r.conversation),
            params
          )
        : create(next(), String(body.channelId));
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
    if (resource === 'conversations' && ['attachment-drafts', 'reply-attachment-drafts'].includes(action)) {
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
        expiresAt: new Date(Date.now() + 3600000).toISOString()
      };
    }
    return room.handle(request);
  }
  function close() {
    rooms.forEach((room) => room.close());
  }
  return { handle, close };
}
