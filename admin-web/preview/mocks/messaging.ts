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
  MessagingResource,
  BrokerType
} from '../../../packages/platform-console/src/entities/messaging/types';

const now = () => new Date().toISOString();
const catalog = {
  brokers: ['KAFKA', 'RABBITMQ', 'ROCKETMQ'].map((brokerType) => ({
    brokerType,
    capabilities: {
      authenticationModes: ['NONE', 'PLAIN', 'SCRAM-SHA-256', 'SCRAM-SHA-512'],
      credentialKinds: ['NONE', 'ACCESS_KEY'],
      tlsSupported: true,
      tlsPolicy: 'OPTIONAL'
    }
  })),
  channels: [
    { code: 'async-job', reliableRequired: true },
    { code: 'audit', reliableRequired: false }
  ],
  consumers: [
    { consumerCode: 'job-worker', channelCode: 'async-job' },
    { consumerCode: 'audit-writer', channelCode: 'audit' }
  ]
};
type Revision = Fields & { id: string; owner: MessagingOwner; revisionNo: string };
type Entry = MessagingResource & { kind: MessagingKind; revisions: Revision[]; actions: Fields[]; draining: boolean };

export function createMessaging() {
  let sequence = 5100;
  const next = () => String(++sequence);
  const resources: Entry[] = [];
  const active = (item: Entry) => item.revisions.find((rev) => rev.id === item.activeRevisionId);
  function log(item: Entry, action: string, revisionId = item.activeRevisionId) {
    item.actions.unshift({ id: next(), action, afterRevisionId: revisionId, actorId: '1001', occurredAt: now() });
  }
  function revise(item: Entry, body: Fields) {
    const revisionNo = String(Number(item.latestRevisionNo) + 1);
    const rev: Revision = { id: next(), owner: item.owner, changedBy: '1001', createdAt: now(), revisionNo };
    const { settings, credentials } = body as { settings: Fields; credentials: Fields };
    if (item.kind === 'connections') {
      const configured =
        credentials.change === 'BIND' ||
        (credentials.change === 'KEEP' && item.revisions[0]?.credentialConfigured === true);
      Object.assign(rev, {
        connectionId: item.id,
        settings: { ...settings, timeout: 'PT' + settings.timeoutSeconds + 'S' },
        credentialConfigured: configured
      });
      item.brokerType = settings.brokerType as BrokerType;
    } else {
      const binding = item.kind === 'bindings';
      const parent = record(
        resources,
        (entry) =>
          entry.kind === (binding ? 'connections' : 'bindings') &&
          entry.owner.scope === (binding ? body.connectionScope : body.bindingScope) &&
          entry.revisions.some((value) => value.id === (binding ? body.connectionRevisionId : body.bindingRevisionId))
      );
      const target = record(
        parent.revisions,
        (value) => value.id === (binding ? body.connectionRevisionId : body.bindingRevisionId)
      );
      const reference = { owner: parent.owner, revisionId: target.id };
      if (binding)
        Object.assign(rev, {
          bindingId: item.id,
          connectionId: parent.id,
          brokerType: (target.settings as Fields).brokerType,
          connection: reference,
          destination: body.destination,
          publishMode: body.publishMode
        });
      else
        Object.assign(rev, {
          subscriptionId: item.id,
          binding: reference,
          connectionId: target.connectionId,
          workerGroup: body.workerGroup ?? item.workerGroup ?? 'default',
          settings,
          physicalGroup: settings.groupName,
          physicalQueue: settings.queueName
        });
    }
    item.name = String(body.name);
    item.latestRevisionNo = revisionNo;
    item.revisions.unshift(rev);
    log(item, revisionNo === '1' ? 'CREATE' : 'REVISE', rev.id);
  }
  function create(kind: MessagingKind, owner: MessagingOwner, body: Fields, enabled = false) {
    if (resources.some((item) => item.kind === kind && item.owner.scope === owner.scope && item.code === body.code))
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
    const owner: MessagingOwner = scope === 'APP' ? { scope, appId: '10' } : { scope };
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
    const owner: MessagingOwner = scope === 'GLOBAL' ? { scope } : { scope, appId: '10' };
    if (id === 'catalog') return catalog;
    const list = resources.filter((item) => item.kind === kind && item.owner.scope === scope);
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
      if (op === 'revisions') return pageOf(item.revisions, params);
      if (op === 'actions') return pageOf(item.actions, params);
      if (op === 'draining') return item.draining;
      if (op === 'references') {
        const count = resources.filter(
          (row) =>
            row.kind === 'subscriptions' &&
            row.status === 'ACTIVE' &&
            (kind === 'connections'
              ? active(row)?.connectionId === id
              : item.revisions.some((rev) => rev.id === (active(row)?.binding as Fields)?.revisionId))
        ).length;
        return {
          pendingOutbox: '0',
          retainedTaskTargets: '0',
          activeSubscriptions: String(count),
          brokerBacklog: 'UNKNOWN'
        };
      }
      if (op === 'observations')
        return pageOf(
          item.activeRevisionId
            ? [
                {
                  observation: {
                    id: item.id,
                    subscriptionRevisionId: item.activeRevisionId,
                    node: { workerGroup: item.workerGroup, nodeRef: 'preview-worker', bootRef: 'demo' },
                    state: item.status === 'ACTIVE' ? 'RUNNING' : 'STOPPED',
                    heartbeatAt: now()
                  },
                  effectiveStatus: item.draining ? 'DRAINING' : item.status
                }
              ]
            : [],
          params
        );
      return;
    }
    if (op === 'test') {
      record(item.revisions, (rev) => rev.id === body.revisionId);
      return { connected: true, checkedAt: now() };
    }
    const version = advance(item.versionNo, body.versionNo);
    if (item.status === 'ARCHIVED') throw new MockFailure('已归档配置不可修改');
    if (!op && method === 'PUT') revise(item, body);
    else if (method === 'POST') {
      if (op === 'activate') {
        const selected = record(item.revisions, (rev) => rev.id === body.revisionId);
        item.activeRevisionId = selected.id;
        item.status = 'ACTIVE';
        item.draining = false;
        if (kind === 'subscriptions') item.workerGroup = String(selected.workerGroup);
      } else if (op === 'disable') {
        item.status = 'DISABLED';
        item.draining = false;
      } else if (op === 'archive') {
        if (item.defaultTarget || item.status !== 'DISABLED') throw new MockFailure('请先取消默认并停用');
        item.status = 'ARCHIVED';
      } else if (op === 'drain') item.draining = true;
      else if (op === 'clear-default') item.defaultTarget = false;
      else if (op === 'default') {
        for (const row of list)
          if (row.defaultTarget && row.channelCode === item.channelCode) {
            row.defaultTarget = false;
            log(row, 'CLEAR_DEFAULT');
          }
        item.defaultTarget = true;
      } else return;
      log(item, op.toUpperCase().replace('-', '_'));
    } else return;
    item.versionNo = version;
    return view(item);
  };
  function targets() {
    return resources
      .filter(
        (row) =>
          row.kind === 'bindings' &&
          row.owner.scope === 'APP' &&
          row.channelCode === 'async-job' &&
          row.status === 'ACTIVE'
      )
      .map((row) => {
        const revision = active(row)!;
        const destination = revision.destination as Fields;
        return {
          code: row.code,
          name: row.name,
          brokerType: revision.brokerType,
          destinationLabel: destination.topic ?? destination.exchange,
          defaultTarget: row.defaultTarget
        };
      });
  }
  return { handle, targets };
}
