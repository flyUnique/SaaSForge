import type {
  FileParseDeliveryEvent,
  FileParseDeliverySubscription
} from '../../../packages/platform-console/src/shared/api/fileParseDeliveryApi';
import type { SigningRegistry } from './credentialSigning';
import { httpEndpoint, httpsOrigin } from './httpTarget';
import { nextRevision, pageOf, record, MockFailure, type DemoRequest } from './runtime';

const type = 'FILE_PARSE_DELIVERY_SUBSCRIPTION';
const purpose = 'FILE_PARSE_DELIVERY_HMAC';
const events: FileParseDeliveryEvent[] = ['CANDIDATE_READY', 'PARSING_FAILED', 'ADOPTED'];

function deliveryEndpoint(value: string) {
  const url = httpEndpoint(value);
  const fields = new URLSearchParams(url.search.slice(1).replace(/;/g, '&'));
  for (const name of fields.keys()) {
    const key = name.toLowerCase().replace(/[^a-z0-9]/g, '');
    if (/token|secret|signature|password|credential|authorization|apikey|^(sig|key|auth|code)$/.test(key))
      throw new MockFailure('投递地址不能包含凭据参数');
  }
  // The demo has no server-approved loopback destinations.
  if (url.protocol === 'http:') {
    if (['localhost', '127.0.0.1', '[::1]'].includes(url.hostname))
      throw new MockFailure('回环地址未批准', 403, 'FILE_PARSE_DELIVERY_LOOPBACK_UNAPPROVED');
    throw new MockFailure('投递地址需要 HTTPS');
  }
  return url;
}

export function createParseSubscriptions({ bindings, signing }: SigningRegistry) {
  const subscriptions: FileParseDeliverySubscription[] = Array.from({ length: 24 }, (_, index) => ({
    id: String(101 + index),
    code: 'file-events-' + (index + 1),
    endpoint: 'https://hooks.example.invalid/files/' + (index + 1),
    eventKinds: ['CANDIDATE_READY', 'PARSING_FAILED'],
    active: index % 2 === 0,
    bound: false,
    credentialId: null,
    allowLoopbackHttp: false,
    versionNo: '1'
  }));
  return ({ path, method, params, body }: DemoRequest) => {
    if (method === 'GET') return pageOf(subscriptions, params);
    if (method !== 'POST' && method !== 'PUT') return;
    const id = method === 'POST' ? String(101 + subscriptions.length) : path.split('/')[3];
    const current = method === 'PUT' ? record(subscriptions, (row) => row.id === id) : undefined;
    const code = current?.code ?? String(body.code);
    const url = deliveryEndpoint(String(body.endpoint));
    const selected = body.eventKinds;
    const eventKinds = events.filter((kind) => Array.isArray(selected) && selected.includes(kind));
    const active = body.active === true;
    const credentialId = body.credentialId ? String(body.credentialId) : null;
    if (!/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$/.test(code) || !eventKinds.length || (active && !credentialId))
      throw new MockFailure('订阅配置不完整');
    if (current ? current.versionNo !== body.versionNo : subscriptions.some((row) => row.code === code))
      throw new MockFailure('订阅编码已存在或配置已变更', 409, 'FILE_PARSE_DELIVERY_SUBSCRIPTION_CONFLICT');
    if (
      current &&
      current.active === active &&
      current.credentialId === credentialId &&
      current.endpoint === url.href &&
      current.eventKinds.join() === eventKinds.join()
    )
      return current;
    if (credentialId) signing.requireKey(credentialId, type);
    const next: FileParseDeliverySubscription = {
      id,
      code,
      endpoint: url.href,
      eventKinds,
      active,
      credentialId,
      bound: !!credentialId,
      allowLoopbackHttp: false,
      versionNo: current ? nextRevision(current.versionNo) : '0'
    };
    // The target policy includes the definition and version. A definition change replaces the binding.
    bindings.unbind(bindings.active(type, id, purpose)?.id);
    if (credentialId) bindings.bind({ credentialId, consumer: { type, id }, purpose, targetOrigin: httpsOrigin(url) });
    if (current) Object.assign(current, next);
    else subscriptions.push(next);
    return next;
  };
}
