import type { createHttpProfiles } from './httpProfiles';
import {
  MockFailure,
  advance,
  keywordMatches,
  matchesFields,
  pageOf,
  record,
  type DemoRequest,
  type Fields
} from './runtime';

export type NotificationTarget = ReturnType<typeof createHttpProfiles>['notificationTarget'];
export function createNotificationAccounts(resolve: NotificationTarget) {
  const now = () => new Date().toISOString();
  let seq = 710;
  const account = (data: Fields): Fields => ({
    status: 'ENABLED',
    atAll: false,
    credentialConfigured: true,
    priority: 1,
    configPayload: '{}',
    createdAt: now(),
    updatedAt: now(),
    versionNo: '1',
    ...data
  });
  const smtp = account({
    id: '701',
    accountName: '系统通知邮箱',
    providerCode: 'SMTP',
    channel: 'EMAIL',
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
      dingTalkConfiguration: { endpoint: 'https://notify.example.invalid/robot', policyRevision: '1' }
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
  const selection = {
    ownerScope: 'APP',
    connectionId: '701',
    connectionRevision: '1',
    credentialId: undefined as unknown,
    canSelect: true
  };
  let defaultSignature: unknown = { textTemplate: '消息中心', inlineImages: [] };
  function enabled(channel: unknown, id: unknown) {
    const account = record(list, (row) => row.id === id && row.channel === channel);
    if (account.status !== 'ENABLED') throw new MockFailure('通道账号已停用');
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
        if (method === 'PUT') {
          selection.connectionRevision = advance(selection.connectionRevision, body.connectionRevision);
          selection.credentialId = body.credentialId;
        }
        return selection;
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
    if (!id && method === 'GET')
      return pageOf(
        list.filter(
          (item) =>
            matchesFields(params, item, ['channel', 'status']) &&
            keywordMatches(params, [
              String(item.accountName),
              String(item.providerCode),
              String(item.senderAddress ?? '')
            ])
        ),
        params
      );
    if ((method === 'POST' || method === 'PUT') && body.channel === 'HTTP_CALLBACK')
      resolve(body.httpEndpointProfileId, body.callbackPath);
    if (!id && method === 'POST') {
      const item = account({
        ...body,
        id: String(++seq),
        dingTalkConfiguration: body.dingTalkSelection ? { ...body.dingTalkSelection, policyRevision: '1' } : undefined
      });
      list.unshift(item);
      return item;
    }
    const item = record(list, (row) => row.id === id);
    if (action === 'disable' || action === 'enable') item.status = action === 'disable' ? 'DISABLED' : 'ENABLED';
    else if (method === 'PUT')
      Object.assign(
        item,
        body,
        body.dingTalkSelection
          ? { dingTalkConfiguration: { ...body.dingTalkSelection, policyRevision: String(Number(item.versionNo) + 1) } }
          : {}
      );
    else return;
    item.versionNo = String(Number(item.versionNo) + 1);
    item.updatedAt = now();
    return item;
  }
  return { handle, target, enabled };
}
export type CallbackTarget = ReturnType<typeof createNotificationAccounts>['target'];
