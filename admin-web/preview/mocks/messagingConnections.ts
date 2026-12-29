import type {
  MessagingOwner,
  MessagingSettings
} from '../../../packages/platform-console/src/entities/messaging/types';
import type { CredentialApplication } from './credentials';
import { requireActiveCredential } from './credentialBindings';
import { messagingCodePattern } from '../../../packages/platform-console/src/entities/messaging/settings';
import { messagingText } from './messagingValues';
import { httpEndpoint } from './httpTarget';
import { MockFailure, type Fields } from './runtime';

type Settings = Omit<MessagingSettings, 'timeout'> & { timeoutSeconds: number };
type Revision = { id: string; owner: MessagingOwner; settings?: unknown };
type Slot = {
  kind: 'USERNAME_PASSWORD' | 'ROCKETMQ_ACL';
  target: string;
  field: 'credentialId' | 'managementCredentialId';
};

function normalize(input: Settings) {
  if (!Number.isInteger(input.timeoutSeconds) || input.timeoutSeconds < 1 || input.timeoutSeconds > 300)
    throw new MockFailure('请选择 1–300 的整数秒');
  if (input.brokerType === 'ROCKETMQ') {
    if (!messagingCodePattern.test(input.producerGroup ?? '')) throw new MockFailure('生产者组编码无效');
    if (input.tls) throw new MockFailure('RocketMQ 不支持连接级 TLS');
  }
  if (input.brokerType === 'KAFKA' && input.securityProtocol?.startsWith('SASL_') !== (input.authentication !== 'NONE'))
    throw new MockFailure('Kafka 安全协议和认证方式不匹配');
  const endpoints = [...new Set(input.endpoints)];
  if (!input.endpoints.length || input.endpoints.length > 32) throw new MockFailure('请填写 1 至 32 个连接地址');
  for (const endpoint of endpoints) {
    const invalid = () => new MockFailure('连接地址需要使用主机名和端口');
    if (endpoint.length > 512 || !/^(?:[a-z\d.-]+|\[[a-f\d:.]+\]):\d+$/i.test(endpoint)) throw invalid();
    let address: URL;
    try {
      address = new URL('tcp://' + endpoint);
    } catch {
      throw invalid();
    }
    if (!address.port || address.port === '0') throw invalid();
  }
  const settings = { ...input, endpoints, timeout: 'PT' + input.timeoutSeconds + 'S' };
  if (input.brokerType === 'RABBITMQ') settings.virtualHost = messagingText(input, 'virtualHost');
  if (input.brokerType === 'RABBITMQ' && input.managementEndpoint) {
    const url = httpEndpoint(input.managementEndpoint);
    if ((input.tls && url.protocol !== 'https:') || url.pathname !== '/' || input.managementEndpoint.includes('?'))
      throw new MockFailure('管理 API 仅支持服务地址');
    settings.managementEndpoint = url.origin;
  }
  return settings;
}

function slots(settings: Settings): Slot[] {
  const { brokerType, securityProtocol, authentication, virtualHost, tls, managementEndpoint } = settings;
  if (
    (brokerType === 'KAFKA' && authentication === 'NONE') ||
    (brokerType === 'ROCKETMQ' && settings.credentialKind === 'NONE')
  )
    return [];
  const hosts = [...new Set(settings.endpoints.map((address) => address.toLowerCase()))].sort();
  const selected: Slot[] = [
    {
      kind: brokerType === 'ROCKETMQ' ? 'ROCKETMQ_ACL' : 'USERNAME_PASSWORD',
      target: JSON.stringify([brokerType, hosts, securityProtocol, authentication, virtualHost, tls]),
      field: 'credentialId'
    }
  ];
  if (brokerType === 'RABBITMQ' && managementEndpoint)
    selected.push({ kind: 'USERNAME_PASSWORD', target: managementEndpoint, field: 'managementCredentialId' });
  return selected;
}

// Each immutable revision pins the selected material version privately. Only
// configuration status, never credentials or their IDs, is in the response.
export function createBrokerConnections(application: CredentialApplication) {
  function store({ owner }: Revision) {
    if (owner.scope === 'GLOBAL') return application.platform;
    if (owner.appId !== application.appId) throw new MockFailure('消息连接不属于当前应用');
    return application.app;
  }
  function key(revision: Revision, slot: Slot) {
    return 'BROKER:' + revision.id + ':' + slot.field;
  }
  function bound(revision: Revision, slot: Slot) {
    const { entries, pins } = store(revision);
    const pin = pins.find(key(revision, slot));
    if (!pin) throw new MockFailure('请重新选择认证凭据');
    const entry = requireActiveCredential(entries, pin.id, slot.kind);
    if (entry.currentVersion !== pin.currentVersion || entry.policyGeneration !== pin.policyGeneration)
      throw new MockFailure('凭据版本已变化，请重新选择凭据');
    return entry;
  }
  function configure(revision: Revision, previous: Revision | undefined, input: Fields, update: Fields) {
    const settings = normalize(input as Settings);
    const { entries, pins } = store(revision);
    // Resolve both RabbitMQ slots before pinning either one. A failed draft must not block rotation.
    const selected = slots(settings).map((slot) => {
      if (update.change === 'KEEP') {
        const prior = previous && slots(previous.settings as Settings).find((binding) => binding.field === slot.field);
        if (!previous || !prior || prior.target !== slot.target) throw new MockFailure('目标已变更，请重新选择凭据');
        return { slot, entry: bound(previous, prior) };
      }
      if (update.change !== 'BIND') throw new MockFailure('请选择认证凭据');
      return { slot, entry: requireActiveCredential(entries, update[slot.field], slot.kind) };
    });
    for (const { slot, entry } of selected) pins.bind(key(revision, slot), entry.id, slot.kind);
    return { settings, credentialConfigured: selected.length > 0 };
  }
  function check(revision: Revision) {
    for (const slot of slots(revision.settings as Settings)) bound(revision, slot);
  }
  function usable(revision: Revision) {
    try {
      check(revision);
      return true;
    } catch (error) {
      if (error instanceof MockFailure) return false;
      throw error;
    }
  }
  return { configure, check, usable };
}
