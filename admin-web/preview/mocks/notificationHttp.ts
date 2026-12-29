import type { CallbackTarget } from './notificationAccounts';
import type { Enqueue } from './operations';
import { advance, checksum, MockFailure, type Fields } from './runtime';

const now = () => new Date().toISOString();
const encoder = new TextEncoder();
// The target URI and HTTP result use the same UTF-8 length prefix as Sha256Digests.framed.
function framedDigest(value: string) {
  const bytes = encoder.encode(value);
  const content = new Uint8Array(4 + bytes.byteLength);
  new DataView(content.buffer).setUint32(0, bytes.byteLength);
  content.set(bytes, 4);
  return checksum(content.buffer);
}
const nextVersion = (version: unknown) => String(Number(version) + 1);

type Job = ReturnType<Enqueue>;
type Target = ReturnType<CallbackTarget>;
type DeliveryMode = 'THREAD' | 'MQ';

function generation(jobId: string, acceptedAt: string, generation: number) {
  return {
    activeJobId: jobId,
    generation,
    generationAcceptedAt: acceptedAt,
    generationDeadline: new Date(Date.parse(acceptedAt) + 300000).toISOString()
  };
}

function history(row: Fields, target: Target, mode: DeliveryMode) {
  const id = String(row.id);
  const binding = {
    ...target,
    id,
    deliveryId: id,
    secret: false,
    idempotencyKey: 'notification:' + id,
    versionNo: '1',
    ...generation(String(row.asyncJobId), String(row.createdAt), 1)
  };
  const body = JSON.stringify({
    schemaVersion: '1',
    deliveryId: id,
    templateCode: row.templateCode,
    occurredAt: row.createdAt,
    message: { title: row.subjectSnapshot ?? null, content: row.bodySnapshot, format: row.contentFormat }
  });
  return { row, binding, body, mode, actions: [] as Fields[], attempts: [] as Fields[] };
}
type History = ReturnType<typeof history>;

function attempt({ attempts, binding }: History, accepted: boolean) {
  const { generation, activeJobId, deliveryId, generationAcceptedAt } = binding;
  attempts.push({
    id: activeJobId,
    jobId: activeJobId,
    generation,
    physicalAttempt: 1,
    phase: accepted ? 'PUBLISHED' : 'UNKNOWN',
    preparedAt: generationAcceptedAt,
    callToken: `demo-${deliveryId}-${generation}`,
    ...(accepted ? { statusCode: 202, returnedAt: now() } : {})
  });
}

function update(row: Fields, status: string, fields: Fields = {}) {
  Object.assign(row, {
    status,
    failedAt: status === 'CANCELLED' ? now() : undefined,
    providerErrorCode: undefined,
    providerErrorMessage: undefined,
    updatedAt: now(),
    versionNo: nextVersion(row.versionNo),
    ...fields
  });
}

// Each tenant owns its accepted targets and original call facts. No HTTP request leaves the mock.
export function createNotificationHttp(tenantId: string, enqueue: Enqueue, resolve: CallbackTarget, unknown: Fields) {
  const seed = history(unknown, resolve(unknown.recipientId), 'THREAD');
  attempt(seed, false);
  const histories = new Map([[seed.binding.deliveryId, seed]]);
  const pending = new Map<Job, History>();
  function submit(id: string, triggerMode: DeliveryMode) {
    const job = enqueue('notification.send-delivery', 'message_delivery', id, {}, 'PENDING', { deliveryId: id });
    Object.assign(job, { ownerManaged: true, triggerMode, priority: 0 });
    return job;
  }
  function accept(row: Fields, target: Target, mode: DeliveryMode) {
    const id = String(row.id);
    const job = submit(id, mode);
    Object.assign(row, { asyncJobId: job.jobId, status: 'PENDING', attempts: 0, sentAt: undefined });
    const state = history(row, target, mode);
    histories.set(id, state);
    pending.set(job, state);
    return job;
  }
  function settle() {
    for (const [job, state] of pending) {
      if (Date.now() - Date.parse(job.createdAt) < 2000) continue;
      const finishedAt = now();
      attempt(state, true);
      update(state.row, 'SENT', { attempts: 1, sentAt: finishedAt, providerStatus: '202' });
      Object.assign(job, {
        status: 'SUCCEEDED',
        progressPercent: 100,
        nextRunAt: undefined,
        startedAt: job.createdAt,
        finishedAt,
        attempts: 1,
        updatedAt: finishedAt,
        versionNo: nextVersion(job.versionNo),
        resultPayload: { deliveryId: job.bizId, status: 'SENT' }
      });
      job.steps[1].status = 'SUCCEEDED';
      pending.delete(job);
    }
  }
  function reconcile(state: History, command: Fields) {
    const { binding, actions, row } = state;
    const { expectedVersion, actionKey, decision, evidenceReference } = command;
    if (!actionKey || typeof evidenceReference !== 'string' || !evidenceReference.trim())
      throw new MockFailure('请填写核对依据');
    const existing = actions.find((action) => action.actionKey === actionKey);
    if (existing) {
      if (
        existing.expectedVersion !== expectedVersion ||
        existing.decision !== decision ||
        existing.evidenceReference !== evidenceReference
      )
        throw new MockFailure('核对操作已变更', 409);
      return;
    }
    const version = advance(binding.versionNo, expectedVersion);
    if (row.status !== 'UNKNOWN') throw new MockFailure('仅结果未知的回调可以核对');
    if (decision === 'CONFIRM_ACCEPTED') update(row, 'SENT', { sentAt: now(), providerStatus: 'RECONCILED_ACCEPTED' });
    else if (decision === 'ABANDON')
      update(row, 'CANCELLED', {
        providerErrorCode: 'HTTP_ABANDONED',
        providerErrorMessage: '已放弃此投递，远端结果仍未知'
      });
    else if (decision === 'RESUME_NOT_ACCEPTED') {
      // Only the development tenant has a local proof for its original, completed call.
      if (tenantId !== '102' || state !== seed || evidenceReference !== 'demo-proof-5102')
        throw new MockFailure('未受理证明与原调用不匹配');
      const current = resolve(binding.accountId);
      if (
        current.accountVersion !== binding.accountVersion ||
        current.profileId !== binding.profileId ||
        current.profileVersion !== binding.profileVersion
      )
        throw new MockFailure('回调账号或 HTTP 端点已变更，不能恢复原投递', 409);
      const job = submit(binding.deliveryId, state.mode);
      update(row, 'PENDING', { attempts: 0, asyncJobId: job.jobId });
      Object.assign(binding, generation(job.jobId, job.createdAt, binding.generation + 1));
      pending.set(job, state);
    } else if (decision !== 'CONTINUE_UNKNOWN') throw new MockFailure('核对结论无效');
    binding.versionNo = decision === 'RESUME_NOT_ACCEPTED' ? nextVersion(version) : version;
    actions.unshift({
      id: String(actions.length + 1),
      expectedVersion,
      actionKey,
      decision,
      evidenceReference,
      actorId: '1001',
      occurredAt: now()
    });
  }
  async function detail(id: string, command?: Fields) {
    const state = histories.get(id);
    if (!state) throw new MockFailure('尚未受理 HTTP 投递', 404);
    if (command) reconcile(state, command);
    const { binding, body, actions, attempts } = state;
    return {
      binding: {
        ...binding,
        bodyDigest: await checksum(encoder.encode(body).buffer),
        targetDigest: await framedDigest(new URL(binding.origin + binding.finalPath).href)
      },
      actions,
      attempts: await Promise.all(
        attempts.map(async (item) =>
          item.statusCode ? { ...item, resultDigest: await framedDigest('HTTP:' + item.statusCode) } : item
        )
      ),
      safeResumeAvailable: tenantId === '102' && state === seed
    };
  }
  return { accept, detail, settle };
}
