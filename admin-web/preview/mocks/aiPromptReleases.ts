import type {
  AiPromptTemplateSnapshot,
  AiUseCaseSnapshot
} from '../../../packages/platform-console/src/entities/ai/types';
import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { createAi } from './ai';
import { activatePrompt, modifyPrompt, promptDraft, type PromptVersions } from './aiPrompts';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort, ReleaseSnapshot } from './portableResources';
import { releasePermissions } from './releasePermissions';
import { MockFailure, record } from './runtime';
import type { PermissionCatalog } from './security';

const type = 'AI_PROMPT';
function config({
  useCaseCode,
  executionMode,
  allowRawInput,
  requiredSensitivePermission,
  modelProfileCode,
  enabled
}: AiUseCaseSnapshot) {
  return { useCaseCode, executionMode, allowRawInput, requiredSensitivePermission, modelProfileCode, enabled };
}
function body({
  systemPromptTemplate,
  userPromptTemplate,
  variableSchemaJson,
  outputJsonSchema,
  temperature,
  maxOutputTokens
}: AiPromptTemplateSnapshot) {
  return {
    systemPromptTemplate,
    userPromptTemplate,
    variableSchemaJson,
    outputJsonSchema,
    temperature,
    maxOutputTokens
  };
}
type Config = ReturnType<typeof config>;
type Body = ReturnType<typeof body>;
function equivalent(a: Body, b: Body) {
  const canonical = (p: Body) =>
    JSON.stringify({
      ...p,
      variableSchemaJson: canonicalJsonSource(p.variableSchemaJson),
      outputJsonSchema: canonicalJsonSource(p.outputJsonSchema),
      temperature: canonicalJsonSource(p.temperature)
    });
  return canonical(a) === canonical(b);
}

export function createPromptReleases(
  { prompts, modelBindings: models }: ReturnType<typeof createAi>,
  permissions: PermissionCatalog,
  canPublish: PublicationAccess
): ReleasePort {
  const iam = releasePermissions(permissions, prompts.appId);
  const can = (scope: string, action: string) => canPublish('ai:use-case:' + action, scope === 'APP');
  const sources: ReleasePort['sources'] = (_, scope) => {
    if (!can(scope, 'read')) return [];
    return [...prompts.versions(scope)].flatMap(([code, { owner, templates }]) =>
      owner
        ? [
            {
              id: prompts.revisionId(owner),
              code,
              label: code,
              versions: templates.map((t) => ({
                id: prompts.revisionId(t),
                revision: String(t.templateVersion),
                lifecycle: t.status
              }))
            }
          ]
        : []
    );
  };
  const exportVersion: ReleasePort['exportVersion'] = (root) => {
    const { metadataScope: scope, resourceCode: code, localVersionId } = root;
    if (!can(scope, 'publish') || !can(scope, 'read')) throw new MockFailure('缺少提示词发布权限', 403);
    const item = prompts.versions(scope).get(code);
    if (!item?.owner) throw new MockFailure('用例已移除', 409);
    const target = record(
      item.templates,
      (t) => prompts.revisionId(t) === localVersionId && (t.status === 'ACTIVE' || t.status === 'RETIRED')
    );
    // Prompt versions are immutable. Configuration comes from the use case at export time.
    const { requiredSensitivePermission, modelProfileCode, ...definition } = config(item.owner);
    const requirements: NonNullable<ReleaseSnapshot['requirements']> = [
      models.requirement('ai.model', modelProfileCode, ['MULTI_MESSAGE'], target.maxOutputTokens)
    ];
    if (requiredSensitivePermission)
      requirements.push(iam.requirement(requiredSensitivePermission, 'ai.sensitive.permission'));
    return {
      version: String(target.templateVersion),
      requirements,
      payloadJson: JSON.stringify({
        ...definition,
        prompt: body(target),
        needsPermission: !!requiredSensitivePermission
      })
    };
  };
  function inspect({ key }: ArtifactRef) {
    const { metadataScope: scope, resourceCode: code } = key;
    const versions = prompts.versions(scope);
    const item: PromptVersions = versions.get(code) ?? { templates: [] };
    const { owner } = item;
    const selected = (row: AiPromptTemplateSnapshot) =>
      row.status === 'ACTIVE' && row.templateVersion === owner?.activeTemplateVersion;
    const current =
      item.templates.find(selected) ??
      (scope === 'TENANT' ? prompts.versions('APP').get(code)?.templates.find(selected) : undefined);
    return { scope, code, versions, item, owner, current };
  }
  function local(ref: ArtifactRef) {
    const { item, owner, current } = inspect(ref);
    if (!owner) return;
    return {
      id: prompts.revisionId(owner),
      versionId: current && prompts.revisionId(current),
      state: JSON.stringify({
        enabled: owner.enabled,
        version: owner.versionNo,
        selected: current && prompts.revisionId(current),
        model: models.profileFor(owner.modelProfileCode),
        history: item.templates.map((t) => [prompts.revisionId(t), t.versionNo, t.status])
      })
    };
  }
  function validate(scope: string, configuration: Config, prompt?: Body) {
    if (!can(scope, 'read') || !can(scope, 'publish')) throw new MockFailure('缺少提示词发布权限', 403);
    if (
      configuration.allowRawInput &&
      (!configuration.requiredSensitivePermission || !canPublish(configuration.requiredSensitivePermission, false))
    )
      throw new MockFailure('缺少用例所需的敏感信息权限', 403);
    const model = models.profileFor(configuration.modelProfileCode);
    if (prompt && model.maxOutputTokens < prompt.maxOutputTokens)
      throw new MockFailure('模型输出额度低于提示词要求', 409);
    return JSON.stringify(model);
  }
  const publication: ReleasePort['publication'] = (ref, input, bindings) => {
    const { scope, code, versions, item, owner, current } = inspect(ref);
    const { prompt, needsPermission, ...values } = JSON.parse(input);
    if (values.useCaseCode !== code) throw new MockFailure('目标用例编码不一致', 409);
    const model = record(bindings, (row) => row.kind === 'MODEL_PROFILE');
    const target: Config = {
      ...values,
      modelProfileCode: String(model.code),
      requiredSensitivePermission: needsPermission
        ? String(record(bindings, (b) => b.kind === 'PERMISSION').code)
        : undefined
    };
    validate(scope, target, prompt);
    const previous = owner && config(owner);
    const previousVersion = owner?.activeTemplateVersion;
    const previousBody = current && body(current);
    const modelBefore = previous && JSON.stringify(models.profileFor(previous.modelProfileCode));
    if (
      previous &&
      previousBody &&
      canonicalJsonSource(JSON.stringify(target)) === canonicalJsonSource(JSON.stringify(previous)) &&
      equivalent(prompt, previousBody)
    )
      return;
    const append = (configuration: Config, data: Body) => {
      const at = new Date().toISOString();
      if (!item.owner) {
        item.owner = { ...configuration, activeTemplateVersion: 1, versionNo: '0', createdAt: at, updatedAt: at };
        versions.set(code, item);
      } else Object.assign(item.owner, configuration);
      const row = promptDraft(data, Math.max(0, ...item.templates.map((t) => t.templateVersion)) + 1);
      item.templates.unshift(row);
      activatePrompt(item.owner, item.templates, row);
      return row;
    };
    return () => {
      const installed = append(target, prompt);
      return {
        versionId: prompts.revisionId(installed),
        verifyRestore() {
          if (previous && validate(scope, previous, previousBody) !== modelBefore)
            throw new MockFailure('原模型已变化，请重新核对配置', 409, 'METADATA_APPLICATION_HEAD_CHANGED');
          if (!can(scope, 'publish')) throw new MockFailure('缺少提示词发布权限', 403);
        },
        restore() {
          if (previous && previousBody) {
            append(previous, previousBody);
            return;
          }
          installed.status = 'RETIRED';
          modifyPrompt(installed);
          Object.assign(
            item.owner!,
            previous ? { ...previous, activeTemplateVersion: previousVersion } : { enabled: false }
          );
          modifyPrompt(item.owner!);
        }
      };
    };
  };
  return {
    types: [type],
    sources,
    exportVersion,
    local,
    publication,
    bindingCandidates: (req) => models.bindingCandidates(req) ?? iam.candidates(req)
  };
}
