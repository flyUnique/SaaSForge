import { isPositiveInt32 } from '../../../packages/platform-console/src/shared/utils/int32';
import type {
  AiUseCaseDetail,
  AiPromptTemplateSnapshot,
  AiUseCaseSnapshot,
  CreateAiUseCasePayload
} from '../../../packages/platform-console/src/entities/ai/types';
import type { FileParseDebugTemplate } from '../../../packages/platform-console/src/entities/file-parsing/debugTypes';
import type { AiModelConfig } from '../../../packages/platform-console/src/entities/ai/modelTypes';
import { validSchemaObject, validTemperature } from '../../../packages/platform-console/src/features/ai/aiUseCaseRules';
import { decimalParts } from '../../../packages/platform-console/src/shared/utils/jsonNumber';
import { historyResult } from './history';
import { intelligenceAction, type PublicationAccess } from './intelligencePublication';
import { localToolSchema } from './parseToolSchema';
import {
  advance,
  MockFailure,
  nextRevision,
  parseExactCommand,
  record,
  type DemoRequest,
  type Fields
} from './runtime';
const now = () => new Date().toISOString();

function validateDraft(data: CreateAiUseCasePayload) {
  if (data.allowRawInput && !data.requiredSensitivePermission?.trim())
    throw new MockFailure('允许原文时必须声明敏感权限码');
  if (!data.systemPromptTemplate?.trim() || !data.userPromptTemplate?.trim())
    throw new MockFailure('请填写系统与用户提示词');
  if (!validTemperature(String(data.temperature ?? ''))) throw new MockFailure('temperature 必须介于 0 和 2');
  if (!isPositiveInt32(data.maxOutputTokens)) throw new MockFailure('最大输出 Token 必须为正整数');
  if (!validSchemaObject(data.variableSchemaJson) || !validSchemaObject(data.outputJsonSchema))
    throw new MockFailure('请输入 JSON 对象');
}

function snapshot(data: CreateAiUseCasePayload): AiUseCaseSnapshot {
  const { useCaseCode, executionMode, allowRawInput, requiredSensitivePermission, modelProfileCode } = data;
  return {
    useCaseCode,
    executionMode,
    allowRawInput,
    requiredSensitivePermission,
    modelProfileCode,
    enabled: true,
    activeTemplateVersion: 1,
    versionNo: '0',
    createdAt: now(),
    updatedAt: now()
  };
}

function draft(
  data: Omit<AiPromptTemplateSnapshot, 'status' | 'versionNo' | 'createdAt' | 'updatedAt' | 'templateVersion'>,
  templateVersion: number
): AiPromptTemplateSnapshot {
  const {
    systemPromptTemplate,
    userPromptTemplate,
    variableSchemaJson,
    outputJsonSchema,
    temperature,
    maxOutputTokens
  } = data;
  return {
    systemPromptTemplate,
    userPromptTemplate,
    variableSchemaJson,
    outputJsonSchema,
    temperature,
    maxOutputTokens,
    status: 'DRAFT',
    templateVersion,
    versionNo: '0',
    createdAt: now(),
    updatedAt: now()
  };
}

function modify(entry: AiPromptTemplateSnapshot | AiUseCaseSnapshot) {
  entry.versionNo = nextRevision(entry.versionNo);
  entry.updatedAt = now();
}
function activate(owner: AiUseCaseSnapshot, templates: AiPromptTemplateSnapshot[], next: AiPromptTemplateSnapshot) {
  if (next.status !== 'DRAFT') throw new MockFailure('仅可激活草稿');
  for (const item of templates) {
    if (item.status === 'ACTIVE') {
      item.status = 'RETIRED';
      modify(item);
    }
  }
  next.status = 'ACTIVE';
  modify(next);
  owner.activeTemplateVersion = next.templateVersion;
  modify(owner);
}
export { activate as activatePrompt, modify as modifyPrompt, draft as promptDraft };
export type PromptVersions = {
  owner?: AiUseCaseSnapshot;
  templates: AiPromptTemplateSnapshot[];
};

function promptContent(t: AiPromptTemplateSnapshot) {
  const { digits, power } = decimalParts(t.temperature);
  return {
    systemPromptTemplate: t.systemPromptTemplate,
    userPromptTemplate: t.userPromptTemplate,
    variableSchemaJson: parseExactCommand(t.variableSchemaJson),
    outputJsonSchema: parseExactCommand(t.outputJsonSchema),
    temperature: parseExactCommand(`{"value":${digits}e${power}}`).value,
    maxOutputTokens: t.maxOutputTokens
  };
}

export function createPromptCatalog(appId: string) {
  // Detail DTOs omit the row ID. Keep a separate, stable history ID across tenants
  // for each shared row, even if a tenant draft has the same ordinal.
  const ids = new WeakMap<AiPromptTemplateSnapshot | AiUseCaseSnapshot, string>();
  let next = 7100;
  function revisionId(row: AiPromptTemplateSnapshot | AiUseCaseSnapshot) {
    if (!ids.has(row)) ids.set(row, String(++next));
    return ids.get(row)!;
  }
  return {
    appId,
    revisionId,
    shared: new Map<string, PromptVersions>(),
    tenants: new Map<string, Map<string, PromptVersions>>()
  };
}

export function createPrompts(
  tenantId: string,
  profiles: () => AiModelConfig[],
  catalog: ReturnType<typeof createPromptCatalog>,
  canPublish: PublicationAccess
) {
  const { appId, shared: appCases, tenants } = catalog;
  const tenantCases = tenants.get(tenantId) ?? new Map<string, PromptVersions>();
  function detail(useCaseCode: string): AiUseCaseDetail {
    const shared = appCases.get(useCaseCode);
    const tenant = tenantCases.get(useCaseCode);
    return {
      useCaseCode,
      sharedUseCase: shared?.owner,
      sharedTemplates: shared?.templates ?? [],
      tenantUseCase: tenant?.owner,
      tenantTemplates: tenant?.templates ?? []
    };
  }
  function cases() {
    return [...new Set([...appCases.keys(), ...tenantCases.keys()])]
      .map(detail)
      .filter((item) => item.sharedUseCase || item.tenantUseCase);
  }
  function create(data: CreateAiUseCasePayload, seed = false) {
    const { useCaseCode, ownerScope } = data;
    const target = ownerScope === 'APP' ? appCases : tenantCases;
    const existing = target.get(useCaseCode);
    if (existing?.owner || existing?.templates.some((t) => t.templateVersion === 1))
      throw new MockFailure('用例编码已存在');
    validateDraft(data);
    if (!seed) record(profiles(), (m) => m.code === data.modelProfileCode);
    const owner = snapshot(data);
    const template = draft(data, 1);
    if (seed) activate(owner, [template], template);
    target.set(useCaseCode, { owner, templates: [template] });
    return detail(useCaseCode);
  }
  const sample: CreateAiUseCasePayload = {
    ownerScope: 'APP',
    useCaseCode: 'document-summary',
    executionMode: 'SYNC',
    allowRawInput: false,
    modelProfileCode: 'structured',
    systemPromptTemplate: '核对提供的文档，仅提取文档中的信息。',
    userPromptTemplate: '提取文档摘要和发起部门。',
    variableSchemaJson: '{"type":"object"}',
    outputJsonSchema: '{"type":"object","properties":{"summary":{"type":"string"}}}',
    temperature: '0.2',
    maxOutputTokens: 2048
  };
  if (!appCases.has(sample.useCaseCode)) create(sample, true);
  if (!tenants.has(tenantId)) {
    tenants.set(tenantId, tenantCases);
    create(
      {
        ...sample,
        ownerScope: 'TENANT',
        useCaseCode: 'task-review',
        systemPromptTemplate: '提取任务的跟进人和截止时间。',
        executionMode: 'ASYNC',
        modelProfileCode: 'balanced'
      },
      true
    );
  }
  // File parsing offers only executable, app-shared image prompts. Version
  // refers to the use case revision, not the active template's ordinal.
  function extractionProfiles() {
    const models = profiles();
    return cases().flatMap(({ sharedUseCase: owner, sharedTemplates }) => {
      if (!owner?.enabled || owner.executionMode !== 'SYNC') return [];
      const template = sharedTemplates.find(
        (item) => item.templateVersion === owner.activeTemplateVersion && item.status === 'ACTIVE'
      );
      const model = models.find((item) => item.code === owner.modelProfileCode);
      if (!template || !model?.inputModalities.includes('IMAGE') || template.maxOutputTokens > model.maxOutputTokens)
        return [];
      let variablesSchema: Fields;
      try {
        variablesSchema = localToolSchema(parseExactCommand(template.variableSchemaJson), '模板变量结构');
      } catch (error) {
        if (error instanceof MockFailure) return [];
        throw error;
      }
      const properties = variablesSchema.properties as Fields | undefined;
      if (properties) {
        delete properties.page;
        delete properties.outputSchema;
      }
      if (Array.isArray(variablesSchema.required)) {
        variablesSchema.required = variablesSchema.required.filter((key) => key !== 'page' && key !== 'outputSchema');
      }
      return [{ code: owner.useCaseCode, version: owner.versionNo, variablesSchema }];
    });
  }
  // Golden can pin a retired native revision. Unpinned requests use the effective
  // active template and the current tenant's model association.
  function debugTemplate(code: string, choice?: FileParseDebugTemplate) {
    const item = detail(code);
    const owner = item.tenantUseCase ?? item.sharedUseCase;
    const model = profiles().find((row) => row.code === owner?.modelProfileCode);
    if (!owner?.enabled || owner.executionMode !== 'SYNC' || !model?.enabled) return;
    const active = (row: AiPromptTemplateSnapshot) =>
      row.templateVersion === owner.activeTemplateVersion && row.status === 'ACTIVE';
    const rows = choice?.metadataScope === 'TENANT' ? item.tenantTemplates : item.sharedTemplates;
    const template = choice
      ? rows.find((row) => catalog.revisionId(row) === choice.templateId)
      : (item.tenantTemplates.find(active) ?? item.sharedTemplates.find(active));
    if (!template || template.status === 'DRAFT') return;
    return {
      useCaseCode: code,
      version: owner.versionNo,
      model,
      templateId: catalog.revisionId(template),
      metadataScope: item.tenantTemplates.includes(template) ? 'TENANT' : 'APP'
    };
  }

  function handle(request: DemoRequest) {
    const { path, params, method, body } = request;
    const [, root, , code, action, ordinal] = path.split('/');
    const data = body as CreateAiUseCasePayload;
    if (!code)
      return method === 'POST'
        ? create(data)
        : cases()
            .map((item) => ({
              ...(item.tenantUseCase ?? item.sharedUseCase),
              scope: item.tenantUseCase ? 'TENANT_OVERRIDE' : 'APP_SHARED',
              hasTenantOverride: !!item.tenantUseCase
            }))
            .sort((a, b) => a.useCaseCode!.localeCompare(b.useCaseCode!));
    const item = record(cases(), (c) => c.useCaseCode === decodeURIComponent(code));
    if (!action) return item;
    if (action === 'tenant-override' && method === 'POST') {
      if (!item.sharedUseCase || item.tenantUseCase) throw new MockFailure('该用例不能新建租户覆盖');
      const source = record(item.sharedTemplates, (t) => t.status === 'ACTIVE');
      item.tenantUseCase = { ...item.sharedUseCase, versionNo: '0', updatedAt: now(), createdAt: now() };
      item.tenantTemplates.unshift(draft(source, (item.tenantTemplates[0]?.templateVersion ?? 0) + 1));
      tenantCases.set(item.useCaseCode, { owner: item.tenantUseCase, templates: item.tenantTemplates });
      return item;
    }
    const shared = action.startsWith('shared-') || params.get('metadataScope') === 'APP';
    const owner = shared ? item.sharedUseCase : item.tenantUseCase;
    const templates = shared ? item.sharedTemplates : item.tenantTemplates;
    if (!owner) throw new MockFailure('未找到对应作用域的用例', 404);
    if (root === 'metadata-changes') {
      return historyResult(
        request,
        () =>
          templates.map((t) => {
            const id = catalog.revisionId(t);
            return {
              id,
              native: true,
              revisionNo: t.templateVersion,
              versionNo: id + ':' + t.versionNo,
              status: t.status,
              effective: owner.enabled && t.status === 'ACTIVE' && owner.activeTemplateVersion === t.templateVersion,
              changedAt: t.updatedAt,
              snapshot: promptContent(t),
              actions: intelligenceAction(
                'PUBLISH',
                '发布提示词',
                canPublish('ai:use-case:publish', shared),
                t.status === 'DRAFT'
              ),
              apply: () => activate(owner, templates, t)
            };
          }),
        shared ? { scope: 'APP', appId } : { scope: 'TENANT', appId, tenantId }
      );
    }
    if (body.expectedUseCaseVersionNo != null) advance(owner.versionNo, body.expectedUseCaseVersionNo);
    if (action === 'tenant-override' && method === 'DELETE') {
      item.tenantTemplates = templates.filter((t) => t.status !== 'DRAFT');
      for (const t of item.tenantTemplates)
        if (t.status === 'ACTIVE') {
          t.status = 'RETIRED';
          modify(t);
        }
      tenantCases.set(item.useCaseCode, { templates: item.tenantTemplates });
      return null;
    }
    if (action === 'enable' || action === 'disable') {
      owner.enabled = action === 'enable';
      modify(owner);
    } else if (action === 'model-profile') {
      record(profiles(), (m) => m.code === data.modelProfileCode);
      owner.modelProfileCode = data.modelProfileCode;
      modify(owner);
    } else if (action.endsWith('draft')) {
      const current = templates.find((t) => t.status === 'DRAFT');
      if (method === 'POST') {
        if (current) throw new MockFailure('已存在草稿');
        const source = record(templates, (t) => t.status === 'ACTIVE');
        templates.unshift(draft(source, templates[0].templateVersion + 1));
      } else {
        if (!current) throw new MockFailure('草稿已变化');
        advance(current.versionNo, body.expectedTemplateVersionNo);
        validateDraft(data);
        record(profiles(), (m) => m.code === data.modelProfileCode);
        Object.assign(owner, snapshot({ ...data, useCaseCode: item.useCaseCode }), {
          createdAt: owner.createdAt,
          enabled: owner.enabled,
          versionNo: owner.versionNo,
          activeTemplateVersion: owner.activeTemplateVersion
        });
        Object.assign(current, draft(data, current.templateVersion), {
          createdAt: current.createdAt,
          versionNo: current.versionNo
        });
        modify(owner);
        modify(current);
      }
    } else if (action.endsWith('templates')) {
      const target = record(templates, (t) => t.templateVersion === Number(ordinal));
      advance(target.versionNo, body.expectedTemplateVersionNo);
      activate(owner, templates, target);
    } else return;
    return item;
  }
  function versions(scope: string) {
    if (scope === 'APP') return appCases;
    if (scope === 'TENANT') return tenantCases;
    throw new MockFailure('请选择应用共享或当前租户');
  }
  return { handle, extractionProfiles, debugTemplate, versions, revisionId: catalog.revisionId, appId };
}

export type ExtractionProfiles = ReturnType<typeof createPrompts>['extractionProfiles'];
