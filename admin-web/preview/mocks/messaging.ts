import {
  advance,
  keywordMatches,
  matchesFields,
  MockFailure,
  pageOf,
  record,
  type DemoRequest,
  type Fields
} from './runtime';
import type {
  MessagingKind,
  MessagingOwner,
  MessagingResource
} from '../../../packages/platform-console/src/entities/messaging/types';
import {
  consumerIdentity,
  messagingCodePattern
} from '../../../packages/platform-console/src/entities/messaging/settings';
import { messagingDestination, messagingText } from './messagingValues';
import { createBrokerConnections } from './messagingConnections';
import type { CredentialApplication } from './credentials';

const now = () => new Date().toISOString();
const catalog = {
  brokers: [
    {
      brokerType: 'KAFKA',
      capabilities: {
        authenticationModes: ['NONE', 'PLAIN', 'SCRAM-SHA-256', 'SCRAM-SHA-512'],
        credentialKinds: ['NONE', 'USERNAME_PASSWORD'],
        tlsSupported: true,
        tlsPolicy: 'JVM_DEFAULT_TRUST_WITH_HOSTNAME_VERIFICATION'
      }
    },
    {
      brokerType: 'RABBITMQ',
      capabilities: {
        authenticationModes: ['USERNAME_PASSWORD'],
        credentialKinds: ['USERNAME_PASSWORD'],
        tlsSupported: true,
        tlsPolicy: 'JVM_DEFAULT_TRUST_WITH_HOSTNAME_VERIFICATION'
      }
    },
    {
      brokerType: 'ROCKETMQ',
      capabilities: {
        authenticationModes: ['NONE', 'ACL'],
        credentialKinds: ['NONE', 'ACCESS_KEY'],
        tlsSupported: false,
        tlsPolicy: 'UNSUPPORTED_PER_CONNECTION'
      }
    }
  ],
  channels: [
    { code: 'async-job', reliableRequired: true },
    { code: 'audit', reliableRequired: false }
  ],
  consumers: [
    { consumerCode: 'job-worker', channelCode: 'async-job' },
    { consumerCode: 'audit-writer', channelCode: 'audit' }
  ]
};
type Reference = { owner: MessagingOwner; revisionId: string };
type Revision = Fields & {
  id: string;
  owner: MessagingOwner;
  revisionNo: string;
  connectionId?: string;
  connection?: Reference;
  binding?: Reference;
};
type Entry = MessagingResource & { kind: MessagingKind; revisions: Revision[]; actions: Fields[]; draining: boolean };

export function createMessagingCatalog() {
  let sequence = 5100;
  const next = () => String(++sequence);
  const resources: Entry[] = [];
  const apps = new Map<string, ReturnType<typeof createMessaging>>();
  function forApp(application: CredentialApplication) {
    let messaging = apps.get(application.appId);
    if (!messaging) {
      messaging = createMessaging(application, resources, next);
      apps.set(application.appId, messaging);
    }
    return messaging;
  }
  return { forApp };
}

export function createMessaging(application: CredentialApplication, resources: Entry[], next: () => string) {
  const { appId } = application;
  const connections = createBrokerConnections(application);
  const visible = (row: Entry) => row.owner.scope === 'GLOBAL' || row.owner.appId === appId;
  const active = (item: Entry) => item.revisions.find((rev) => rev.id === item.activeRevisionId);
  function log(item: Entry, action: string, revisionId: string | null | undefined = item.activeRevisionId) {
    item.actions.unshift({ id: next(), action, afterRevisionId: revisionId, actorId: '1001', occurredAt: now() });
  }
  // A pinned revision stays usable after a newer one has gone live. Drafts can
  // be saved against other drafts, but activation checks the full chain.
  function resolveRevision(kind: 'connections' | 'bindings', scope: unknown, id: unknown, activating: boolean) {
    const root = record(
      resources,
      (row) => visible(row) && row.kind === kind && row.owner.scope === scope && row.revisions.some((r) => r.id === id)
    );
    const revision = record(root.revisions, (r) => r.id === id);
    const wasActive = root.actions.some((a) => a.action === 'ACTIVATE' && a.afterRevisionId === id);
    if (root.status === 'ARCHIVED' || (activating && (root.status !== 'ACTIVE' || !wasActive)))
      throw new MockFailure('请先启用引用的资源和修订', 409);
    if (revision.connection) {
      const connection = resolveRevision(
        'connections',
        revision.connection.owner.scope,
        revision.connection.revisionId,
        activating
      );
      if (revision.brokerType === 'RABBITMQ' && !(connection.revision.settings as Fields).managementEndpoint)
        throw new MockFailure('RabbitMQ 消费订阅需要管理 API 地址和只读凭据');
    }
    return { root, revision };
  }
  // The App shares configuration across tenants, but task IDs belong to the tenant.
  // Completed jobs keep their original binding revision even after a new default is selected.
  const taskTargets = new Map<string, Revision>();
  function retainedTaskTargets(item: Entry) {
    const targets = Array.from(taskTargets.values());
    if (item.kind === 'connections') return targets.filter((target) => target.connectionId === item.id).length;
    if (item.kind === 'bindings') return targets.filter((target) => target.bindingId === item.id).length;
    return 0;
  }
  function references(item: Entry, kind: 'bindings' | 'subscriptions') {
    return resources.filter((row) => {
      if (row.kind !== kind || row.status !== 'ACTIVE') return false;
      const revision = active(row);
      return item.kind === 'connections'
        ? revision?.connectionId === item.id
        : item.kind === 'bindings' && item.revisions.some((rev) => rev.id === revision?.binding?.revisionId);
    }).length;
  }
  function revise(item: Entry, body: Fields) {
    const name = messagingText(body, 'name');
    const revisionNo = String(Number(item.latestRevisionNo) + 1);
    const rev: Revision = { id: next(), owner: item.owner, changedBy: '1001', createdAt: now(), revisionNo };
    const { settings, credentials } = body as { settings: Fields; credentials: Fields };
    if (item.kind === 'connections') {
      const prepared = connections.configure(rev, item.revisions[0], settings, credentials);
      Object.assign(rev, { connectionId: item.id, ...prepared });
      item.brokerType = prepared.settings.brokerType;
    } else {
      const binding = item.kind === 'bindings';
      const parentKind = binding ? 'connections' : 'bindings';
      const scope = binding ? body.connectionScope : body.bindingScope;
      const targetId = binding ? body.connectionRevisionId : body.bindingRevisionId;
      if (!binding && scope !== item.owner.scope) throw new MockFailure('消费订阅和发送目标必须使用相同范围');
      if (item.owner.scope === 'GLOBAL' && scope !== 'GLOBAL') throw new MockFailure('全局发送目标只能引用全局连接');
      const { root: parent, revision: target } = resolveRevision(parentKind, scope, targetId, false);
      const reference = { owner: parent.owner, revisionId: target.id };
      if (binding) {
        const channel = catalog.channels.find((row) => row.code === item.channelCode);
        if (
          !channel ||
          (body.publishMode !== 'RELIABLE_OUTBOX' && (channel.reliableRequired || body.publishMode !== 'DIRECT'))
        )
          throw new MockFailure('投递模式不符合通道要求');
        const brokerType = (target.settings as Fields).brokerType;
        Object.assign(rev, {
          bindingId: item.id,
          connectionId: parent.id,
          brokerType,
          connection: reference,
          destination: messagingDestination(brokerType, body.destination),
          publishMode: body.publishMode
        });
      } else {
        if (
          !catalog.consumers.some(
            (row) => row.consumerCode === settings.consumerCode && row.channelCode === parent.channelCode
          )
        )
          throw new MockFailure('所选处理器不支持此发送目标的逻辑通道');
        if (
          target.publishMode === 'RELIABLE_OUTBOX' &&
          target.brokerType !== 'RABBITMQ' &&
          settings.initialPosition !== 'EARLIEST'
        )
          throw new MockFailure('可靠投递需要从 EARLIEST 开始消费');
        if (body.workerGroup !== undefined && !messagingCodePattern.test(String(body.workerGroup)))
          throw new MockFailure('执行节点组编码无效');
        const concurrency = Number(settings.concurrency);
        if (!Number.isInteger(concurrency) || concurrency < 1 || concurrency > 64)
          throw new MockFailure('并发数须为 1 至 64 的整数');
        const rabbit = target.brokerType === 'RABBITMQ';
        if (rabbit) settings.bindingKey = messagingText(settings, 'bindingKey');
        const identity = rabbit ? settings.queueName : settings.groupName;
        if (typeof identity !== 'string') throw new MockFailure('请填写消费组或队列名');
        let physical: string;
        try {
          physical = consumerIdentity(identity, item);
        } catch (error) {
          throw new MockFailure(error instanceof Error ? error.message : '消费组或队列名称无效');
        }
        settings[rabbit ? 'queueName' : 'groupName'] = identity.trim();
        const previous = item.revisions[0];
        if (previous?.binding) {
          const prior = resolveRevision('bindings', previous.binding.owner.scope, previous.binding.revisionId, false);
          const old = previous.settings as Fields;
          if (
            old.consumerCode !== settings.consumerCode ||
            old.groupName !== settings.groupName ||
            old.queueName !== settings.queueName ||
            prior.revision.connectionId !== target.connectionId ||
            JSON.stringify(prior.revision.destination) !== JSON.stringify(target.destination)
          )
            throw new MockFailure('变更消费组、队列或目标时请新建订阅');
        }
        Object.assign(rev, {
          subscriptionId: item.id,
          binding: reference,
          connectionId: target.connectionId,
          workerGroup: body.workerGroup ?? previous?.workerGroup ?? item.workerGroup ?? 'default',
          settings,
          physicalGroup: rabbit ? undefined : physical,
          physicalQueue: rabbit ? physical : undefined
        });
      }
    }
    item.name = name;
    item.latestRevisionNo = revisionNo;
    item.revisions.unshift(rev);
    log(item, revisionNo === '1' ? 'CREATE' : 'SAVE_REVISION', rev.id);
  }
  function create(kind: MessagingKind, owner: MessagingOwner, body: Fields, enabled = false) {
    if (
      resources.some(
        (item) => visible(item) && item.kind === kind && item.owner.scope === owner.scope && item.code === body.code
      )
    )
      throw new MockFailure('此范围已存在相同配置编码');
    const item: Entry = {
      id: next(),
      owner,
      kind,
      name: String(body.name),
      code: String(body.code),
      status: enabled ? 'ACTIVE' : 'DISABLED',
      versionNo: '1',
      latestRevisionNo: '0',
      revisions: [],
      actions: [],
      draining: false
    };
    if (kind === 'bindings') Object.assign(item, { channelCode: body.channelCode, defaultTarget: enabled });
    if (kind === 'subscriptions') item.workerGroup = String(body.workerGroup ?? 'default');
    revise(item, body);
    if (enabled) {
      item.activeRevisionId = item.revisions[0].id;
      log(item, 'ACTIVATE');
    }
    resources.unshift(item);
    return item;
  }
  function view(item: Entry) {
    const {
      id,
      owner,
      code,
      name,
      status,
      versionNo,
      latestRevisionNo,
      activeRevisionId,
      brokerType,
      channelCode,
      defaultTarget,
      workerGroup
    } = item;
    return {
      id,
      owner,
      code,
      name,
      status,
      versionNo,
      latestRevisionNo,
      activeRevisionId,
      brokerType,
      channelCode,
      defaultTarget,
      workerGroup
    };
  }
  for (const scope of ['APP', 'GLOBAL'] as const) {
    const owner: MessagingOwner = scope === 'APP' ? { scope, appId } : { scope };
    if (scope === 'GLOBAL' && resources.some((item) => item.owner.scope === 'GLOBAL')) continue;
    const prefix = scope === 'APP' ? '应用' : '全局';
    const connection = create(
      'connections',
      owner,
      {
        code: 'events',
        name: prefix + '事件集群',
        credentials: { change: 'CLEAR' },
        settings: {
          brokerType: 'KAFKA',
          endpoints: ['events.example.invalid:9092'],
          timeoutSeconds: 10,
          securityProtocol: 'PLAINTEXT',
          authentication: 'NONE'
        }
      },
      true
    );
    // The first audit target and its active revision both sit on page two.
    if (scope === 'GLOBAL') {
      for (let number = 1; number <= 20; number++) {
        const suffix = String(number).padStart(2, '0');
        const draft = {
          code: 'audit-' + suffix,
          name: '全局审计投递 ' + suffix,
          connectionScope: scope,
          connectionRevisionId: connection.activeRevisionId,
          channelCode: 'audit',
          publishMode: 'DIRECT',
          destination: { topic: 'audit-' + suffix }
        };
        const audit = create('bindings', owner, draft, true);
        audit.defaultTarget = false;
        if (number === 1) {
          for (let revision = 2; revision <= 21; revision++) {
            revise(audit, { ...draft, destination: { topic: draft.destination.topic + '-v' + revision } });
            audit.versionNo = String(revision);
          }
        }
      }
    }
    const binding = create(
      'bindings',
      owner,
      {
        code: 'job-target',
        name: prefix + '任务投递',
        connectionScope: scope,
        connectionRevisionId: connection.activeRevisionId,
        channelCode: 'async-job',
        publishMode: 'RELIABLE_OUTBOX',
        destination: { topic: 'jobs' }
      },
      true
    );
    create(
      'subscriptions',
      owner,
      {
        code: 'job-consumer',
        name: prefix + '任务订阅',
        bindingScope: scope,
        bindingRevisionId: binding.activeRevisionId,
        workerGroup: 'default',
        settings: { consumerCode: 'job-worker', groupName: 'workers', initialPosition: 'EARLIEST', concurrency: 2 }
      },
      true
    );
  }

  const handle = ({ path, method, params, body }: DemoRequest) => {
    const [, area, kind, id, op] = path.split('/');
    if (area !== 'messaging' || !(kind === 'connections' || kind === 'bindings' || kind === 'subscriptions')) return;
    const scope = params.get('scope');
    if (scope !== 'GLOBAL' && scope !== 'APP') throw new MockFailure('请选择配置范围');
    const owner: MessagingOwner = scope === 'GLOBAL' ? { scope } : { scope, appId };
    if (id === 'catalog') return catalog;
    const list = resources.filter((item) => visible(item) && item.kind === kind && item.owner.scope === scope);
    if (!id && method === 'GET')
      return pageOf(
        list
          .filter((item) => keywordMatches(params, [item.code, item.name]) && matchesFields(params, item, ['status']))
          .map(view),
        params
      );
    if (!id && method === 'POST') return view(create(kind, owner, body));
    const item = record(list, (value) => value.id === id);
    if (method === 'GET') {
      if (!op) return view(item);
      if (op === 'revisions') {
        const page = pageOf(item.revisions, params);
        if (kind !== 'connections') return page;
        return {
          ...page,
          items: page.items.map((rev) => ({
            ...rev,
            credentialConfigured: rev.credentialConfigured && connections.usable(rev)
          }))
        };
      }
      if (op === 'actions') return pageOf(item.actions, params);
      if (op === 'draining') return item.draining;
      if (op === 'references') {
        return {
          pendingOutbox: '0',
          retainedTaskTargets: String(retainedTaskTargets(item)),
          activeSubscriptions: String(references(item, 'subscriptions')),
          brokerBacklog: 'UNKNOWN'
        };
      }
      if (op === 'observations') {
        const state = item.draining ? 'DRAINING' : item.status === 'ACTIVE' ? 'RUNNING' : 'STOPPED';
        return pageOf(
          item.activeRevisionId
            ? [
                {
                  observation: {
                    id: item.id,
                    subscriptionRevisionId: item.activeRevisionId,
                    node: { workerGroup: item.workerGroup, nodeRef: 'preview-worker', bootRef: 'demo' },
                    state,
                    heartbeatAt: now()
                  },
                  effectiveStatus: state
                }
              ]
            : [],
          params
        );
      }
      return;
    }
    if (op === 'test' && kind === 'connections' && method === 'POST') {
      const selected = record(item.revisions, (rev) => rev.id === body.revisionId);
      const connected = item.status !== 'ARCHIVED' && connections.usable(selected);
      return { connected, errorCode: connected ? undefined : 'MESSAGING_CONNECTION_PROBE_FAILED', checkedAt: now() };
    }
    const version = advance(item.versionNo, body.versionNo);
    if (item.status === 'ARCHIVED') throw new MockFailure('已归档配置不可修改');
    if (!op && method === 'PUT') revise(item, body);
    else if (method === 'POST') {
      if (op === 'activate') {
        const selected = record(item.revisions, (rev) => rev.id === body.revisionId);
        if (kind === 'connections') connections.check(selected);
        if (selected.connection)
          resolveRevision('connections', selected.connection.owner.scope, selected.connection.revisionId, true);
        if (selected.binding)
          resolveRevision('bindings', selected.binding.owner.scope, selected.binding.revisionId, true);
        item.activeRevisionId = selected.id;
        item.status = 'ACTIVE';
        item.draining = false;
        if (kind === 'subscriptions') item.workerGroup = String(selected.workerGroup);
      } else if (op === 'disable') {
        item.status = 'DISABLED';
        item.draining = false;
      } else if (op === 'archive') {
        if (item.defaultTarget || item.status !== 'DISABLED') throw new MockFailure('请先取消默认并停用');
        if (references(item, 'bindings') || references(item, 'subscriptions'))
          throw new MockFailure('配置仍被启用的发送目标或订阅引用', 409);
        if (retainedTaskTargets(item)) throw new MockFailure('配置仍有保留的任务目标，不能归档', 409);
        item.status = 'ARCHIVED';
      } else if (op === 'drain') {
        if (item.status !== 'ACTIVE') throw new MockFailure('请先激活订阅', 409);
        item.draining = true;
      } else if (op === 'clear-default') item.defaultTarget = false;
      else if (op === 'default') {
        const connection = active(item)?.connection;
        if (item.status !== 'ACTIVE' || !connection) throw new MockFailure('请先激活发送目标', 409);
        resolveRevision('connections', connection.owner.scope, connection.revisionId, true);
        if (item.defaultTarget) return view(item);
        for (const row of list)
          if (row.defaultTarget && row.channelCode === item.channelCode) {
            row.defaultTarget = false;
            row.versionNo = String(Number(row.versionNo) + 1);
            log(row, 'SET_DEFAULT', null);
          }
        item.defaultTarget = true;
      } else return;
      if (op === 'default' || op === 'clear-default')
        log(item, 'SET_DEFAULT', item.defaultTarget ? item.activeRevisionId : null);
      else log(item, op.toUpperCase());
    } else return;
    item.versionNo = version;
    return view(item);
  };
  // A disabled default is still configured. Automatic delivery must not silently fall back to THREAD.
  function deliverySelection(selectedCode?: unknown) {
    const bindings = resources.filter(
      (row) =>
        row.kind === 'bindings' &&
        row.owner.scope === 'APP' &&
        row.owner.appId === appId &&
        row.channelCode === 'async-job'
    );
    const targets = bindings
      .flatMap((row) => {
        const revision = active(row);
        if (
          row.status !== 'ACTIVE' ||
          revision?.publishMode !== 'RELIABLE_OUTBOX' ||
          revision.connection?.owner.scope !== 'APP'
        )
          return [];
        const connection = resources.find(
          (item) => visible(item) && item.kind === 'connections' && item.id === revision.connectionId
        );
        if (
          connection?.status !== 'ACTIVE' ||
          !connection.actions.some(
            (action) => action.action === 'ACTIVATE' && action.afterRevisionId === revision.connection?.revisionId
          )
        )
          return [];
        const destination = revision.destination as Fields;
        return [
          {
            code: row.code,
            name: row.name,
            brokerType: revision.brokerType,
            destinationLabel:
              revision.brokerType === 'RABBITMQ'
                ? destination.exchange + ' / ' + destination.routingKey
                : destination.topic,
            defaultTarget: row.defaultTarget
          }
        ];
      })
      .sort((a, b) => a.code.localeCompare(b.code));
    const defaultTarget = targets.find((item) => item.defaultTarget) ?? null;
    const defaultState = defaultTarget
      ? 'AVAILABLE'
      : bindings.some((item) => item.defaultTarget)
        ? 'UNAVAILABLE'
        : 'UNCONFIGURED';
    const options = {
      targets,
      selectedTarget: targets.find((item) => item.code === selectedCode) ?? null,
      defaultTarget,
      defaultAvailable: !!defaultTarget,
      defaultState,
      canSelectTarget: true,
      mode: selectedCode || defaultState !== 'UNCONFIGURED' ? ('MQ' as const) : ('THREAD' as const)
    };
    const target = selectedCode ? options.selectedTarget : defaultTarget;
    const binding = target && bindings.find((row) => row.code === target.code);
    return { options, revision: binding && active(binding) };
  }
  function deliveryOptions(code?: unknown) {
    return deliverySelection(code).options;
  }
  function planDelivery(code?: unknown) {
    const { options, revision } = deliverySelection(code);
    if (code && !options.selectedTarget) throw new MockFailure('指定 MQ 目标不可用或没有使用权限，请重新选择。');
    if (!code && options.defaultState === 'UNAVAILABLE')
      throw new MockFailure('应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。');
    return {
      mode: options.mode,
      admit(tenantId: string, jobId: string) {
        const key = tenantId + ':' + jobId;
        if (revision && !taskTargets.has(key)) taskTargets.set(key, revision);
      }
    };
  }
  return { handle, deliveryOptions, planDelivery };
}
