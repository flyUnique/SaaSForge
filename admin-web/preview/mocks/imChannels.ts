import {
  providerConfigurationIssue,
  validEnrollmentPin
} from '../../../packages/platform-console/src/features/im-console/providerConfiguration';
import type { createAgents } from './agents';
import type { createCredentialsDemo } from './credentials';
import type { SigningRegistry } from './credentialSigning';
import { httpEndpoint, httpsOrigin } from './httpTarget';
import type { Directory } from './directory';
import { providerCatalog } from './imProviders';
import { advance, contentDigest, MockFailure, record, rowsAfterId, type DemoRequest, type Fields } from './runtime';
import { demoAdminUserId as actor, isDevelopmentTenant } from './tenants';

export function imPage<T extends Fields>(items: T[], params: URLSearchParams, field = 'id') {
  return rowsAfterId(items, field, params.get('after')).slice(0, Number(params.get('limit') || 20));
}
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
export function createImChannels(
  scope: Readonly<{ tenantId: string; sourceAppId: string }>,
  upstreams: Set<string>,
  agents: Pick<ReturnType<typeof createAgents>, 'routes'>,
  directory: Directory,
  credentials: SigningRegistry & Pick<ReturnType<typeof createCredentialsDemo>, 'requireTenant' | 'enrollProviderKey'>
) {
  const channels: Fields[] = [],
    bindings: Fields[] = [],
    providers: Fields[] = [];
  const sessions = new Map<string, Fields>();
  const usedProofs = new Set<string>();
  let seq = 40;
  const next = () => String(++seq);
  const users = () =>
    directory.users
      .filter((user) => user.status === 'ACTIVE')
      .map((u) => ({ id: u.userId, displayName: u.displayName }));
  function signedCredentials(channel: Fields, selection: Fields, activate = false) {
    const type = 'IM_SIGNED_HTTP_CHANNEL';
    const id = String(channel.id);
    const targetOrigin = httpsOrigin(httpEndpoint(String(channel.destination)));
    const slots = [
      ['IM_INGRESS', String(selection.ingressCredentialId)],
      ['IM_OUTBOUND', String(selection.outboundCredentialId)]
    ] as const;
    // Validate both selections before changing either binding.
    for (const [purpose, credentialId] of slots) {
      credentials.signing.requireKey(credentialId, type);
      if (activate && credentials.bindings.active(type, id, purpose)?.credentialId !== credentialId)
        throw new MockFailure('渠道需要有效的签名凭据');
    }
    if (activate) return;
    for (const [purpose, credentialId] of slots) {
      const previous = credentials.bindings.active(type, id, purpose);
      if (previous?.credentialId === credentialId) continue;
      if (previous) credentials.bindings.unbind(previous.id);
      credentials.bindings.bind({ credentialId, consumer: { type, id }, purpose, targetOrigin });
    }
  }
  function create(input: Fields) {
    record(agents.routes(), (r) => r.definitionId === input.definitionId && r.alias === input.alias);
    return addChannel(input);
  }
  function addChannel(input: Fields) {
    const { type, definitionId, alias, destination, ingressCredentialId, outboundCredentialId } = input;
    const row = {
      id: next(),
      publicKey: crypto.randomUUID(),
      ...scope,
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
    if (type === 'SIGNED_HTTP') signedCredentials(row, row);
    channels.push(row);
    return row;
  }
  async function bindSelf(channel: Fields, body: Fields) {
    if (channel.type !== 'SIGNED_HTTP' || channel.status !== 'ACTIVE')
      throw new MockFailure('请选择已启用的签名渠道', 400, 'IM_BINDING_DENIED');
    if (typeof body.proof !== 'string' || !body.proof.trim())
      throw new MockFailure('请填写绑定证明', 400, 'IM_BINDING_PROOF_INVALID');
    // Demo proof labels are local to the tenant and channel. Never retain their plaintext.
    const digest = await contentDigest([channel.id, body.proof]);
    if (usedProofs.has(digest)) throw new MockFailure('绑定证明已使用，请更换后重试', 409, 'IM_BINDING_PROOF_REPLAYED');
    const row = link(String(channel.id), body.externalSubject);
    usedProofs.add(digest);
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
    item.status === 'DISABLED' ? 'DISABLED' : item.mode === 'WEBHOOK' ? 'WAITING_CALLBACK' : 'WAITING_CONNECTION';
  function validateProvider(provider: string, mode: unknown, input: Fields) {
    const catalog = record(providerCatalog, (item) => item.id === provider);
    const { fields } = record(catalog.modes, (item) => item.mode === mode);
    const issue = providerConfigurationIssue(
      provider,
      input.settings as Record<string, string>,
      input.allowedGroups as string[],
      fields
    );
    if (issue) throw new MockFailure(issue.message);
    for (const id of Object.values((input.credentialIds ?? {}) as Fields))
      credentials.requireTenant(String(id), 'API_KEY');
  }
  // ImProviderStore reserves the receiving account across tenants and apps even while disabled.
  function upstream(provider: Fields) {
    if (provider.mode === 'WEBHOOK') return;
    const account = provider.provider === 'slack' ? (provider.settings as Fields).appId : provider.accountId;
    return JSON.stringify([provider.provider, account]);
  }
  function checkUpstream(input: Fields, previous?: string) {
    const key = upstream(input);
    if (key && key !== previous && upstreams.has(key))
      throw new MockFailure('该平台账号已经接入', 409, 'IM_PROVIDER_ACCOUNT_IN_USE');
    return key;
  }
  function connect(input: Fields, enrollmentKey?: string) {
    if (providers.some((p) => p.provider === input.provider && p.accountId === input.accountId))
      throw new MockFailure('该平台账号已经接入', 409, 'IM_PROVIDER_ACCOUNT_IN_USE');
    const { definitionId, alias, mode, provider } = input;
    validateProvider(String(provider), mode, input);
    const key = checkUpstream(input);
    const base = create({ type: 'PROVIDER', definitionId, alias });
    const row = addProvider(base, input, enrollmentKey);
    if (key) upstreams.add(key);
    return row;
  }
  function addProvider(base: Fields, input: Fields, enrollmentKey?: string) {
    const { mode, provider, accountId, settings, credentialIds, allowedGroups } = input;
    const row = {
      ...base,
      mode,
      provider,
      accountId,
      settings,
      credentialIds: enrollmentKey
        ? { [enrollmentKey]: credentials.enrollProviderKey(String(provider), enrollmentKey) }
        : credentialIds,
      allowedGroups,
      lastEventAt: null,
      runtime: runtime(input)
    };
    providers.push(row);
    return row;
  }
  function enroll({ params, body, method }: DemoRequest, id: string, action: string) {
    if (!id) {
      const provider = String(method === 'GET' ? params.get('provider') : body.provider);
      const pending = sessions.get(provider);
      if (pending && Date.parse(String(pending.expiresAt)) > Date.now()) {
        if (method !== 'GET' && (pending.definitionId !== body.definitionId || pending.alias !== body.alias))
          throw new MockFailure('已有待确认的接入请求，请先完成或取消', 409);
        return pending;
      }
      if (method === 'GET') return null;
      record(providerCatalog, (p) => p.id === provider && !!p.enrollmentMode);
      record(agents.routes(), (r) => r.definitionId === body.definitionId && r.alias === body.alias);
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
    if (action === 'cancel' || Date.parse(String(current.expiresAt)) <= Date.now()) {
      sessions.delete(provider);
      return { ...current, phase: action === 'cancel' ? 'CANCELLED' : 'EXPIRED', qrContent: null };
    }
    if (current.phase === 'WAIT_SCAN' && !['wecom', 'qqbot'].includes(provider)) {
      current.qrContent = null;
      current.phase = provider === 'wechat' ? 'WAIT_PIN' : 'WAIT_MESSAGE';
      current.instruction = provider === 'wechat' ? null : '演示连接 ' + id;
      return current;
    }
    if (current.phase === 'WAIT_PIN' && !validEnrollmentPin(body.pin)) throw new MockFailure('请输入 4 至 12 位数字');
    const config = record(providerCatalog, (p) => p.id === provider);
    const accountId = ['demo', scope.sourceAppId, scope.tenantId, id].join('-');
    const settings: Fields = {};
    if (provider === 'wechat')
      Object.assign(settings, { owner_id: accountId, api_origin: 'https://ilinkai.weixin.qq.com' });
    if (provider === 'dingtalk') Object.assign(settings, { corp_id: 'demo-corp-' + id, robot_code: accountId });
    if (provider === 'feishu' || provider === 'lark') settings.tenant_key = 'demo-tenant-' + id;
    const channel = connect(
      {
        definitionId: current.definitionId,
        alias: current.alias,
        mode: config.enrollmentMode,
        provider,
        accountId,
        allowedGroups: [],
        settings
      },
      provider === 'wechat' ? 'bot_token' : 'app_secret'
    );
    sessions.delete(provider);
    return { ...current, channel, phase: 'COMPLETE', instruction: null, qrContent: null };
  }
  // 既有渠道早于首次切换租户创建。共享别名停用后保留记录，新建和会话入口仍校验当前路由。
  addChannel({ type: 'NATIVE', definitionId: '1', alias: 'main' });
  const http = addChannel({
    type: 'SIGNED_HTTP',
    definitionId: '2',
    alias: 'main',
    destination: 'https://im.example.invalid/events',
    ingressCredentialId: '506',
    outboundCredentialId: '513'
  });
  link(http.id, 'demo-member', actor);
  if (isDevelopmentTenant(scope.tenantId)) {
    for (let index = 2; index <= 22; index++) link(http.id, 'review-member-' + index, actor);
    for (let index = 1; index <= 22; index++) {
      const base = addChannel({ type: 'PROVIDER', definitionId: '1', alias: 'main' });
      addProvider(base, {
        provider: 'qqbot',
        mode: 'WEBHOOK',
        accountId: String(61000000 + index),
        settings: {},
        credentialIds: { app_secret: '511' },
        allowedGroups: []
      });
    }
  }
  function nativeChannels() {
    const routes = agents.routes();
    return channels.flatMap((c) => {
      const route = routes.find((r) => r.definitionId === c.definitionId && r.alias === c.alias);
      return c.type === 'NATIVE' && c.status === 'ACTIVE' && route
        ? [{ id: c.id, name: route.definitionName, definitionId: c.definitionId, alias: c.alias }]
        : [];
    });
  }
  function requireNative(channelId: string) {
    if (!nativeChannels().some((c) => c.id === channelId))
      throw new MockFailure('当前渠道无法接收原生消息，请使用已启用的原生渠道', 400, 'IM_NATIVE_ORIGIN_REQUIRED');
  }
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
      const selected = body.credentialIds as Fields;
      if (
        provider.provider === 'mattermost' &&
        (provider.settings as Fields).serverUrl !== (body.settings as Fields).serverUrl &&
        (!selected.botToken || !selected.webhookToken)
      ) {
        throw new MockFailure('服务地址已变更，请为新地址重新选择机器人令牌和 Webhook 校验令牌');
      }
      validateProvider(String(provider.provider), provider.mode, body);
      const version = advance(String(channel.version), body.version);
      const previous = upstream(provider);
      const key = checkUpstream({ ...provider, settings: body.settings }, previous);
      const credentialIds = { ...(provider.credentialIds as Fields), ...selected };
      if (previous) upstreams.delete(previous);
      if (key) upstreams.add(key);
      channel.version = version;
      return Object.assign(provider, {
        settings: body.settings,
        allowedGroups: body.allowedGroups,
        credentialIds,
        version
      });
    }
    if (resource !== 'channels') return;
    if (id === 'native') return imPage(nativeChannels(), params);
    if (!id) return method === 'GET' ? imPage(channels, params) : create(body);
    const channel = record(channels, (c) => c.id === id);
    if (action === 'bindings') {
      if (method === 'GET')
        return imPage(
          bindings.filter((b) => b.channelId === id),
          params
        );
      return operation === 'self' ? bindSelf(channel, body) : link(id, body.externalSubject, body.targetId);
    }
    if (action === 'status' || action === 'credentials') {
      const version = advance(String(channel.version), body.version);
      if (action === 'credentials') {
        if (channel.type !== 'SIGNED_HTTP') throw new MockFailure('渠道不支持签名配置');
        signedCredentials(channel, body);
      } else if (channel.type === 'SIGNED_HTTP' && body.status === 'ACTIVE') signedCredentials(channel, channel, true);
      Object.assign(channel, body, { version, updatedAt: now() });
      const provider = providers.find((p) => p.id === id);
      if (provider) {
        Object.assign(provider, { version, status: channel.status });
        provider.runtime = runtime(provider);
      }
      return channel;
    }
  }
  return { handle, users, channels, requireNative, scope };
}
