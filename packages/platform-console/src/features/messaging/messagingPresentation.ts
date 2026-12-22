import type { MessagingKind, MessagingResource } from '../../entities/messaging/types';

export const messagingPermissionResource: Record<MessagingKind, string> = {
  connections: 'connection',
  bindings: 'binding',
  subscriptions: 'subscription'
};

export const messagingStatusLabels: Record<MessagingResource['status'], string> = {
  ACTIVE: '启用', DISABLED: '停用', ARCHIVED: '归档'
};

export function sameMessagingResource(current: MessagingResource, next: MessagingResource) {
  return current.id === next.id && current.owner.scope === next.owner.scope && current.owner.appId === next.owner.appId;
}
