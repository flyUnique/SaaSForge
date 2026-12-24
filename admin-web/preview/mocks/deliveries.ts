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
import type { createMessaging } from './messaging';
import type { Enqueue } from './operations';

const now = () => new Date().toISOString();
export function createDeliveries(tenantId: string, messaging: ReturnType<typeof createMessaging>, enqueue: Enqueue) {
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
      bodySnapshot: '任务 ' + (i + 1) + ' 处理结果可在任务中心查看。',
      subjectSnapshot: '任务状态更新',
      providerCode: http ? 'HTTP_CALLBACK' : channel === 'EMAIL' ? 'SMTP' : 'INBOX',
      providerErrorCode: status === 'FAILED' ? 'TEMPORARY_UNAVAILABLE' : undefined,
      providerErrorMessage: status === 'FAILED' ? '通道暂时不可用' : undefined,
      attempts: 1,
      maxAttempts: 3,
      createdAt,
      updatedAt: createdAt,
      versionNo: '1'
    };
  });
  const receipts = new Map<string, { request: Fields; deliveries: Fields[] }>();
  function send(rendered: Fields[], key = crypto.randomUUID() as string) {
    const prior = receipts.get(key);
    if (prior) return prior;
    if (!rendered.length) throw new MockFailure('没有匹配模板渠道的收件人');
    const request = { id: next(), status: 'COMPLETED' };
    const deliveries = rendered.map((item) => {
      const id = next();
      const job = enqueue('notification.delivery', 'notification-delivery', id, { requestId: request.id });
      const channel = String(item.channel);
      const row = {
        id,
        requestId: request.id,
        tenantId,
        channel,
        asyncJobId: job.jobId,
        contentFormat: item.contentFormat,
        messageType: item.messageType,
        templateId: item.templateId,
        templateCode: item.templateCode,
        templateVersion: item.templateVersion,
        subjectSnapshot: item.subject,
        bodySnapshot: item.body,
        status: 'SENT',
        attempts: 1,
        maxAttempts: 3,
        recipientType: item.recipientType,
        recipientId: item.recipientId,
        recipientAddressMask: item.recipientAddressMask,
        providerCode: channel,
        sentAt: now(),
        createdAt: now(),
        updatedAt: now(),
        versionNo: '1'
      };
      list.unshift(row);
      return row;
    });
    const receipt = { request, deliveries };
    receipts.set(key, receipt);
    return receipt;
  }
  function dispatch(row: Fields) {
    if (!['FAILED', 'RETRYING'].includes(String(row.status)) || row.channel === 'HTTP_CALLBACK') return false;
    const job = enqueue('notification.delivery', 'notification-delivery', String(row.id));
    Object.assign(row, {
      status: 'SENT',
      attempts: Number(row.attempts) + 1,
      versionNo: String(Number(row.versionNo) + 1),
      asyncJobId: job.jobId,
      providerErrorCode: undefined,
      providerErrorMessage: undefined,
      sentAt: now(),
      updatedAt: now()
    });
    return true;
  }
  const binding = {
    id: '9101',
    deliveryId: '5102',
    accountId: '704',
    profileId: '1',
    activeJobId: '1001',
    generation: 1,
    generationDeadline: new Date(Date.now() + 3600000).toISOString(),
    generationAcceptedAt: now(),
    versionNo: '1',
    secret: false,
    origin: 'https://notify.example.invalid',
    finalPath: '/jobs',
    bodyDigest: 'demo-event',
    targetDigest: 'demo-target',
    idempotencyKey: 'callback-5102'
  };
  const actions: Fields[] = [];
  function handle({ path, method, body, params }: DemoRequest) {
    const [, , resource, id, op, action] = path.split('/');
    if (resource === 'delivery-options') {
      const targets = messaging.targets();
      const defaultTarget = targets.find((item) => item.defaultTarget) ?? null;
      return {
        ...pageOf(
          targets.filter((item) => keywordMatches(params, [item.code, item.name])),
          params
        ),
        mode: defaultTarget ? 'MQ' : 'THREAD',
        canSelectTarget: true,
        defaultTarget,
        defaultAvailable: !!defaultTarget,
        defaultState: defaultTarget ? 'AVAILABLE' : 'UNCONFIGURED',
        selectedTarget: targets.find((item) => item.code === params.get('selectedCode')) ?? null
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
      if (action === 'reconcile' && method === 'POST') {
        binding.versionNo = advance(binding.versionNo, body.expectedVersion);
        actions.unshift({
          id: next(),
          decision: body.decision,
          evidenceReference: body.evidenceReference,
          actorId: '1001',
          occurredAt: now()
        });
        item.status =
          body.decision === 'CONFIRM_ACCEPTED'
            ? 'SENT'
            : body.decision === 'ABANDON'
              ? 'FAILED'
              : body.decision === 'RESUME_NOT_ACCEPTED'
                ? 'RETRYING'
                : 'UNKNOWN';
        item.versionNo = String(Number(item.versionNo) + 1);
      }
      return {
        binding,
        actions,
        safeResumeAvailable: item.status === 'UNKNOWN',
        attempts: [
          {
            id: '9103',
            jobId: binding.activeJobId,
            generation: 1,
            physicalAttempt: 1,
            phase: 'UNKNOWN',
            preparedAt: binding.generationAcceptedAt,
            callToken: 'demo-5102'
          }
        ]
      };
    }
    if (op === 'dispatch' && !dispatch(item)) throw new MockFailure('该投递不能重发');
    return item;
  }
  return { handle, send };
}
