import type { createFilesDemo } from './files';
import type { createPrompts } from './aiPrompts';
import type { Enqueue } from './operations';
import { createGolden } from './golden';
import { createParseTools } from './parseTools';
import { createParseRequests } from './parseRequests';
import type { createParseProfiles } from './parseProfiles';
import { createParseSubscriptions } from './parseSubscriptions';
import type { SigningRegistry } from './credentialSigning';
import type { DemoRequest } from './runtime';

export function createParsing(
  tenantId: string,
  profiles: ReturnType<typeof createParseProfiles>,
  enqueue: Enqueue,
  ai: Pick<ReturnType<typeof createPrompts>, 'extractionProfiles' | 'debugTemplate'>,
  credentials: SigningRegistry,
  files: ReturnType<typeof createFilesDemo>
) {
  const tools = createParseTools(enqueue, ai.extractionProfiles);
  const requests = createParseRequests(tenantId, profiles, enqueue, files);
  const golden = createGolden(tenantId, profiles, requests, enqueue, ai.debugTemplate);
  const subscriptions = createParseSubscriptions(credentials);
  return (request: DemoRequest) => {
    const { path } = request;
    if (path.startsWith('/metadata-changes/FILE_PARSE_PROFILE/')) return profiles.handle(request);
    if (!path.startsWith('/file-parsing/')) return;
    const [, , resource, id] = path.split('/');
    if (resource === 'delivery-subscriptions') return subscriptions(request);
    if (
      (resource === 'debug' && path !== '/file-parsing/debug/demo-profile' && id !== 'requests') ||
      (resource === 'requests' && /\/(diagnostics|failed-diagnostics|timeline|content)\b/.test(path))
    )
      return golden(request);
    if (resource === 'requests' || path === '/file-parsing/debug/requests') return requests.handle(request);
    return tools(request) ?? profiles.handle(request);
  };
}
