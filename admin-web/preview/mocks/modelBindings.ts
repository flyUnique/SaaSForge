import type { EnvironmentBindingCandidate } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { AiModelConfig } from '../../../packages/platform-console/src/entities/ai/modelTypes';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort } from './portableResources';
import { MockFailure } from './runtime';

type Profile = AiModelConfig & { versionNo?: string };
const kind = 'MODEL_PROFILE';
const capabilities = new Set(['MULTI_MESSAGE', 'NATIVE_TOOL_CALLING', 'STRUCTURED_OUTPUT', 'TOKEN_STREAMING']);

export function createModelBindings(appId: string, profiles: () => Profile[], canPublish: PublicationAccess) {
  function profileFor(code: unknown) {
    const model = profiles().find((p) => p.code === code);
    if (!model) throw new MockFailure('模型档案已停用或不存在', 409);
    return model;
  }
  function requirement(slot: string, code: unknown, required: string[], output?: number) {
    const model = profileFor(code);
    if (required.some((c) => !capabilities.has(c)) || (output != null && model.maxOutputTokens < output))
      throw new MockFailure('模型能力或输出额度与发布版本不匹配', 409);
    return {
      kind,
      slot,
      contract: {
        schemaVersion: 1,
        inputModalities: [...model.inputModalities].sort(),
        requiredCapabilities: [...new Set(required)].sort(),
        minimumInputTokens: model.maxInputTokens,
        minimumOutputTokens: output ?? model.maxOutputTokens
      }
    };
  }
  const bindingCandidates: NonNullable<ReleasePort['bindingCandidates']> = (req) => {
    if (req.kind !== kind) return;
    if (!canPublish('ai:use-case:read', false)) return [];
    const { inputModalities, requiredCapabilities, minimumInputTokens, minimumOutputTokens } = JSON.parse(
      req.contractJson
    );
    if (requiredCapabilities.some((c: string) => !capabilities.has(c))) return [];
    return profiles()
      .filter(
        (p) =>
          inputModalities.every((mode: Profile['inputModalities'][number]) => p.inputModalities.includes(mode)) &&
          p.maxInputTokens >= minimumInputTokens &&
          p.maxOutputTokens >= minimumOutputTokens
      )
      .map(({ code, modelName, versionNo }): EnvironmentBindingCandidate => {
        const version = versionNo ?? '1';
        return {
          value: {
            kind,
            code,
            version,
            owner: versionNo
              ? { scope: 'APP', appId, tenantId: null }
              : { scope: 'GLOBAL', appId: null, tenantId: null }
          },
          label: code + ' / ' + modelName,
          targetConfigRevision: version
        };
      });
  };
  return { profileFor, requirement, bindingCandidates };
}
