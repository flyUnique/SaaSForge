import {
  messagingTextError,
  type MessagingTextField
} from '../../../packages/platform-console/src/entities/messaging/settings';
import { MockFailure, objectValue, type Fields } from './runtime';

export function messagingText(data: Fields, field: MessagingTextField) {
  const value = data[field];
  if (typeof value !== 'string') throw new MockFailure('请填写' + field);
  const error = messagingTextError(field, value);
  if (error) throw new MockFailure(error);
  return value.trim();
}

export function messagingDestination(broker: unknown, value: unknown) {
  const data = objectValue(value, '投递设置');
  const { delayLevel } = data;
  if (broker === 'RABBITMQ' && data.topic == null && data.tag == null && delayLevel == null)
    return { exchange: messagingText(data, 'exchange'), routingKey: messagingText(data, 'routingKey') };
  if (data.exchange == null && data.routingKey == null) {
    const topic = messagingText(data, 'topic');
    if (broker === 'KAFKA' && data.tag == null && delayLevel == null) return { topic };
    if (broker === 'ROCKETMQ') {
      if (
        delayLevel != null &&
        (typeof delayLevel !== 'number' || !Number.isInteger(delayLevel) || delayLevel < 0 || delayLevel > 18)
      )
        throw new MockFailure('延迟级别必须是 0–18 的整数');
      return { topic, tag: messagingText(data, 'tag'), delayLevel: delayLevel ?? undefined };
    }
  }
  throw new MockFailure('投递设置与连接类型不匹配');
}
