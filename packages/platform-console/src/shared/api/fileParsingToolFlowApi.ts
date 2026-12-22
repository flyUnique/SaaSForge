import type { FileParseStageDefinition } from '../../entities/file-parsing/types';
import type {
  FileParseFlowDefinition,
  FileParseFlowResultType
} from '../../entities/file-parsing/toolFlowTypes';
import { parseJsonSchemaSource } from '../utils/jsonSchemaSource';
import type { JsonSourceNode } from '../utils/jsonSource';
import {
  parseFileParseFlowDefinition,
  serializeFileParseFlowDefinition
} from './fileParsingToolFlowContract';
import { requestJson, requestJsonSource } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import * as w from './wire';

/** Derived source model is never serialized as a normal object. */
export function attachProfileFlowSources<
  T extends { stageConfig: Array<{ safeParameters: unknown }> }
>(
  version: T,
  source: JsonSourceNode
): T & {
  stageConfig: Array<
    T['stageConfig'][number] & { flowDefinition?: FileParseFlowDefinition }
  >;
} {
  return {
    ...version,
    stageConfig: version.stageConfig.map((stage, index) => {
      const flow =
        source.children.stageConfig?.entries[index]?.value.children
          .safeParameters?.children.flow;
      return {
        ...stage,
        ...(flow ? { flowDefinition: parseFileParseFlowDefinition(flow) } : {})
      };
    })
  };
}
export function serializeProfileWithFlows(payload: {
  stageConfig: Array<
    Pick<
      FileParseStageDefinition,
      | 'stageCode'
      | 'processorCode'
      | 'processorVersion'
      | 'routePolicyCode'
      | 'weight'
      | 'skipped'
      | 'safeParameters'
    > & { flowDefinition?: FileParseFlowDefinition }
  >;
  [key: string]: unknown;
}): string {
  const stages = payload.stageConfig.map((stage) => {
    const {
      stageCode,
      processorCode,
      processorVersion,
      routePolicyCode,
      weight,
      skipped
    } = stage;
    const metadata = JSON.stringify({
      stageCode,
      processorCode,
      processorVersion,
      routePolicyCode,
      weight,
      skipped
    });
    const parameters = Object.entries(stage.safeParameters).filter(
      ([key]) => key !== 'flow'
    );
    if (
      !stage.flowDefinition &&
      Object.prototype.hasOwnProperty.call(stage.safeParameters, 'flow')
    )
      throw new w.WireContractError('Flow requires its original JSON source');
    const safe = parameters.map(
      ([key, value]) => `${JSON.stringify(key)}:${JSON.stringify(value)}`
    );
    if (stage.flowDefinition)
      safe.push(
        `"flow":${serializeFileParseFlowDefinition(stage.flowDefinition)}`
      );
    return `${metadata.slice(0, -1)},"safeParameters":{${safe.join(',')}}}`;
  });
  return `{${Object.entries(payload)
    .filter(([key]) => key !== 'stageConfig')
    .map(([key, value]) => `${JSON.stringify(key)}:${JSON.stringify(value)}`)
    .concat(`"stageConfig":[${stages.join(',')}]`)
    .join(',')}}`;
}
export type FileParseExpressionProvider = {
  coordinates: {
    providerCode: string;
    providerContractVersion: string;
    dialectVersion: string;
  };
  securityProfileVersion: string;
  engineArtifactVersion: string;
  authoringProfile: Record<string, unknown>;
  capabilities: {
    supportedResultTypes: FileParseFlowResultType[];
    deterministic: boolean;
    functions: Record<string, unknown>[];
    implementation: Record<string, unknown>;
  };
};
const coordinates = w.record({
  providerCode: w.text,
  providerContractVersion: w.text,
  dialectVersion: w.text
});
export function parseFileParseExpressionProvider(
  value: unknown
): FileParseExpressionProvider {
  return w.record({
    coordinates,
    securityProfileVersion: w.text,
    engineArtifactVersion: w.text,
    authoringProfile: w.object,
    capabilities: w.record({
      supportedResultTypes: w.list(
        w.oneOf(['BOOLEAN', 'NUMBER', 'STRING'] as const)
      ),
      deterministic: w.boolean,
      functions: w.list(w.object),
      implementation: w.object
    })
  })(value);
}
export function listFileParseExpressionProviders(signal?: AbortSignal) {
  return requestJson<unknown>('/file-parsing/catalog/expressions', {
    signal
  }).then(w.list(parseFileParseExpressionProvider));
}
const stage = w.oneOf([
  'INPUT_VALIDATE',
  'PREPROCESS',
  'INITIALIZE',
  'PREPARSE',
  'ROUTE',
  'CLEAN',
  'MAP',
  'AGGREGATE',
  'EXTRACT',
  'NORMALIZE',
  'BUSINESS_MATCH',
  'BUSINESS_VALIDATE',
  'BUILD_CANDIDATE'
] as const);
const target = w.oneOf(['IN_PROCESS', 'MANAGED_FUNCTION', 'SANDBOX'] as const);
const reason = w.oneOf(['FIELD_MISSING', 'AMBIGUOUS_LAYOUT'] as const);
const grant = w.oneOf([
  'ARTIFACT_READ',
  'ARTIFACT_WRITE',
  'PREPROCESS',
  'OCR',
  'AI',
  'BUSINESS_READ',
  'REMOTE_TOOL'
] as const);
export const parseFileParseToolOption = w.record({
  requiresTargetBinding: w.boolean,
  descriptor: w.record({
    code: w.text,
    version: w.text,
    implementationDigest: w.text,
    allowedStages: w.list(stage),
    supportedTargets: w.list(target),
    inputSchema: w.object,
    parameterSchema: w.object,
    outputSchema: w.object,
    effectClass: w.oneOf([
      'PURE',
      'LOCAL_ARTIFACT',
      'EXTERNAL_CALL',
      'READ_ONLY_BUSINESS'
    ] as const),
    resourceLimits: w.record({
      maximumInputBytes: w.positiveInteger,
      maximumOutputBytes: w.positiveInteger,
      maximumArtifactBytes: w.positiveInteger,
      maximumPixels: w.positiveInteger,
      timeoutSeconds: w.positiveInteger
    }),
    supportedContentFailures: w.list(reason),
    replayContract: w.oneOf(['PURE_RECOMPUTE', 'NATIVE_FACT_VERIFY'] as const),
    debugSupport: w.list(w.oneOf(['RULE_REPLAY', 'PARSE_COMPARE'] as const)),
    outputRoles: w.list(
      w.oneOf([
        'INPUT',
        'ARCHIVE_MEMBER',
        'PREPROCESS_PAGE',
        'NATIVE_TEXT',
        'OCR_RAW',
        'AI_RAW',
        'EXTRACTED_JSON',
        'EVIDENCE'
      ] as const)
    ),
    provenanceContract: w.text,
    retryContract: w.record({
      retryableFailures: w.list(w.oneOf(['TEMPORARY'] as const)),
      maximumAttempts: w.positiveInteger,
      nativeQuerySupported: w.boolean,
      nativeIdempotencySupported: w.boolean
    }),
    portGrants: w.list(grant)
  })
});
export type FileParseToolOption = ReturnType<typeof parseFileParseToolOption>;
export type FileParseToolCapability = FileParseToolOption['descriptor']['portGrants'][number];
export async function listFileParseTools(
  stageCode?: string,
  pageNo = 1,
  signal?: AbortSignal,
  capability?: FileParseToolCapability,
  pageSize = 100
) {
  const params = toPageQuerySearchParams({ pageNo, pageSize });
  if (stageCode) params.set('stageCode', stageCode);
  if (capability) params.set('capability', capability);
  const source = await requestJsonSource(
    `/file-parsing/catalog/tools?${params}`,
    { signal }
  );
  const page = parsePageResult(
    JSON.parse(source.literal),
    parseFileParseToolOption
  );
  return {
    ...page,
    items: page.items.map((tool, index) => {
      const descriptor =
        source.children.items.entries[index].value.children.descriptor;
      return {
        ...tool,
        descriptor: {
          ...tool.descriptor,
          inputSchema: parseJsonSchemaSource(descriptor.children.inputSchema),
          parameterSchema: parseJsonSchemaSource(
            descriptor.children.parameterSchema
          ),
          outputSchema: parseJsonSchemaSource(descriptor.children.outputSchema)
        }
      };
    })
  };
}
export type FileParseFlowPreview = {
  profileVersionId: string;
  rowVersionNo: string;
  flow: FileParseFlowDefinition;
  digest: string;
  cost: {
    staticNodes: string;
    dynamicNodes: string;
    toolAttempts: string;
    expressionEvaluations: string;
    persistedOutputBytes: string;
  };
  stageContract: Record<string, unknown>;
};
export async function previewFileParseToolFlow(
  profileCode: string,
  stageCode: string,
  flow: FileParseFlowDefinition,
  signal?: AbortSignal
): Promise<FileParseFlowPreview> {
  const source = await requestJsonSource(
    `/file-parsing/profiles/${encodeURIComponent(profileCode)}/draft/tool-flows/${encodeURIComponent(stageCode)}/preview`,
    {
      method: 'POST',
      body: `{"flow":${serializeFileParseFlowDefinition(flow)}}`,
      signal
    }
  );
  const raw = w.object(JSON.parse(source.literal)),
    preview = w.object(raw.preview),
    plan = w.object(preview.plan);
  return {
    profileVersionId: w.id(raw.profileVersionId),
    rowVersionNo: w.long(raw.rowVersionNo),
    flow: parseFileParseFlowDefinition(
      source.children.preview.children.plan.children.definition
    ),
    digest: w.text(plan.digest),
    cost: w.record({
      staticNodes: w.long,
      dynamicNodes: w.long,
      toolAttempts: w.long,
      expressionEvaluations: w.long,
      persistedOutputBytes: w.long
    })(plan.cost),
    stageContract: w.object(preview.stageContract)
  };
}

export * from './fileParsingToolFlowRuntimeApi';
export type {
  FileParseFlowReadTarget,
  FileParseFlowSummary,
  FileParseFlowNodeView,
  FileParseFlowItemView,
  FileParseFlowDecisionView,
  FileParseFlowAttemptView
} from './fileParsingToolFlowRuntimeContract';

export const parseFileParseFlowStageSchema = w.record({
  code: w.text,
  version: w.text,
  implementationDigest: w.text,
  stage,
  input: w.record({ schema: w.object }),
  output: w.record({ schema: w.object })
});
export type FileParseFlowStageSchema = ReturnType<
  typeof parseFileParseFlowStageSchema
>;
export async function listFileParseFlowStageSchemas(signal?: AbortSignal) {
  const source = await requestJsonSource(
    '/file-parsing/catalog/flow-stage-schemas',
    { signal }
  );
  return w
    .list(parseFileParseFlowStageSchema)(JSON.parse(source.literal))
    .map((stage, index) => {
      const node = source.entries[index].value;
      return {
        ...stage,
        input: {
          schema: parseJsonSchemaSource(node.children.input.children.schema)
        },
        output: {
          schema: parseJsonSchemaSource(node.children.output.children.schema)
        }
      };
    });
}
