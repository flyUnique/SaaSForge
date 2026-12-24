import type { createAgents } from './agents';
import type { Directory } from './directory';
import { providerCatalog } from './imProviders';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';

export function imPage<T extends Fields>(items: T[], params: URLSearchParams, field = 'id') {
  const after = BigInt(params.get('after') || 0);
  return items.filter((item) => BigInt(String(item[field])) > after).slice(0, Number(params.get('limit') || 20));
}
const actor = '1001';
const now = () => new Date().toISOString();
const availability = {
  enabled: true,
  canSend: true,
  canRead: true,
  canManageChannels: true,
  canManageMembers: true,
  canHandle: true,
  canManageBindings: true,
  canDecide: true,
  canReadFeedback: true,
  canWriteFeedback: true,
  canReadDiagnostics: true
};
export function createImChannels(tenantId: string, agents: ReturnType<typeof createAgents>, directory: Directory) {
  const channels: Fields[] = [],
    bindings: Fields[] = [],
    providers: Fields[] = [];
  const sessions = new Map<string, Fields>();
  let seq = 40;
  const next = () => String(++seq);
  const users = () =>
    directory.users
      .filter((user) => user.status === 'ACTIVE')
      .map((u) => ({ id: u.userId, displayName: u.displayName }));
  function create(input: Fields) {
    const { type, definitionId, alias, destination, ingressCredentialId, outboundCredentialId } = input;
    record(agents.routes(), (r) => r.definitionId === definitionId && r.alias === alias);
    const row = {
      id: next(),
      publicKey: crypto.randomUUID(),
      tenantId,
      sourceAppId: '10',
      definitionId,
      alias,
      status: 'ACTIVE',
      type,
      destination: destination ?? null,
      receiverDedupe: input.receiverDedupe ?? true,
      ingressConfigured: !!ingressCredentialId,
      outboundConfigured: !!outboundCredentialId,
      ingressCredentialId: ingressCredentialId ?? null,
      outboundCredentialId: outboundCredentialId ?? null,
      createdBy: actor,
      updatedBy: actor,
      createdAt: now(),
      updatedAt: now(),
      version: '0'
    };
    channels.push(row);
    return row;
  }
  function link(channelId: string, subject: unknown, target?: unknown) {
    if (
      bindings.some((row) => row.channelId === channelId && row.externalSubject === subject && row.status !== 'REVOKED')
    )
      throw new MockFailure('外部身份已绑定或正在等待确认', 409);
    const row = {
      id: next(),
      channelId,
      externalSubject: subject,
      principalId: target ?? actor,
      status: target ? 'PENDING' : 'ACTIVE',
      boundAt: now(),
      activatedAt: target ? null : now(),
      revokedAt: null
    };
    bindings.push(row);
    return row;
  }
  const runtime = (item: Fields) =>
    item.status === 'DISABLED' ? 'DISABLED' : item.mode === 'WEBHOOK' ? 'WAITING_CALLBACK' : 'RUNNING';
  function connect(input: Fields) {
    if (providers.some((p) => p.provider === input.provider && p.accountId === input.accountId))
      throw new MockFailure('该平台账号已经接入', 409);
    const { definitionId, alias, mode, provider, accountId, settings, credentialIds, allowedGroups } = input;
    const base = create({ type: 'PROVIDER', definitionId, alias });
    const row = {
      ...base,
      mode,
      provider,
      accountId,
      settings,
      credentialIds,
      allowedGroups,
      lastEventAt: null,
      runtime: runtime(input)
    };
    providers.push(row);
    return row;
  }
  function enroll({ params, body, method }: DemoRequest, id: string, action: string) {
    if (!id) {
      if (method === 'GET') return sessions.get(params.get('provider')!) ?? null;
      const provider = String(body.provider);
      const session = {
        ...body,
        id: next(),
        phase: 'WAIT_SCAN',
        qrContent: 'saasforge-demo-' + provider,
        instruction: null,
        expiresAt: new Date(Date.now() + 300000).toISOString(),
        channel: null
      };
      sessions.set(provider, session);
      return session;
    }
    const current = record([...sessions.values()], (s) => s.id === id);
    const provider = String(current.provider);
    if (action === 'cancel' || Date.parse(String(current.expiresAt)) < Date.now()) {
      sessions.delete(provider);
      return { ...current, phase: action === 'cancel' ? 'CANCELLED' : 'EXPIRED', qrContent: null };
    }
    if (current.phase === 'WAIT_SCAN') {
      current.qrContent = null;
      current.phase = provider === 'wechat' ? 'WAIT_PIN' : 'WAIT_MESSAGE';
      current.instruction = '演示连接 ' + id;
    } else {
      if (current.phase === 'WAIT_PIN' && !body.pin) throw new MockFailure('请填写演示 PIN');
      const config = record(providerCatalog, (p) => p.id === provider);
      current.channel = connect({
        definitionId: current.definitionId,
        alias: current.alias,
        mode: config.enrollmentMode,
        provider,
        accountId: 'demo-' + id,
        allowedGroups: [],
        settings: {},
        credentialIds: null
      });
      current.phase = 'COMPLETE';
      sessions.delete(provider);
    }
    return current;
  }
  create({ type: 'NATIVE', definitionId: '1', alias: 'main' });
  const http = create({
    type: 'SIGNED_HTTP',
    definitionId: '2',
    alias: 'main',
    destination: 'https://im.example.invalid/events',
    ingressCredentialId: '506',
    outboundCredentialId: '513'
  });
  link(http.id, 'demo-member', actor);
  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, , resource, id, action, operation] = path.split('/');
    if (resource === 'availability') return availability;
    if (resource === 'routes') return imPage(agents.routes(), params, 'aliasId');
    if (resource === 'users' || resource === 'member-candidates') return imPage(users(), params);
    if (resource === 'providers') return providerCatalog;
    if (resource === 'provider-enrollments') return enroll(request, id, action);
    if (resource === 'bindings') {
      if (!id)
        return imPage(
          bindings.filter(
            (b) =>
              (!params.get('channelId') || b.channelId === params.get('channelId')) &&
              (params.get('own') !== 'true' || b.principalId === actor)
          ),
          params
        );
      const item = record(bindings, (b) => b.id === id && b.status !== 'REVOKED');
      if (action === 'activate') {
        if (item.status !== 'PENDING' || item.principalId !== actor)
          throw new MockFailure('只有本人可以激活待绑定身份');
        return Object.assign(item, { status: 'ACTIVE', activatedAt: now() });
      }
      if (action === 'revoke') {
        Object.assign(item, { status: 'REVOKED', revokedAt: now() });
        return null;
      }
      return;
    }
    if (resource === 'binding-channels')
      return imPage(
        channels
          .filter((c) => c.type === 'SIGNED_HTTP' && c.status === 'ACTIVE')
          .map((c) => ({ id: c.id, name: '签名 HTTP · ' + c.destination })),
        params
      );
    if (resource === 'provider-channels') {
      if (!id) return method === 'GET' ? imPage(providers, params) : connect(body);
      const provider = record(providers, (p) => p.id === id);
      const channel = record(channels, (c) => c.id === id);
      channel.version = advance(String(channel.version), body.version);
      const credentialIds = { ...(provider.credentialIds as Fields), ...(body.credentialIds as Fields) };
      return Object.assign(provider, { ...body, credentialIds, version: channel.version });
    }
    if (resource !== 'channels') return;
    if (id === 'native') {
      const routes = agents.routes();
      return imPage(
        channels.flatMap((c) => {
          const route = routes.find((r) => r.definitionId === c.definitionId && r.alias === c.alias);
          return c.type === 'NATIVE' && c.status === 'ACTIVE' && route
            ? [{ id: c.id, name: route.definitionName, definitionId: c.definitionId, alias: c.alias }]
            : [];
        }),
        params
      );
    }
    if (!id) return method === 'GET' ? imPage(channels, params) : create(body);
    const channel = record(channels, (c) => c.id === id);
    if (action === 'bindings') {
      if (method === 'GET')
        return imPage(
          bindings.filter((b) => b.channelId === id),
          params
        );
      return link(id, body.externalSubject, operation === 'self' ? undefined : body.targetId);
    }
    if (action === 'status' || action === 'credentials') {
      const version = advance(String(channel.version), body.version);
      Object.assign(channel, body, { version, updatedAt: now() });
      const provider = providers.find((p) => p.id === id);
      if (provider) {
        Object.assign(provider, { version, status: channel.status });
        provider.runtime = runtime(provider);
      }
      return channel;
    }
  }
  return { handle, users, channels };
}
