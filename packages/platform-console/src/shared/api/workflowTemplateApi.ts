import { metadataScopeField } from './metadataScopeContract';
import type {
  WorkflowFlowMode,
  WorkflowNodeType,
  WorkflowGraphDefinition,
  WorkflowGraphEdge,
  WorkflowTemplateDetail,
  WorkflowTemplateDraftInput,
  WorkflowTemplateNode,
  WorkflowTemplateStatus,
  WorkflowTemplateScope,
  WorkflowTemplateSummary,
  WorkflowTemplateValidationError,
  WorkflowTemplateValidationResult,
  WorkflowTemplateVersion
} from '../../entities/workflow/types';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import { setOptionalTextParam } from './queryParams';
import type { PageQuery, PageResult } from './pageTypes';
import { requestJson } from './httpClient';
import {
  workflowTemplateArray,
  workflowTemplateBoolean,
  workflowTemplateEnum,
  workflowTemplateObject,
  workflowTemplateOptionalPositiveInteger,
  workflowTemplateOptionalText,
  workflowTemplatePositiveInteger,
  workflowTemplateRecord,
  workflowTemplateText
} from './workflowApiParsing';

export type ListWorkflowTemplatesQuery = PageQuery & {
  metadataScope: WorkflowTemplateScope;
  keyword?: string;
  flowMode?: WorkflowFlowMode;
  status?: WorkflowTemplateStatus;
};

const templateScopes: WorkflowTemplateScope[] = ['APP', 'TENANT'];
const flowModes: WorkflowFlowMode[] = ['GRAPH'];
const templateStatuses: WorkflowTemplateStatus[] = ['DRAFT', 'PUBLISHED', 'ARCHIVED'];

export async function listWorkflowTemplates(
  query: ListWorkflowTemplatesQuery,
  signal?: AbortSignal
): Promise<PageResult<WorkflowTemplateSummary>> {
  const params = toPageQuerySearchParams(query);
  params.set('metadataScope', query.metadataScope);
  setOptionalTextParam(params, 'keyword', query.keyword);
  setOptionalTextParam(params, 'flowMode', query.flowMode);
  setOptionalTextParam(params, 'status', query.status);

  const response = await requestJson<unknown>(`/workflow/templates?${params.toString()}`, { signal });
  return parsePageResult(response, parseWorkflowTemplateSummary);
}

export async function listWorkflowTemplateVersions(flowCode: string, metadataScope: WorkflowTemplateScope): Promise<WorkflowTemplateVersion[]> {
  const response = await requestJson<unknown[]>(
    `${templatePath(flowCode)}/versions?metadataScope=${metadataScope}`
  );
  return workflowTemplateArray(response).map(parseWorkflowTemplateVersion);
}

export async function getWorkflowTemplate(flowCode: string, version: number, metadataScope: WorkflowTemplateScope): Promise<WorkflowTemplateDetail> {
  const detail = parseWorkflowTemplateDetail(await requestJson<unknown>(
    `${templatePath(flowCode)}/versions/${encodeURIComponent(String(version))}?metadataScope=${metadataScope}`
  ));
  if (detail.metadataScope !== metadataScope) throw new Error('Invalid workflow template owner metadataScope');
  return detail;
}

export async function createWorkflowTemplateDraft(
  flowCode: string,
  input: WorkflowTemplateDraftInput
): Promise<WorkflowTemplateDetail> {
  return parseWorkflowTemplateDetail(await requestJson<unknown>(
    `${templatePath(flowCode)}/drafts`,
    {
      method: 'POST',
      body: JSON.stringify(input)
    }
  ));
}

export async function updateWorkflowTemplateDraft(
  flowCode: string,
  version: number,
  input: WorkflowTemplateDraftInput & WorkflowTemplateWriteDigests
): Promise<WorkflowTemplateDetail> {
  assertWriteDigests(input);
  return parseWorkflowTemplateDetail(await requestJson<unknown>(
    `${templatePath(flowCode)}/versions/${encodeURIComponent(String(version))}`,
    {
      method: 'PUT',
      body: JSON.stringify(input)
    }
  ));
}

export async function validateWorkflowTemplateDraft(
  input: WorkflowTemplateDraftInput
): Promise<WorkflowTemplateValidationResult> {
  return parseWorkflowTemplateValidationResult(await requestJson<unknown>(
    '/workflow/templates/validate',
    {
      method: 'POST',
      body: JSON.stringify(input)
    }
  ));
}

export async function publishWorkflowTemplate(flowCode: string, version: number, metadataScope: WorkflowTemplateScope, expected: WorkflowTemplateWriteDigests): Promise<WorkflowTemplateDetail> {
  assertWriteDigests(expected);
  return postWorkflowTemplateAction(flowCode, version, metadataScope, 'publish', expected);
}

export async function archiveWorkflowTemplate(flowCode: string, version: number, metadataScope: WorkflowTemplateScope): Promise<WorkflowTemplateDetail> {
  return postWorkflowTemplateAction(flowCode, version, metadataScope, 'archive');
}

async function postWorkflowTemplateAction(
  flowCode: string,
  version: number,
  metadataScope: WorkflowTemplateScope,
  action: 'publish' | 'archive',
  expected?: { expectedAuthoringDigest?: string; expectedRevisionDigest?: string }
): Promise<WorkflowTemplateDetail> {
  return parseWorkflowTemplateDetail(await requestJson<unknown>(
    `${templatePath(flowCode)}/versions/${encodeURIComponent(String(version))}/${action}?metadataScope=${metadataScope}`,
    { method: 'POST', ...(expected ? { body: JSON.stringify({ ...expected, metadataScope }) } : {}) }
  ));
}

function templatePath(flowCode: string) {
  return `/workflow/templates/${encodeURIComponent(flowCode)}`;
}

function parseWorkflowTemplateSummary(value: unknown): WorkflowTemplateSummary {
  const raw = workflowTemplateObject(value);
  return {
    metadataScope: metadataScopeField(raw, templateScopes),
    flowCode: workflowTemplateText(raw.flowCode),
    flowName: workflowTemplateText(raw.flowName),
    flowMode: workflowTemplateEnum(raw.flowMode, flowModes),
    latestVersion: workflowTemplatePositiveInteger(raw.latestVersion),
    latestStatus: workflowTemplateEnum(raw.latestStatus, templateStatuses),
    publishedVersion: workflowTemplateOptionalPositiveInteger(raw.publishedVersion),
    publishedAt: workflowTemplateOptionalText(raw.publishedAt),
    updatedAt: workflowTemplateOptionalText(raw.updatedAt)
  };
}

function parseWorkflowTemplateVersion(value: unknown): WorkflowTemplateVersion {
  const raw = workflowTemplateObject(value);
  return {
    metadataScope: metadataScopeField(raw, templateScopes),
    flowCode: workflowTemplateText(raw.flowCode),
    version: workflowTemplatePositiveInteger(raw.version),
    flowMode: workflowTemplateEnum(raw.flowMode, flowModes),
    status: workflowTemplateEnum(raw.status, templateStatuses),
    publishedAt: workflowTemplateOptionalText(raw.publishedAt),
    updatedAt: workflowTemplateOptionalText(raw.updatedAt)
  };
}

export function parseWorkflowTemplateDetail(value: unknown): WorkflowTemplateDetail {
  const raw = workflowTemplateObject(value);
  return {
    metadataScope: metadataScopeField(raw, templateScopes),
    flowCode: workflowTemplateText(raw.flowCode),
    flowName: workflowTemplateText(raw.flowName),
    flowMode: workflowTemplateEnum(raw.flowMode, flowModes),
    version: workflowTemplatePositiveInteger(raw.version),
    status: workflowTemplateEnum(raw.status, templateStatuses),
    authoringDigest: workflowTemplateOptionalText(raw.authoringDigest),
    revisionDigest: workflowTemplateOptionalText(raw.revisionDigest),
    nodes: workflowTemplateArray(raw.nodes).map(parseWorkflowTemplateNode),
    graphDefinition: parseWorkflowGraphDefinition(raw.graphDefinition),
    publishedAt: workflowTemplateOptionalText(raw.publishedAt)
  };
}

function parseWorkflowTemplateNode(value: unknown): WorkflowTemplateNode {
  const raw = workflowTemplateObject(value);
  return {
    nodeType: workflowTemplateEnum<WorkflowNodeType>(raw.nodeType, ['START', 'END', 'FORM', 'CONDITION', 'FORK', 'JOIN', 'LOOP', 'WAIT', 'APPROVAL', 'TOOL', 'AGENT', 'SANDBOX', 'HTTP', 'SUB_WORKFLOW']),
    nodeKey: workflowTemplateText(raw.nodeKey),
    nodeName: workflowTemplateText(raw.nodeName),
    ownerType: workflowTemplateText(raw.ownerType),
    viewCode: workflowTemplateText(raw.viewCode),
    sortNo: workflowTemplatePositiveInteger(raw.sortNo),
    required: workflowTemplateBoolean(raw.required),
    nextRules: workflowTemplateRecord(raw.nextRules ?? {}),
    actionSchema: workflowTemplateRecord(raw.actionSchema ?? {}),
    config: workflowTemplateRecord(raw.config ?? {}),
    extension: workflowTemplateRecord(raw.extension ?? {})
  };
}

function parseWorkflowGraphDefinition(value: unknown): WorkflowGraphDefinition {
  const raw = workflowTemplateObject(value);
  return {
    edges: workflowTemplateArray(raw.edges).map(parseWorkflowGraphEdge),
    limits: workflowTemplateRecord(raw.limits ?? {}),
    designerPayload: workflowTemplateRecord(raw.designerPayload ?? {})
  };
}

function parseWorkflowGraphEdge(value: unknown): WorkflowGraphEdge {
  const raw = workflowTemplateObject(value);
  return {
    edgeKey: workflowTemplateText(raw.edgeKey),
    sourceNodeKey: workflowTemplateText(raw.sourceNodeKey),
    sourcePort: workflowTemplateText(raw.sourcePort),
    targetNodeKey: workflowTemplateText(raw.targetNodeKey),
    inputMapping: workflowTemplateRecord(raw.inputMapping ?? {})
  };
}

function parseWorkflowTemplateValidationResult(value: unknown): WorkflowTemplateValidationResult {
  const raw = workflowTemplateObject(value);
  return {
    valid: workflowTemplateBoolean(raw.valid),
    errors: workflowTemplateArray(raw.errors).map(parseWorkflowTemplateValidationError)
  };
}

export function parseWorkflowTemplateValidationError(value: unknown): WorkflowTemplateValidationError {
  const raw = workflowTemplateObject(value);
  return {
    code: workflowTemplateText(raw.code),
    message: workflowTemplateText(raw.message),
    nodeKey: workflowTemplateOptionalText(raw.nodeKey),
    edgeKey: workflowTemplateOptionalText(raw.edgeKey),
    field: workflowTemplateOptionalText(raw.field),
    ruleKey: workflowTemplateOptionalText(raw.ruleKey),
    jsonPointer: workflowTemplateOptionalText(raw.jsonPointer),
    line: workflowTemplateOptionalPositiveInteger(raw.line),
    column: workflowTemplateOptionalPositiveInteger(raw.column)
  };
}

export type WorkflowTemplateWriteDigests = { expectedAuthoringDigest: string; expectedRevisionDigest: string };
export function workflowTemplateWriteDigests(detail: Pick<WorkflowTemplateDetail, 'authoringDigest' | 'revisionDigest'>): WorkflowTemplateWriteDigests {
  const expected = { expectedAuthoringDigest: detail.authoringDigest, expectedRevisionDigest: detail.revisionDigest };
  assertWriteDigests(expected);
  return expected;
}
function assertWriteDigests(value: { expectedAuthoringDigest?: string; expectedRevisionDigest?: string } | undefined): asserts value is WorkflowTemplateWriteDigests {
  if (!value || !/^sha256:[a-f0-9]{64}$/.test(value.expectedAuthoringDigest ?? '') || !/^sha256:[a-f0-9]{64}$/.test(value.expectedRevisionDigest ?? '')) {
    throw new Error('缺少服务器版本校验信息，请重新加载后再保存或发布');
  }
}
