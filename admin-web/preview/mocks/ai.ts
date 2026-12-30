import { createModelBindings } from './modelBindings';
import { isPositiveInt32 } from '../../../packages/platform-console/src/shared/utils/int32';
import {
  advance,
  keywordMatches,
  matchesFields,
  MockFailure,
  pageOf,
  record,
  withinRange,
  type DemoRequest,
  type Fields
} from './runtime';
import { demoAdminUserId } from './tenants';
import type { PublicationAccess } from './intelligencePublication';
import { createPromptCatalog, createPrompts } from './aiPrompts';
import type { AiManagedModel, AiModelConfig } from '../../../packages/platform-console/src/entities/ai/modelTypes';

const now = () => new Date().toISOString();
function config(code: string, modelName: string, image = false): AiModelConfig {
  return {
    code,
    modelName,
    inputModalities: image ? ['TEXT', 'IMAGE'] : ['TEXT'],
    enabled: true,
    maxInputTokens: 64000,
    maxOutputTokens: 8192,
    imageInputTokenReserve: 1024,
    audioInputTokenReserve: 1024
  };
}

function calls() {
  const invocations = Array.from({ length: 31 }, (_, i) => {
    const invocationId = String(3100 - i);
    const createdAt = new Date(Date.now() - i * 420000).toISOString();
    const agent = i % 3 === 1;
    const status = i === 2 ? 'RUNNING' : i === 4 ? 'PENDING' : i % 4 === 1 ? 'FAILED' : 'SUCCEEDED';
    const success = status === 'SUCCEEDED',
      done = success || status === 'FAILED';
    const providerRequestId = 'demo-' + invocationId;
    const providerErrorCode = status === 'FAILED' ? 'RATE_LIMITED' : null;
    const resultSummaryPayload = JSON.stringify({ inputTokens: 156, outputTokens: success ? 62 : 0 });
    const invocation = {
      invocationId,
      invocationType: agent ? 'AGENT_MODEL_TURN' : 'STRUCTURED_USE_CASE',
      useCaseCode: agent ? undefined : 'document-summary',
      bizType: agent ? 'AGENT_RUN' : 'DOCUMENT',
      bizId: (agent ? 'RUN-' : 'DOC-') + invocationId,
      templateVersion: agent ? undefined : 1,
      providerCode: 'gateway',
      modelName: agent ? 'demo-chat' : 'demo-document',
      providerRequestId,
      providerErrorCode,
      resultSummaryPayload,
      status,
      attemptCount: status === 'PENDING' ? 0 : 1,
      createdAt,
      completedAt: done ? createdAt : null,
      updatedAt: createdAt
    };
    const attempts = invocation.attemptCount
      ? [
          {
            attemptId: invocationId + '1',
            attemptNo: 1,
            status,
            providerRequestId,
            safeErrorCode: providerErrorCode,
            summaryPayload: resultSummaryPayload,
            startedAt: createdAt,
            finishedAt: done ? createdAt : null,
            durationMillis: '327'
          }
        ]
      : [];
    return { invocation, attempts };
  });
  const previews = new Map<string, { request: string; result: string }>();
  function trace(bizId: string, request: unknown, result: unknown, useCaseCode?: string, modelName = 'demo-chat') {
    const invocationId = String(3101 + previews.size);
    const at = now();
    const providerRequestId = 'demo-' + invocationId;
    const summary = JSON.stringify({ inputTokens: 128, outputTokens: 58 });
    const invocation = {
      invocationId,
      invocationType: useCaseCode ? 'STRUCTURED_USE_CASE' : 'AGENT_MODEL_TURN',
      useCaseCode,
      bizType: useCaseCode ? 'AGENT_DEFINITION' : 'AGENT_RUN',
      bizId,
      templateVersion: useCaseCode ? 1 : undefined,
      providerCode: 'gateway',
      modelName,
      providerRequestId,
      providerErrorCode: null,
      resultSummaryPayload: summary,
      status: 'SUCCEEDED',
      attemptCount: 1,
      createdAt: at,
      completedAt: at,
      updatedAt: at
    };
    invocations.unshift({
      invocation,
      attempts: [
        {
          attemptId: invocationId + '1',
          attemptNo: 1,
          status: 'SUCCEEDED',
          providerRequestId,
          safeErrorCode: null,
          summaryPayload: summary,
          startedAt: at,
          finishedAt: at,
          durationMillis: '327'
        }
      ]
    });
    previews.set(invocationId, { request: JSON.stringify(request), result: JSON.stringify(result) });
    return invocationId;
  }
  function handle({ params, path }: DemoRequest) {
    const [, , , id, action] = path.split('/');
    if (!id)
      return pageOf(
        invocations
          .map((row) => row.invocation)
          .filter(
            (row) =>
              matchesFields(params, row, [
                'status',
                'invocationType',
                'providerCode',
                'modelName',
                'bizType',
                'bizId'
              ]) && withinRange(params, row.createdAt)
          ),
        params
      );
    const { invocation, attempts } = record(invocations, (item) => item.invocation.invocationId === id);
    if (!action) {
      const payload = previews.get(id);
      if (payload) return { ...invocation, requestStatus: 'AVAILABLE', ...payload };
      const request = JSON.stringify({
        model: invocation.modelName,
        messages: [{ role: 'user', content: '请核对资料提交确认单并提取部门' }]
      });
      return {
        ...invocation,
        requestStatus: 'AVAILABLE',
        request,
        result: invocation.status === 'SUCCEEDED' ? JSON.stringify({ department: '运营组' }) : null
      };
    }
    if (action === 'debug')
      return {
        invocation,
        contextSnapshotPayload: JSON.stringify({ bizType: invocation.bizType, bizId: invocation.bizId }),
        attempts
      };
  }
  return { handle, trace };
}

export function createModelGateway() {
  const gateway = [config('demo-general', 'demo-general')];
  for (const family of ['chat', 'extract', 'reason', 'translate', 'vision', 'summarize', 'classify']) {
    for (const tier of ['compact', 'standard', 'pro']) {
      const name = 'gateway-' + family + '-' + tier;
      gateway.push(config(name, name, family === 'vision'));
    }
  }
  return gateway;
}

export function createAiCatalog(appId: string, gateway: AiModelConfig[]) {
  const deployment = [config('balanced', 'demo-chat'), config('compact', 'demo-small')];
  const upstream = [...gateway, config('demo-analysis', 'demo-analysis'), config('demo-vision', 'demo-vision', true)];
  const byCode = (a: AiModelConfig, b: AiModelConfig) => a.code.localeCompare(b.code);
  const models: AiManagedModel[] = [];
  const revisions: Fields[] = [];
  function store(data: AiModelConfig, action: string, target?: AiManagedModel, at = now()) {
    if (
      ![data.maxInputTokens, data.maxOutputTokens, data.imageInputTokenReserve, data.audioInputTokenReserve].every(
        isPositiveInt32
      )
    )
      throw new MockFailure('模型 Token 限额和预留值必须为正整数');
    const row = {
      ...data,
      createdAt: target?.createdAt ?? at,
      updatedAt: at,
      versionNo: String(Number(target?.versionNo ?? 0) + 1)
    };
    if (target) Object.assign(target, row);
    else models.push(row);
    revisions.unshift({ ...row, action, actorId: demoAdminUserId, occurredAt: at });
    return target ?? row;
  }
  store(config('balanced', 'demo-chat'), 'CREATE');
  store(config('structured', 'demo-document', true), 'CREATE');
  const tiers = ['small', 'standard', 'large', 'pro'];
  const families = ['summary', 'document', 'translate', 'tagging', 'archive'];
  for (let i = 0; i < 19; i++) {
    const name = families[Math.floor(i / tiers.length)] + '-' + tiers[i % tiers.length];
    store(config('workspace-' + String(i + 1).padStart(2, '0'), name, name.startsWith('document-')), 'CREATE');
  }
  let archive: AiManagedModel | undefined;
  const currentTime = Date.now();
  for (let version = 1; version <= 22; version++) {
    const updatedAt = new Date(currentTime - (23 - version) * 3600000).toISOString();
    archive = store(
      config('workspace-20', 'archive-reader-v' + version, true),
      version === 1 ? 'CREATE' : 'UPDATE',
      archive,
      updatedAt
    );
  }
  function profiles() {
    // Resolve each code once. A disabled App configuration also hides its default.
    const effective = new Map([...gateway, ...deployment, ...models].map((row) => [row.code, row]));
    return [...effective.values()]
      .filter((row) => row.enabled)
      .sort(byCode)
      .map((row) => ({ ...row, providerCode: 'gateway' }));
  }
  function handle(request: DemoRequest) {
    const { params, path, body, method } = request;
    const matches = (model: AiModelConfig) => keywordMatches(params, [model.code, model.modelName], 'search');
    if (path === '/ai/model-profiles' || path === '/agent-model-profiles')
      return pageOf(profiles().filter(matches), params);
    if (!path.startsWith('/ai/models')) return;
    const [, , , key, action] = path.split('/');
    if (key === 'deployment-defaults') return deployment;
    if (key === 'gateway') {
      if (!action) return pageOf([...gateway].sort(byCode), params);
      const missing = upstream.filter((d) => !gateway.some((m) => m.code === d.code));
      gateway.push(...missing);
      return { imported: missing.length, skipped: upstream.length - missing.length };
    }
    if (!key) {
      if (method === 'GET') return pageOf(models.filter(matches).sort(byCode), params);
      if (models.some((m) => m.code === body.code)) throw new MockFailure('模型编码已存在');
      return store(body as AiModelConfig, 'CREATE');
    }
    const current = record(models, (m) => m.code === decodeURIComponent(key));
    if (action === 'revisions')
      return pageOf(
        revisions.filter((r) => r.code === current.code),
        params
      );
    advance(current.versionNo, body.expectedVersionNo);
    const updated = action ? { ...current, enabled: action === 'enable' } : { ...current, ...body };
    return store(updated, action?.toUpperCase() ?? 'UPDATE', current);
  }
  return { handle, profiles, appId, prompts: createPromptCatalog(appId) };
}

export function createAi(tenantId: string, catalog: ReturnType<typeof createAiCatalog>, canPublish: PublicationAccess) {
  const prompts = createPrompts(tenantId, catalog.profiles, catalog.prompts, canPublish);
  const invocations = calls();
  function handle(request: DemoRequest) {
    const { path } = request;
    if (path.startsWith('/ai/invocations')) return invocations.handle(request);
    if (path.startsWith('/ai/use-cases') || path.startsWith('/metadata-changes/AI_PROMPT/'))
      return prompts.handle(request);
    return catalog.handle(request);
  }
  return {
    handle,
    prompts,
    profiles: catalog.profiles,
    modelBindings: createModelBindings(catalog.appId, catalog.profiles, canPublish),
    trace: invocations.trace,
    extractionProfiles: prompts.extractionProfiles,
    debugTemplate: prompts.debugTemplate
  };
}
