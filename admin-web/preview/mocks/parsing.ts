import type { ExtractionProfiles } from './aiPrompts';
import type { Enqueue } from './operations';
import { createGolden } from './golden';
import { createParseTools } from './parseTools';
import { createParseRequests } from './parseRequests';
import { createParseProfiles } from './parseProfiles';
import { advance, pageOf, record, MockFailure, type DemoRequest } from './runtime';

export function createParsing(tenantId: string, enqueue: Enqueue, extractionProfiles: ExtractionProfiles) {
  const profiles = createParseProfiles();
  const tools = createParseTools(enqueue, extractionProfiles);
  const requests = createParseRequests(tenantId, profiles, enqueue);
  const golden = createGolden(tenantId, profiles, requests, enqueue);
  const subscriptions = Array.from({ length: 24 }, (_, index) => ({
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
  return (request: DemoRequest) => {
    const { path, method, params, body } = request;
    if (path.startsWith('/metadata-changes/FILE_PARSE_PROFILE/')) return profiles.handle(request);
    if (!path.startsWith('/file-parsing/')) return;
    const [, , resource, id] = path.split('/');
    if (resource === 'delivery-subscriptions') {
      if (method === 'GET') return pageOf(subscriptions, params);
      if (method === 'POST') {
        if (subscriptions.some((row) => row.code === body.code)) throw new MockFailure('订阅编码已存在');
        const item = {
          ...subscriptions[0],
          id: String(101 + subscriptions.length),
          allowLoopbackHttp: false,
          credentialId: null,
          versionNo: '1'
        };
        Object.assign(item, body, { bound: !!body.credentialId });
        subscriptions.unshift(item);
        return item;
      }
      if (method === 'PUT') {
        const item = record(subscriptions, (row) => row.id === id);
        return Object.assign(item, body, {
          versionNo: advance(item.versionNo, body.versionNo),
          bound: !!body.credentialId
        });
      }
    }
    if (
      (resource === 'debug' && path !== '/file-parsing/debug/demo-profile' && id !== 'requests') ||
      (resource === 'requests' && /\/(diagnostics|failed-diagnostics|timeline|content)\b/.test(path))
    )
      return golden(request);
    if (resource === 'requests' || path === '/file-parsing/debug/requests') return requests.handle(request);
    return tools(request) ?? profiles.handle(request);
  };
}
