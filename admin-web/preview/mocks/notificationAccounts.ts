import { isNonNegativeInt32 } from '../../../packages/platform-console/src/shared/utils/int32';
import type {
  DingTalkRobotConfiguration,
  DingTalkRobotSelection
} from '../../../packages/platform-console/src/shared/api/notificationApi';
import type { PublicationAccess } from './intelligencePublication';
import { credentialPermissions } from '../../../packages/platform-console/src/iam/consoleMenuCatalog';
import type { createCredentialsDemo } from './credentials';
import type { createHttpProfiles } from './httpProfiles';
import { createRobotBindings, type NotificationCredentials } from './notificationDingTalk';
import { notificationTopics } from './notificationSamples';
import { MockFailure, advance, matchesFields, pageOf, record, type DemoRequest, type Fields } from './runtime';

export type NotificationTarget = ReturnType<typeof createHttpProfiles>['notificationTarget'];
export type AccountCredentials = NotificationCredentials &
  Pick<ReturnType<typeof createCredentialsDemo>, 'materialPins'>;

function accountOrder(a: Fields, b: Fields) {
  return (
    Number(b.priority) - Number(a.priority) ||
    Date.parse(String(b.updatedAt)) - Date.parse(String(a.updatedAt)) ||
    String(a.id).localeCompare(String(b.id), 'en', { numeric: true })
  );
}
export function createNotificationAccounts(
  tenantId: string,
  resolve: NotificationTarget,
  credentials: AccountCredentials,
  canAccess: PublicationAccess
) {
  const robots = createRobotBindings(credentials);
  const started = Date.now();
  const now = () => new Date().toISOString();
  let seq = 710;
  const account = (data: Fields, at = new Date(started).toISOString()): Fields => ({
    status: 'ENABLED',
    atAll: false,
    credentialConfigured: false,
    priority: 1,
    configPayload: '{}',
    createdAt: at,
    updatedAt: at,
    versionNo: '1',
    ...data
  });
  const smtp = account({
    id: '701',
    accountName: '系统通知邮箱',
    providerCode: 'SMTP',
    channel: 'EMAIL',
    credentialConfigured: true,
    senderName: '消息中心',
    senderAddress: 'preview@example.invalid'
  });
  const list = [
    smtp,
    account({
      id: '703',
      accountName: '运维提醒',
      channel: 'DINGTALK',
      providerCode: 'DINGTALK',
      robotName: '任务提醒',
      dingTalkConfiguration: robots.configure('703', {
        endpoint: 'https://oapi.dingtalk.com/robot/send',
        tokenCredentialId: '503'
      })
    }),
    account({
      id: '704',
      accountName: '任务状态回调',
      channel: 'HTTP_CALLBACK',
      providerCode: 'http-callback',
      httpEndpointProfileId: '1',
      callbackPath: '/jobs'
    })
  ];
  if (tenantId === '102') {
    notificationTopics.forEach(([code, name], index) =>
      list.push(
        account(
          {
            id: String(2700 + index),
            accountName: name + '邮箱',
            senderName: name + '服务',
            senderAddress: code + '@example.invalid',
            channel: 'EMAIL',
            providerCode: 'mail-' + code,
            priority: 0
          },
          new Date(started - (index + 1) * 60000).toISOString()
        )
      )
    );
  }
  const view = (row: Fields) =>
    row.channel === 'DINGTALK' ? { ...row, credentialConfigured: robots.ready(row) } : row;
  const connection = { ownerScope: 'APP', connectionId: '701', connectionRevision: '1' } as const;
  const smtpSlot = 'NOTIFICATION_SMTP:' + connection.connectionId + ':' + connection.connectionRevision;
  const pins = credentials.materialPins('app');
  const access = credentialPermissions('app');
  function smtpSelection() {
    if (!canAccess(access.read, false)) return null;
    const credentialId = pins.find(smtpSlot)?.id;
    return {
      ...connection,
      credentialId,
      canSelect:
        !credentialId &&
        canAccess('notification:message:manage', true) &&
        canAccess(access.bind, true) &&
        canAccess(access.use, true)
    };
  }
  let defaultSignature: unknown = { textTemplate: '消息中心', inlineImages: [] };
  function enabled(channel: unknown, id: unknown) {
    const account = record(list, (row) => row.id === id && row.channel === channel);
    if (account.status !== 'ENABLED') throw new MockFailure('通道账号已停用');
    if (channel === 'DINGTALK' && !robots.ready(account)) throw new MockFailure('钉钉凭据已不可用');
    return account;
  }
  function target(id: unknown) {
    const account = enabled('HTTP_CALLBACK', id);
    return {
      accountId: String(id),
      accountVersion: account.versionNo,
      ...resolve(account.httpEndpointProfileId, account.callbackPath)
    };
  }
  function handle({ method, path, body, params }: DemoRequest) {
    const [, , resource, id, action] = path.split('/');
    if (resource === 'email-settings') {
      if (id === 'smtp-credential') {
        if (method === 'GET') return smtpSelection();
        if (method !== 'PUT') return;
        if (
          !smtpSelection()?.canSelect ||
          body.connectionId !== connection.connectionId ||
          body.connectionRevision !== connection.connectionRevision
        ) {
          throw new MockFailure('请核对当前 SMTP 连接修订和权限', 403, 'SMTP_CREDENTIAL_DENIED');
        }
        pins.bind(smtpSlot, body.credentialId, 'USERNAME_PASSWORD');
        return smtpSelection();
      }
      if (method === 'PUT') defaultSignature = body.defaultSignature;
      return {
        accountId: smtp.id,
        providerCode: smtp.providerCode,
        senderAddress: smtp.senderAddress,
        senderName: smtp.senderName,
        defaultSignature
      };
    }
    if (resource === 'dingtalk' && id === 'groups')
      return list
        .filter((item) => item.channel === 'DINGTALK' && item.status === 'ENABLED')
        .map((item) => ({
          accountId: item.id,
          groupCode: 'group-' + item.id,
          groupName: item.accountName,
          robotName: item.robotName
        }));
    if (resource !== 'channel-accounts') return;
    if (!id && method === 'GET') {
      const keyword = params.get('keyword')?.trim();
      const items = list
        .filter(
          (item) =>
            matchesFields(params, item, ['channel', 'status']) &&
            (!keyword ||
              ['accountName', 'providerCode', 'senderName', 'senderAddress'].some((key) =>
                String(item[key] ?? '').includes(keyword)
              ))
        )
        .sort(accountOrder);
      const page = pageOf(items, params);
      return { ...page, items: page.items.map(view) };
    }
    const current = id ? record(list, (row) => row.id === id) : undefined;
    if (current && (action === 'disable' || action === 'enable')) {
      const status = action === 'disable' ? 'DISABLED' : 'ENABLED';
      if (status === 'ENABLED') {
        if (current.channel === 'HTTP_CALLBACK') resolve(current.httpEndpointProfileId, current.callbackPath);
        if (current.channel === 'DINGTALK' && !robots.ready(current)) throw new MockFailure('钉钉凭据已不可用');
      }
      if (current.status !== status)
        Object.assign(current, {
          status,
          updatedAt: now(),
          versionNo: String(Number(current.versionNo) + 1)
        });
      return view(current);
    }
    if (action || (current ? method !== 'PUT' : method !== 'POST')) return;
    const { channel, providerCode, dingTalkSelection, expectedVersion } = body;
    if (!isNonNegativeInt32(body.priority ?? 0)) throw new MockFailure('优先级必须是非负整数');
    if (current && current.channel !== channel) throw new MockFailure('不能更改通道');
    if (channel === 'HTTP_CALLBACK') resolve(body.httpEndpointProfileId, body.callbackPath);
    else if (list.some((row) => row !== current && row.channel === channel && row.providerCode === providerCode))
      throw new MockFailure('当前通道的供应商编码重复', 409, 'MESSAGE_CHANNEL_ACCOUNT_DUPLICATED');

    const accountId = id || String(++seq);
    const versionNo = !current
      ? '0'
      : channel === 'DINGTALK'
        ? advance(String(current.versionNo), expectedVersion)
        : String(Number(current.versionNo) + 1);
    let configuration = current?.dingTalkConfiguration as DingTalkRobotConfiguration | undefined;
    if (channel === 'DINGTALK') {
      if (dingTalkSelection)
        configuration = robots.configure(accountId, dingTalkSelection as DingTalkRobotSelection, configuration);
      if (!configuration) throw new MockFailure('请选择机器人访问令牌');
    }
    const fields = {
      channel,
      providerCode,
      versionNo,
      accountName: body.accountName,
      priority: body.priority ?? 0,
      senderName: body.senderName,
      senderAddress: body.senderAddress,
      atAll: Boolean(body.atAll),
      robotName: body.robotName,
      dingTalkConfiguration: configuration,
      httpEndpointProfileId: body.httpEndpointProfileId,
      callbackPath: body.callbackPath,
      configPayload: body.configPayload ?? current?.configPayload ?? '{}',
      updatedAt: now()
    };
    if (current) return view(Object.assign(current, fields));
    const created = account({ ...fields, id: accountId }, fields.updatedAt);
    list.push(created);
    return view(created);
  }
  function signatureAccount() {
    const account = list.find(
      (row) => row.channel === 'EMAIL' && row.providerCode === 'SMTP' && row.status === 'ENABLED'
    );
    if (account) return { account, signature: account === smtp ? defaultSignature : undefined };
  }
  function smtpProvider() {
    if (smtp.status !== 'ENABLED' || !smtp.credentialConfigured) return;
    const pin = pins.find(smtpSlot);
    return {
      code: String(smtp.providerCode),
      version: connection.connectionRevision,
      revision: [connection.connectionRevision, smtp.versionNo, pin?.currentVersion, pin?.policyGeneration].join(':')
    };
  }
  return { handle, target, enabled, signatureAccount, smtpProvider };
}
export type CallbackTarget = ReturnType<typeof createNotificationAccounts>['target'];
