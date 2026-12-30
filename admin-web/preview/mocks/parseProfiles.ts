import {
  fileParseStageCodes,
  type FileParseCapabilityCatalog
} from '../../../packages/platform-console/src/entities/file-parsing/types';
import {
  createDefaultDefinitionFormValue,
  defaultRoutePolicyCode,
  isFlowHost,
  NON_SKIPPABLE_STAGES,
  profileLimits,
  REQUIRED_STAGES
} from '../../../packages/platform-console/src/features/file-parsing/profile-editor/fileParseProfileEditorOptions';
import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import {
  advance,
  checksum,
  contentDigest,
  domainLong,
  MockFailure,
  nextRevision,
  objectValue,
  parseExactCommand,
  record,
  type DemoRequest,
  type Fields
} from './runtime';
import { historyResult } from './history';
import { previewFlow } from './parseStageFlow';
import { flowCatalog } from './parseTools';
import { checkToolInput } from './parseToolSchema';

const now = () => new Date().toISOString();
// DocumentMultimodalAiExtractProcessor.descriptor(), registered alongside the default extract processor.
const multimodal: FileParseCapabilityCatalog['processors'][number] = {
  stageCode: 'EXTRACT',
  processorCode: 'builtin.document-multimodal-ai-extract-v1',
  processorVersion: '1',
  allowedTargets: ['IN_PROCESS'],
  skippable: false,
  safeParameterSchema: {
    type: 'object',
    additionalProperties: false,
    required: ['aiUseCaseCode', 'outputSchema'],
    properties: {
      aiUseCaseCode: { type: 'string' },
      contextVariables: { type: 'object', additionalProperties: true },
      outputSchema: { type: 'object', additionalProperties: true }
    }
  }
};
const catalog: FileParseCapabilityCatalog = {
  businessHandlers: [{ handlerCode: 'generic-file-parse' }, { handlerCode: 'file-parsing.demo-batch-v1' }],
  processors: [
    ...fileParseStageCodes.flatMap((stageCode) =>
      ['builtin', 'flow'].map((prefix) => ({
        stageCode,
        processorCode: prefix + '.' + stageCode.toLowerCase().replace(/_/g, '-'),
        processorVersion: '1',
        allowedTargets: ['IN_PROCESS'] as ['IN_PROCESS'],
        skippable: prefix !== 'flow' && !NON_SKIPPABLE_STAGES.has(stageCode),
        safeParameterSchema:
          prefix === 'flow'
            ? {
                type: 'object',
                properties: { flow: { type: 'object' }, contract: { type: 'object' } },
                required: ['flow'],
                additionalProperties: false
              }
            : { type: 'object', properties: {}, additionalProperties: true }
      }))
    ),
    multimodal
  ],
  routePolicies: [{ policyCode: defaultRoutePolicyCode() }, { policyCode: 'sandbox-only-v1' }],
  contentTypes: ['application/pdf', 'image/jpeg', 'image/png', 'image/webp']
};
export const demoCode = 'demo-batch-document';
type Version = Fields & {
  profileVersionId: string;
  profileId: string;
  profileCode: string;
  contentHash: string;
  versionNo: number;
  rowVersionNo: string;
  status: string;
  stageConfig: Fields[];
};
export type Profile = {
  profileId: string;
  profileCode: string;
  displayName: string;
  businessHandlerCode: string;
  rowVersionNo: string;
  status: string;
  summaryColumns: Fields[];
  currentVersionId?: string;
  currentVersion?: Version;
  draftVersion?: Version;
  versions: Version[];
};
function validateLimits(data: Fields) {
  const input = objectValue(data.inputPolicy, '输入策略');
  const quality = objectValue(data.qualityPolicy, '质量策略');
  const review = objectValue(data.reviewPolicy, '审核策略');
  const retention = objectValue(data.retentionPolicy, '留存策略');
  function check(value: unknown, label: string, max: number, min = 1) {
    if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max)
      throw new MockFailure(`${label}必须是 ${min} 至 ${max} 的整数`);
  }
  check(domainLong(input.maxBytes), '最大文件字节数', profileLimits.maxBytes);
  check(input.maxPages, '最大页数', profileLimits.maxPages);
  check(domainLong(input.maxPixelsPerPage), '单页最大像素', profileLimits.maxPixelsPerPage);
  check(quality.minQualityScore, '最低质量分', profileLimits.maxQualityScore, 0);
  check(retention.intermediateDays, '中间产物保留天数', profileLimits.intermediateDays);
  if (review.required !== true) throw new MockFailure('必须开启人工审核');
  return input;
}
function profileDefinition(data: Fields) {
  const policy = validateLimits(data);
  return {
    stageConfig: data.stageConfig as Fields[],
    outputSchema: data.outputSchema,
    qualityPolicy: data.qualityPolicy,
    reviewPolicy: data.reviewPolicy,
    retentionPolicy: data.retentionPolicy,
    inputPolicy: {
      ...policy,
      allowedContentTypes: policy.allowedContentTypes as string[],
      maxBytes: String(policy.maxBytes),
      maxPixelsPerPage: String(policy.maxPixelsPerPage)
    }
  };
}
export function profileContent(profile: Profile, value: Fields) {
  const { profileCode, displayName, businessHandlerCode } = profile;
  const { stageConfig, inputPolicy, ...policies } = profileDefinition(value);
  return {
    profileCode,
    displayName,
    businessHandlerCode,
    inputPolicy: {
      ...inputPolicy,
      allowedContentTypes: [...inputPolicy.allowedContentTypes].sort(),
      maxBytes: domainLong(inputPolicy.maxBytes),
      maxPixelsPerPage: domainLong(inputPolicy.maxPixelsPerPage)
    },
    stages: stageConfig,
    ...policies
  };
}

function profileHash(appId: string, profile: Profile, versionNo: number, value: ReturnType<typeof profileDefinition>) {
  const snapshot = canonicalJsonValue({ appId: domainLong(appId), versionNo, ...profileContent(profile, value) });
  return checksum(new TextEncoder().encode(snapshot).buffer);
}
// Only this registered processor consumes a native AI template in the preview catalog.
export function extractionUseCase(stage: Fields) {
  if (
    stage.skipped ||
    stage.stageCode !== multimodal.stageCode ||
    stage.processorCode !== multimodal.processorCode ||
    stage.processorVersion !== multimodal.processorVersion
  )
    return;
  const parameters = objectValue(stage.safeParameters, '提取参数');
  checkToolInput(multimodal.safeParameterSchema, parameters, '提取参数');
  const code = parameters.aiUseCaseCode;
  if (typeof code !== 'string' || !code || code.trim() !== code || code.length > 200)
    throw new MockFailure('请填写有效的 AI 用例编码');
  return code;
}

function validateProcessors(stages: Fields[]) {
  for (const stage of stages) {
    extractionUseCase(stage);
    const code = fileParseStageCodes.find((item) => item === stage.stageCode);
    if (!code || !isFlowHost(code, String(stage.processorCode), String(stage.processorVersion))) continue;
    const params = stage.safeParameters as Fields;
    if (!params?.flow || Object.keys(params).some((key) => key !== 'flow' && key !== 'contract'))
      throw new MockFailure(code + ' 阶段的 Flow 或安全参数配置无效');
    previewFlow(flowCatalog, code, params.flow);
  }
}
function validate(draft: Pick<Version, 'stageConfig'> & Fields) {
  const errors: string[] = [];
  for (const code of REQUIRED_STAGES) {
    if (!draft.stageConfig.some((stage) => stage.stageCode === code && !stage.skipped))
      errors.push('缺少必需阶段 ' + code);
  }
  if (draft.stageConfig.reduce((sum, row) => sum + Number(row.weight), 0) !== 100)
    errors.push('阶段权重合计必须为 100');
  try {
    validateLimits(draft);
    validateProcessors(draft.stageConfig);
  } catch (error) {
    errors.push(error instanceof Error ? error.message : 'Flow 校验失败');
  }
  return { errors, valid: !errors.length };
}
export function createParseProfiles(appId: string) {
  const profiles: Profile[] = [];
  let seq = 300;
  const pendingHashes = new Map<Version, Promise<void>>();
  async function detail(item: Profile) {
    await Promise.all(item.versions.map((row) => pendingHashes.get(row)));
    return item;
  }
  function createVersion(item: Profile, data: Fields) {
    validateProcessors(data.stageConfig as Fields[]);
    const versionNo = (item.versions[0]?.versionNo ?? 0) + 1;
    const draft = {
      ...profileDefinition(data),
      profileVersionId: String(++seq),
      profileId: item.profileId,
      profileCode: item.profileCode,
      businessHandlerCode: item.businessHandlerCode,
      versionNo,
      rowVersionNo: '0',
      status: 'DRAFT',
      contentHash: '',
      updatedAt: now()
    };
    pendingHashes.set(
      draft,
      profileHash(appId, item, versionNo, draft).then((hash) => {
        draft.contentHash = hash;
        pendingHashes.delete(draft);
      })
    );
    item.versions.unshift(draft);
    return draft;
  }
  function createDraft(item: Profile, data: Fields) {
    item.draftVersion = createVersion(item, data);
  }
  function publish(item: Profile, draft: Version) {
    if (draft !== item.draftVersion) throw new MockFailure('请先建立草稿');
    const result = validate(draft);
    if (!result.valid) throw new MockFailure(result.errors[0]);
    delete item.draftVersion;
    return activate(item, draft);
  }
  function activate(item: Profile, draft: Version) {
    draft.rowVersionNo = nextRevision(draft.rowVersionNo);
    draft.updatedAt = now();
    draft.status = 'PUBLISHED';
    item.currentVersion = draft;
    item.currentVersionId = draft.profileVersionId;
    item.status = 'ACTIVE';
    item.rowVersionNo = nextRevision(item.rowVersionNo);
    return item;
  }
  function create(data: Fields, published = false) {
    if (profiles.some((item) => item.profileCode === data.profileCode))
      throw new MockFailure('方案编码已存在', 409, 'FILE_PARSE_PROFILE_CONFLICT');
    const item: Profile = {
      profileId: String(1 + profiles.length),
      profileCode: String(data.profileCode),
      displayName: String(data.displayName),
      businessHandlerCode: String(data.businessHandlerCode),
      rowVersionNo: '0',
      status: 'DRAFT',
      versions: [],
      summaryColumns: [
        { key: 'title', title: '文件名称', width: 178 },
        { key: 'documentType', title: '类型', width: 110 }
      ]
    };
    createDraft(item, data);
    if (published) publish(item, item.draftVersion!);
    profiles.push(item);
    return item;
  }
  const demo = create(
    {
      profileCode: demoCode,
      displayName: '批量文档解析',
      businessHandlerCode: 'file-parsing.demo-batch-v1',
      ...createDefaultDefinitionFormValue(catalog)
    },
    true
  );
  // Historical requests and the demo endpoint refer to the published v1 snapshot.
  const demoVersion = demo.currentVersion!;
  create({
    profileCode: 'file-review',
    displayName: '文件内容核对',
    businessHandlerCode: 'generic-file-parse',
    ...createDefaultDefinitionFormValue(catalog)
  });
  const get = (key: string) => record(profiles, (row) => row.profileCode === key || row.profileId === key);
  async function history(request: DemoRequest, item: Profile) {
    await detail(item);
    const historyRows = () =>
      item.versions.map((version) => {
        const draft = version === item.draftVersion && version.status === 'DRAFT';
        return {
          id: version.profileVersionId,
          revisionNo: version.versionNo,
          versionNo: [version.profileVersionId, version.rowVersionNo, version.contentHash].join(':'),
          native: true,
          changedAt: String(version.updatedAt),
          status: version.status,
          effective:
            item.status === 'ACTIVE' &&
            item.currentVersionId === version.profileVersionId &&
            version.status === 'PUBLISHED',
          snapshot: { businessHandlerCode: version.businessHandlerCode, ...profileDefinition(version) },
          actions: [
            { action: 'PUBLISH', label: '发布', available: draft, reason: draft ? undefined : '仅当前草稿可发布' }
          ],
          apply: () => publish(item, version)
        };
      });
    return historyResult(request, historyRows, { scope: 'APP', appId });
  }

  function handle(request: DemoRequest) {
    const { path, method, bodySource } = request;
    const [, , resource, key, action, operation, stageCode] = path.split('/');
    if (path === '/file-parsing/catalog') return catalog;
    if (path === '/file-parsing/debug/demo-profile')
      return {
        profileCode: demo.profileCode,
        displayName: demo.displayName,
        businessHandlerCode: demo.businessHandlerCode,
        versionNo: demoVersion.versionNo,
        profileVersionId: demoVersion.profileVersionId,
        status: demoVersion.status
      };
    if (resource !== 'profiles' && resource !== 'FILE_PARSE_PROFILE') return;
    const body = bodySource ? parseExactCommand(bodySource) : request.body;
    if (!key) return method === 'POST' ? detail(create(body)) : profiles;
    const item = get(decodeURIComponent(key));
    if (resource === 'FILE_PARSE_PROFILE') return history(request, item);
    if (!action) return detail(item);
    if (action === 'enable' && !item.currentVersionId)
      throw new MockFailure('请先发布配置', 409, 'FILE_PARSE_PROFILE_NO_CURRENT_VERSION');
    if (action === 'enable' || action === 'disable') {
      item.rowVersionNo = advance(item.rowVersionNo, body.expectedVersionNo);
      item.status = action === 'enable' ? 'ACTIVE' : 'DISABLED';
      return item;
    }
    if (action !== 'draft') return;
    if (!operation && method === 'POST') {
      if (item.draftVersion) throw new MockFailure('已有未发布草稿', 409, 'FILE_PARSE_PROFILE_DRAFT_EXISTS');
      if (
        !item.currentVersion ||
        item.currentVersion.status !== 'PUBLISHED' ||
        item.currentVersionId !== item.currentVersion.profileVersionId
      )
        throw new MockFailure('请先发布配置', 409, 'FILE_PARSE_PROFILE_NO_CURRENT_VERSION');
      createDraft(item, item.currentVersion);
      return detail(item);
    }
    const draft = item.draftVersion;
    if (!draft) throw new MockFailure('草稿不存在', 409, 'FILE_PARSE_PROFILE_DRAFT_MISSING');
    if (operation === 'validate') return validate(draft);
    if (operation === 'tool-flows') {
      const definition = body.flow;
      const { stageContract, cost } = previewFlow(flowCatalog, stageCode, definition);
      return contentDigest({ stageCode, definition, cost }).then((digest) => ({
        profileVersionId: draft.profileVersionId,
        rowVersionNo: draft.rowVersionNo,
        preview: { plan: { definition, digest, cost }, stageContract }
      }));
    }
    if (operation === 'publish') {
      advance(draft.rowVersionNo, body.expectedVersionNo);
      return publish(item, draft);
    }
    if (method === 'PUT') {
      const saved = profileDefinition(body);
      validateProcessors(saved.stageConfig);
      return profileHash(appId, item, draft.versionNo, saved).then((contentHash) => {
        const rowVersionNo = advance(draft.rowVersionNo, body.expectedVersionNo);
        return Object.assign(draft, saved, { rowVersionNo, contentHash, updatedAt: now() });
      });
    }
  }
  // An installation appends its own publication alongside any authored draft.
  function preparePublication(item: Profile, data: Fields) {
    const parsed = profileDefinition(data);
    const result = validate(parsed);
    if (item.businessHandlerCode !== data.businessHandlerCode || item.profileCode !== data.profileCode)
      throw new MockFailure('文件解析配置身份或业务处理器已变化', 409);
    if (!result.valid) throw new MockFailure(result.errors[0]);
    const { displayName, status, currentVersion, currentVersionId } = item;
    return () => {
      item.displayName = String(data.displayName);
      const published = createVersion(item, parsed);
      activate(item, published);
      return {
        versionId: published.profileVersionId,
        verifyRestore() {
          if (item.currentVersion !== published || (currentVersion && currentVersion.status !== 'PUBLISHED'))
            throw new MockFailure('解析版本已变化', 409, 'METADATA_APPLICATION_HEAD_CHANGED');
          if (currentVersion && !validate(currentVersion).valid) throw new MockFailure('原解析版本已不可用', 409);
        },
        restore() {
          published.status = 'RETIRED';
          published.updatedAt = now();
          published.rowVersionNo = nextRevision(published.rowVersionNo);
          Object.assign(item, {
            displayName,
            status,
            currentVersion,
            currentVersionId,
            rowVersionNo: nextRevision(item.rowVersionNo)
          });
        }
      };
    };
  }
  return { appId, profiles, demoVersion, get, detail, preparePublication, handle };
}
