import { keywordMatches, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { createMessaging } from './messaging';
import type { Enqueue } from './operations';
import type { CallbackTarget } from './notificationAccounts';
import { createNotificationHttp } from './notificationHttp';

const now = () => new Date().toISOString();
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
    const createdAt = new Date(Date.now() - i * 3600000).toISOString();
    return {
      id: String(5101 + i),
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
      recipientId: http ? '704' : '1001',
      recipientAddressMask: channel === 'EMAIL' ? 'c***@example.invalid' : undefined,
      bodySnapshot: http ? '{"status":"completed"}' : '任务 ' + (i + 1) + ' 处理结果可在任务中心查看。',
      subjectSnapshot: '任务状态更新',
      providerCode: http ? 'http-callback' : channel === 'EMAIL' ? 'SMTP' : 'INBOX',
      providerErrorCode: http ? 'HTTP_OUTCOME_UNKNOWN' : status === 'FAILED' ? 'TEMPORARY_UNAVAILABLE' : undefined,
      providerErrorMessage: status === 'FAILED' ? '通道暂时不可用' : undefined,
      attempts: 1,
      maxAttempts: 3,
      createdAt,
      updatedAt: createdAt,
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
    const mode = messaging.deliveryMode(mqBindingCode);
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
        providerCode: failed ? undefined : callback ? 'http-callback' : channel,
        providerErrorCode: item.providerErrorCode,
        providerErrorMessage: item.providerErrorMessage,
        sentAt: failed ? undefined : now(),
        createdAt: now(),
        updatedAt: now(),
        versionNo: '1'
      };
      if (callback) http.accept(row, callback, mode);
      else if (!failed) {
        const job = enqueue(
          'notification.send-delivery',
          'message_delivery',
          id,
          { deliveryId: id, status: row.status },
          'SUCCEEDED',
          { deliveryId: id }
        );
        job.triggerMode = mode;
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
    if (!['FAILED', 'RETRYING'].includes(String(row.status)) || row.channel === 'HTTP_CALLBACK') return false;
    // Manual redispatch updates the chosen delivery directly, including batch selections.
    Object.assign(row, {
      status: 'SENT',
      attempts: Number(row.attempts) + 1,
      versionNo: String(Number(row.versionNo) + 1),
      providerErrorCode: undefined,
      providerErrorMessage: undefined,
      sentAt: now(),
      updatedAt: now()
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
    if (!id)
      return pageOf(
        list.filter(
          (row) =>
            matchesFields(params, row, ['channel', 'messageType', 'status', 'requestId']) &&
            keywordMatches(
              params,
              [
                row.templateCode,
                row.recipientId,
                row.recipientAddressMask,
                row.subjectSnapshot,
                row.bodySnapshot,
                row.id
              ].map((value) => String(value ?? ''))
            )
        ),
        params
      );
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
      const items = (body.selections as Fields[]).map(({ deliveryId, versionNo }) => {
        const row = list.find((item) => item.id === deliveryId);
        return { deliveryId, status: row && row.versionNo === versionNo && dispatch(row) ? 'DISPATCHED' : 'SKIPPED' };
      });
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
