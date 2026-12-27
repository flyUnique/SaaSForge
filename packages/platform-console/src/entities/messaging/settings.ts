import { parseIsoDurationNanoseconds } from '../../shared/utils/isoDuration';
import type { MessagingResource } from './types';

export const messagingCodePattern = /^[a-z0-9][a-z0-9._-]{1,127}$/;

const textLimits = {
  name: 160, virtualHost: 255, topic: 249, tag: 128, exchange: 255, routingKey: 255, bindingKey: 255
};

export type MessagingTextField = keyof typeof textLimits;

export function messagingTextError(field: MessagingTextField, value: string, label: string = field) {
  if (!value.trim()) return `请填写${label}`;
  if (value.length > textLimits[field]) return `${label} 最多 ${textLimits[field]} 个字符`;
  if (/\p{Cc}/u.test(value)) return `${label} 不能包含控制字符`;
}

/** A new draft has no subscription id yet. Its final prefix is checked again on save. */
export function consumerIdentity(value: string, subscription?: Pick<MessagingResource, 'id' | 'owner'>) {
  const name = value.trim();
  if (!name || value.length > 128 || /\p{Cc}/u.test(value)) throw new Error('消费组或队列名须为 1 至 128 个可显示字符');
  let physical = name;
  if (subscription?.owner.scope === 'APP') {
    if (!subscription.owner.appId || !subscription.id) throw new Error('应用或订阅标识缺失');
    physical = `app-${subscription.owner.appId}-sub-${subscription.id}-${name}`;
  }
  if (new TextEncoder().encode(physical).length > 240) throw new Error('物理名称不能超过 240 字节');
  return physical;
}

/** Keep the precision of the server duration when reading a previous revision. */
export function messagingTimeoutSeconds(value: string): number {
  const nanos = parseIsoDurationNanoseconds(value);
  if (nanos === undefined || nanos < 1_000_000n || nanos > 300_000_000_000n) throw new Error('Invalid messaging timeout');
  return Number(nanos) / 1_000_000_000;
}
