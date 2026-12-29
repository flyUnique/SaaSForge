import { internalId, objectValue, versionString } from '../../../packages/platform-console/src/shared/api/strictValues';
import { keywordMatches, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { createMessaging } from './messaging';
import type { Enqueue } from './operations';
import type { CallbackTarget } from './notificationAccounts';
import { createNotificationHttp } from './notificationHttp';

const now = () => new Date().toISOString();

function providerCode(channel: string) {
  if (channel === 'EMAIL') return 'SMTP';
  if (channel === 'INBOX') return 'local-inbox';
  if (channel === 'HTTP_CALLBACK') return 'http-callback';
  return channel;
}

// SmtpEmailMessageChannelPort and LocalMessageChannelPort derive their receipt IDs from the delivery ID.
function sentReceipt(channel: string, id: string, sentAt: string) {
  const providerMessageId =
    channel === 'EMAIL' ? 'saasforge-email-' + id : channel === 'INBOX' ? 'local-inbox-' + id : undefined;
  return { sentAt, providerMessageId, providerStatus: providerMessageId ? 'ACCEPTED' : undefined };
}

function canDispatch(row: Fields) {
  return row.channel !== 'HTTP_CALLBACK' && (row.status === 'FAILED' || row.status === 'RETRYING');
}

function selectedDeliveries(list: Fields[], selections: unknown) {
  const invalid = () => new MockFailure('请选择 1 至 100 条不同的投递记录', 400, 'NOTIFICATION_SELECTION_INVALID');
  if (!Array.isArray(selections) || !selections.length || selections.length > 100) throw invalid();
  const versions = new Map<string, string>();
  try {
    for (const selection of selections) {
      const { deliveryId, versionNo } = objectValue(selection);
      versions.set(internalId(deliveryId), versionString(versionNo));
    }
  } catch {
    throw invalid();
  }
  if (versions.size !== selections.length) throw invalid();

  // All preview revisions must still match before the first delivery is claimed.
  return Array.from(versions, ([id, versionNo]) => {
    const row = record(list, (item) => item.id === id);
    if (row.versionNo !== versionNo || !canDispatch(row)) {
      throw new MockFailure('投递状态已变化，请刷新并重新确认', 409, 'NOTIFICATION_SELECTION_CHANGED');
    }
    return row;
  });
}

export function createDeliveries(
  tenantId: string,
  messaging: ReturnType<typeof createMessaging>,
  enqueue: Enqueue,
  target: CallbackTarget
) {
  let sequence = 10300;
  const next = () => String(++sequence);
  const list: Fields[] = Array.from({ length: 29 }, (_, i) => {
    const http = i === 1;
    const channel = http ? 'HTTP_CALLBACK' : i % 2 ? 'EMAIL' : 'INBOX';
    const status = http ? 'UNKNOWN' : ['FAILED', 'RETRYING', 'DELIVERED', 'SENT', 'PENDING'][i % 5];
    const id = String(5101 + i);
    const start = Date.now() - i * 3600000 - 3000;
    const createdAt = new Date(start).toISOString();
    const attemptedAt = new Date(start + 1000).toISOString();
    const deliveredAt = status === 'DELIVERED' ? new Date(start + 2000).toISOString() : undefined;
    const rejected = status === 'FAILED' || status === 'RETRYING';
    const sent = status === 'SENT' || status === 'DELIVERED';
    return {
      id,
      requestId: String(5100 + i),
      tenantId,
      channel,
      asyncJobId: http ? '1001' : undefined,
      contentFormat: 'PLAIN_TEXT',
      messageType: 'TRANSACTIONAL',
      status,
      templateVersion: 1,
      templateCode: http ? 'job-hook' : 'task-notice',
      templateId: http ? '604' : '601',
      recipientType: http ? 'HTTP_CALLBACK_TARGET' : channel === 'EMAIL' ? 'EMAIL_ADDRESS' : 'SYS_USER',
      recipientId: http ? '704' : channel === 'INBOX' ? '1001' : undefined,
      recipientAddressMask: channel === 'EMAIL' ? 'c***@example.invalid' : undefined,
      bodySnapshot: http ? '{"status":"completed"}' : '任务 ' + (i + 1) + ' 处理结果可在任务中心查看。',
      subjectSnapshot: '任务状态更新',
      providerCode: providerCode(channel),
      providerErrorCode: http ? 'HTTP_OUTCOME_UNKNOWN' : rejected ? 'TEMPORARY_UNAVAILABLE' : undefined,
      providerErrorMessage: rejected ? '通道暂时不可用' : undefined,
      ...(sent ? sentReceipt(channel, id, attemptedAt) : {}),
      ...(deliveredAt ? { deliveredAt, providerStatus: 'DELIVERED' } : {}),
      ...(rejected ? { providerStatus: 'REJECTED' } : {}),
      failedAt: http || rejected ? attemptedAt : undefined,
      attempts: status === 'PENDING' ? 0 : 1,
      maxAttempts: 3,
      createdAt,
      updatedAt: deliveredAt ?? (status === 'PENDING' ? createdAt : attemptedAt),
      versionNo: '1'
    };
  });
  const http = createNotificationHttp(
    tenantId,
    enqueue,
    target,
    record(list, (row) => row.id === '5102')
  );
  const receipts = new Map<string, { request: Fields; deliveries: Fields[] }>();
  function send(rendered: Fields[], key = crypto.randomUUID() as string, mqBindingCode?: unknown) {
    const prior = receipts.get(key);
    if (prior) return prior;
    if (!rendered.length) throw new MockFailure('没有匹配模板渠道的收件人');
    const plan = messaging.planDelivery(mqBindingCode);
    // Validate every target first. A rejected callback must not leave partial deliveries behind.
    const targets = rendered.map((item) => {
      if (item.channel !== 'HTTP_CALLBACK') return;
      if (item.recipientType !== 'HTTP_CALLBACK_TARGET') throw new MockFailure('请选择已登记的 HTTP 回调目标');
      return target(item.recipientId);
    });
    // The acceptance response precedes delivery. Only the delivery list knows each recipient's outcome.
    const request = { id: next(), status: targets.some(Boolean) ? 'DISPATCHING' : 'CREATED' };
    const deliveries = rendered.map((item, index) => {
      const id = next();
      const callback = targets[index];
      const channel = String(item.channel);
      const failed = Boolean(item.providerErrorCode);
      const createdAt = now();
      const row: Fields = {
        id,
        requestId: request.id,
        tenantId,
        channel,
        contentFormat: item.contentFormat,
        messageType: item.messageType,
        templateId: item.templateId,
        templateCode: item.templateCode,
        templateVersion: item.templateVersion,
        subjectSnapshot: item.subject,
        bodySnapshot: item.body,
        status: failed ? 'FAILED' : 'SENT',
        attempts: failed ? 0 : 1,
        maxAttempts: 3,
        recipientType: item.recipientType,
        recipientId: item.recipientId,
        recipientAddressMask: item.recipientAddressMask,
        providerCode: failed ? undefined : providerCode(channel),
        providerErrorCode: item.providerErrorCode,
        providerErrorMessage: item.providerErrorMessage,
        ...(!failed && !callback ? sentReceipt(channel, id, createdAt) : {}),
        failedAt: failed ? createdAt : undefined,
        createdAt,
        updatedAt: createdAt,
        versionNo: '1'
      };
      if (callback) {
        const job = http.accept(row, callback, plan.mode);
        plan.admit(tenantId, job.jobId);
      } else if (!failed) {
        const job = enqueue(
          'notification.send-delivery',
          'message_delivery',
          id,
          { deliveryId: id, status: row.status },
          'SUCCEEDED',
          { deliveryId: id }
        );
        job.triggerMode = plan.mode;
        plan.admit(tenantId, job.jobId);
        job.idempotencyKey = 'notification:delivery:' + id;
      }
      list.unshift(row);
      return row;
    });
    const receipt = { request, deliveries };
    receipts.set(key, receipt);
    return receipt;
  }
  function dispatch(row: Fields) {
    if (!canDispatch(row)) return false;
    // Manual redispatch updates the chosen delivery directly, including batch selections.
    const sentAt = now();
    Object.assign(row, {
      status: 'SENT',
      attempts: Number(row.attempts) + 1,
      // The claim (SENDING) and provider result each advance the revision.
      versionNo: String(BigInt(String(row.versionNo)) + 2n),
      providerErrorCode: undefined,
      providerErrorMessage: undefined,
      ...sentReceipt(String(row.channel), String(row.id), sentAt),
      providerCode: providerCode(String(row.channel)),
      failedAt: undefined,
      updatedAt: sentAt
    });
    return true;
  }
  function handle({ path, method, body, params }: DemoRequest) {
    const [, , resource, id, op, action] = path.split('/');
    if (resource === 'delivery-options') {
      const { targets, ...options } = messaging.deliveryOptions(params.get('selectedCode'));
      return {
        ...pageOf(
          targets.filter((item) => keywordMatches(params, [item.code, item.name])),
          params
        ),
        ...options
      };
    }
    if (resource !== 'deliveries') return;
    if (!id) {
      const keyword = params.get('keyword')?.trim();
      return pageOf(
        list.filter(
          (row) =>
            matchesFields(params, row, ['channel', 'messageType', 'status', 'requestId']) &&
            (!keyword ||
              [row.templateCode, row.recipientId, row.recipientAddressMask, row.providerMessageId].some((value) =>
                String(value ?? '').includes(keyword)
              ))
        ),
        params
      );
    }
    if (id === 'batch-dispatch') {
      const candidates = list.filter(
        (row) =>
          ['FAILED', 'RETRYING'].includes(String(row.status)) &&
          ['status', 'channel', 'templateCode'].every((key) => !body[key] || row[key] === body[key]) &&
          (!body.createdFrom || Date.parse(String(row.createdAt)) >= Date.parse(String(body.createdFrom))) &&
          (!body.createdTo || Date.parse(String(row.createdAt)) <= Date.parse(String(body.createdTo)))
      );
      const items = candidates
        .slice(0, Number(body.limit ?? 100))
        .map((row) => ({ deliveryId: row.id, status: dispatch(row) ? 'DISPATCHED' : 'SKIPPED' }));
      const dispatchedCount = items.filter((item) => item.status === 'DISPATCHED').length;
      return { requestedCount: items.length, dispatchedCount, skippedCount: items.length - dispatchedCount, items };
    }
    if (id === 'dispatch-selected') {
      const selected = selectedDeliveries(list, body.selections);
      const items = selected.map((row) => ({ deliveryId: row.id, status: dispatch(row) ? 'DISPATCHED' : 'SKIPPED' }));
      return { items };
    }
    const item = record(list, (row) => row.id === id);
    if (op === 'http') {
      if (method === 'GET' && !action) return http.detail(id);
      if (method === 'POST' && action === 'reconcile') return http.detail(id, body);
      return;
    }
    if (op === 'dispatch' && !dispatch(item)) throw new MockFailure('该投递不能重发');
    return item;
  }
  return { handle, send, advance: http.settle };
}
