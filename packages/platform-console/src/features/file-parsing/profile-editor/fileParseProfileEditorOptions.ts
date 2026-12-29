import type {
  FileParseCapabilityCatalog,
  FileParseInputPolicy,
  FileParseJsonObject,
  FileParseProcessorOption,
  FileParseProfileVersion,
  FileParseQualityPolicy,
  FileParseRetentionPolicy,
  FileParseReviewPolicy,
  FileParseStageCode,
  FileParseStageDefinition
} from '../../../entities/file-parsing/types';
import { fileParseStageCodes } from '../../../entities/file-parsing/types';

/** FileParsingProperties hard ceilings. A deployment can enforce lower limits. */
export const profileLimits = {
  maxBytes: 50 * 1024 * 1024,
  maxPages: 200,
  maxPixelsPerPage: 40_000_000,
  maxQualityScore: 100,
  intermediateDays: 7
} as const;

export type FileParseProfileDefinitionFormValue = {
  inputPolicy: FileParseInputPolicy;
  stageConfig: FileParseStageDefinition[];
  outputSchema: FileParseJsonObject;
  qualityPolicy: FileParseQualityPolicy;
  reviewPolicy: FileParseReviewPolicy;
  retentionPolicy: FileParseRetentionPolicy;
};

export const REQUIRED_STAGES: ReadonlySet<FileParseStageCode> = new Set([
  'INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE'
]);

export const NON_SKIPPABLE_STAGES: ReadonlySet<FileParseStageCode> = new Set([
  ...REQUIRED_STAGES, 'NORMALIZE'
]);

export function isFlowHost(stageCode: FileParseStageCode, code: string, version: string): boolean {
  return version === '1' && code === `flow.${stageCode.toLowerCase().replace(/_/g, '-')}`;
}

export function stageLabel(stageCode: FileParseStageCode): string {
  const labels: Record<FileParseStageCode, string> = {
    INPUT_VALIDATE: '输入校验',
    PREPROCESS: '预处理',
    INITIALIZE: '上下文初始化',
    PREPARSE: '预解析',
    ROUTE: '路由',
    CLEAN: '清洗',
    MAP: '字段映射',
    AGGREGATE: '聚合',
    EXTRACT: '抽取',
    NORMALIZE: '归一化',
    BUSINESS_MATCH: '业务匹配',
    BUSINESS_VALIDATE: '业务校验',
    BUILD_CANDIDATE: '构建候选'
  };
  return labels[stageCode];
}

export function defaultRoutePolicyCode(): string {
  return 'local-only-v1';
}

/** 为任意已配置阶段分配整数百分比；跳过阶段为 0，启用阶段为正数。 */
export function allocateStageWeights(skippedFlags: readonly boolean[]): number[] {
  const activeCount = skippedFlags.filter((skipped) => !skipped).length;
  if (activeCount > 100) {
    throw new Error('启用阶段不能超过 100 个');
  }
  let remaining = activeCount ? 100 % activeCount : 0;
  return skippedFlags.map((skipped) => {
    if (skipped || !activeCount) return 0;
    const weight = Math.floor(100 / activeCount) + (remaining > 0 ? 1 : 0);
    remaining -= 1;
    return weight;
  });
}

export function withAutoAllocatedWeights<T extends { skipped: boolean; weight: number }>(
  stages: T[]
): T[] {
  const weights = allocateStageWeights(stages.map((stage) => stage.skipped));
  return stages.map((stage, index) => ({
    ...stage,
    weight: weights[index] ?? 0
  }));
}

export function processorKey(processorCode: string, processorVersion: string): string {
  return `${processorCode}@${processorVersion}`;
}

export function parseProcessorKey(value: string): { processorCode: string; processorVersion: string } | undefined {
  const separator = value.lastIndexOf('@');
  if (separator <= 0 || separator === value.length - 1) {
    return undefined;
  }
  return {
    processorCode: value.slice(0, separator),
    processorVersion: value.slice(separator + 1)
  };
}

export function processorsForStage(
  catalog: FileParseCapabilityCatalog | undefined,
  stageCode: FileParseStageCode
): FileParseProcessorOption[] {
  return (catalog?.processors ?? []).filter((processor) => processor.stageCode === stageCode);
}

export function contentTypeSelectOptions(
  catalog: FileParseCapabilityCatalog | undefined,
  currentValues: string[] = []
) {
  const registered = catalog?.contentTypes ?? [];
  const extras = currentValues.filter((item) => !registered.includes(item));
  return [...registered, ...extras].map((value) => ({ value, label: value }));
}

export function businessHandlerSelectOptions(
  catalog: FileParseCapabilityCatalog | undefined,
  currentValue?: string
) {
  const options = (catalog?.businessHandlers ?? []).map((handler) => ({
    value: handler.handlerCode,
    label: handler.handlerCode
  }));
  return withCurrentOption(options, currentValue);
}

export function routePolicySelectOptions(
  catalog: FileParseCapabilityCatalog | undefined,
  currentValue?: string
) {
  const options = (catalog?.routePolicies ?? []).map((policy) => ({
    value: policy.policyCode,
    label: policy.policyCode
  }));
  return withCurrentOption(options, currentValue);
}

export function processorSelectOptions(
  catalog: FileParseCapabilityCatalog | undefined,
  stageCode: FileParseStageCode,
  currentCode?: string,
  currentVersion?: string
) {
  const options = processorsForStage(catalog, stageCode).map((processor) => ({
    value: processorKey(processor.processorCode, processor.processorVersion),
    label: `${processor.processorCode}@${processor.processorVersion}`,
    skippable: processor.skippable
  }));
  if (currentCode && currentVersion) {
    return withCurrentOption(
      options.map((option) => ({ value: option.value, label: option.label })),
      processorKey(currentCode, currentVersion)
    ).map((option) => ({
      ...option,
      skippable: options.find((item) => item.value === option.value)?.skippable ?? false
    }));
  }
  return options;
}

export function findProcessorOption(
  catalog: FileParseCapabilityCatalog | undefined,
  stageCode: FileParseStageCode,
  processorCode: string,
  processorVersion: string
): FileParseProcessorOption | undefined {
  return processorsForStage(catalog, stageCode).find((processor) => (
    processor.processorCode === processorCode && processor.processorVersion === processorVersion
  ));
}

export function createStageDefinition(
  stageCode: FileParseStageCode,
  catalog?: FileParseCapabilityCatalog
): FileParseStageDefinition {
  const preferred = processorsForStage(catalog, stageCode)[0];
  const preferredRoute = defaultRoutePolicyCode();
  const route = preferred?.allowedTargets.includes('IN_PROCESS')
    ? catalog?.routePolicies.find((policy) => policy.policyCode === preferredRoute)
    : undefined;
  return {
    stageCode,
    processorCode: preferred?.processorCode ?? '',
    processorVersion: preferred?.processorVersion ?? '',
    routePolicyCode: route?.policyCode ?? '',
    weight: 0,
    skipped: false,
    safeParameters: {}
  };
}

export function createDefaultStageConfig(
  catalog?: FileParseCapabilityCatalog
): FileParseStageDefinition[] {
  return withAutoAllocatedWeights(fileParseStageCodes
    .filter((stageCode) => REQUIRED_STAGES.has(stageCode))
    .map((stageCode) => createStageDefinition(stageCode, catalog)));
}

export function createDefaultDefinitionFormValue(
  catalog?: FileParseCapabilityCatalog
): FileParseProfileDefinitionFormValue {
  const contentTypes = catalog?.contentTypes?.length
    ? [...catalog.contentTypes]
    : ['application/pdf', 'image/jpeg', 'image/png', 'image/webp'];
  return {
    inputPolicy: {
      allowedContentTypes: contentTypes,
      maxBytes: 10_485_760,
      maxPages: 20,
      maxPixelsPerPage: 25_000_000
    },
    stageConfig: createDefaultStageConfig(catalog),
    outputSchema: {
      type: 'object',
      additionalProperties: true
    },
    qualityPolicy: {
      minQualityScore: 70
    },
    reviewPolicy: {
      required: true
    },
    retentionPolicy: {
      intermediateDays: profileLimits.intermediateDays
    }
  };
}

export function definitionFormValueFromVersion(
  version?: FileParseProfileVersion
): FileParseProfileDefinitionFormValue {
  if (!version) {
    return createDefaultDefinitionFormValue();
  }
  return {
    inputPolicy: {
      allowedContentTypes: [...version.inputPolicy.allowedContentTypes],
      maxBytes: version.inputPolicy.maxBytes,
      maxPages: version.inputPolicy.maxPages,
      maxPixelsPerPage: version.inputPolicy.maxPixelsPerPage
    },
    stageConfig: normalizeStageConfig(version.stageConfig),
    outputSchema: { ...version.outputSchema },
    qualityPolicy: { ...version.qualityPolicy },
    reviewPolicy: { ...version.reviewPolicy },
    retentionPolicy: { intermediateDays: version.retentionPolicy.intermediateDays }
  };
}

export function normalizeStageConfig(stages: FileParseStageDefinition[]): FileParseStageDefinition[] {
  const seen = new Set<FileParseStageCode>();
  return stages.map((stage) => {
    if (seen.has(stage.stageCode)) throw new Error(`阶段重复：${stage.stageCode}`);
    seen.add(stage.stageCode);
    return { ...stage, safeParameters: { ...stage.safeParameters } };
  });
}

export function stageWeightTotal(stages: FileParseStageDefinition[]): number {
  return stages.reduce((sum, stage) => sum + (Number.isFinite(stage.weight) ? stage.weight : 0), 0);
}

export function bytesToMb(bytes: number): number {
  const mb = bytes / (1024 * 1024);
  const display = Math.round(mb * 100) / 100;
  return mbToBytes(display) === bytes ? display : mb;
}

export function mbToBytes(mb: number): number {
  return Math.round(mb * 1024 * 1024);
}

function withCurrentOption(
  options: Array<{ value: string; label: string }>,
  current?: string
) {
  const trimmed = current?.trim();
  if (!trimmed || options.some((option) => option.value === trimmed)) {
    return options;
  }
  return [...options, { value: trimmed, label: `${trimmed}（未注册）` }];
}
