import { DuplicateJsonKeyError, parseJsonForSubmission } from '../../shared/utils/jsonSource';
import { JsonNumberPrecisionError } from '../../shared/utils/jsonNumber';
import { parseWorkflowTemplateDetail } from '../../shared/api/workflowTemplateApi';
import type {
  WorkflowFlowMode,
  WorkflowTemplateDetail,
  WorkflowTemplateDraftInput
} from '../../entities/workflow/types';

export const WORKFLOW_TEMPLATE_EXPORT_FORMAT = 'platform.workflow-template.v2';

export type WorkflowTemplateExportPayload = {
  format: typeof WORKFLOW_TEMPLATE_EXPORT_FORMAT;
  exportedAt: string;
  flowCode: string;
  sourceVersion: number;
  template: WorkflowTemplateDraftInput;
};

const flowModes: WorkflowFlowMode[] = ['GRAPH'];

export function buildWorkflowTemplateExportPayload(
  detail: WorkflowTemplateDetail,
  exportedAt = new Date().toISOString()
): WorkflowTemplateExportPayload {
  return {
    format: WORKFLOW_TEMPLATE_EXPORT_FORMAT,
    exportedAt,
    flowCode: detail.flowCode,
    sourceVersion: detail.version,
    template: toDraftCopyInput(detail)
  };
}

export function serializeWorkflowTemplateExportPayload(payload: WorkflowTemplateExportPayload): string {
  return `${JSON.stringify(payload, null, 2)}\n`;
}

export function parseWorkflowTemplateImportPayload(text: string): {
  flowCode: string;
  template: WorkflowTemplateDraftInput;
} {
  try {
    const parsed = parseJsonForSubmission(text);
    const raw = objectRecord(parsed);
    if (raw.format !== WORKFLOW_TEMPLATE_EXPORT_FORMAT) {
      throw new Error('invalid export format');
    }
    return {
      flowCode: textField(raw.flowCode),
      template: draftInput(raw.template)
    };
  } catch (error) {
    if (error instanceof DuplicateJsonKeyError || error instanceof JsonNumberPrecisionError) throw error;
    throw new Error('Workflow template import payload is invalid');
  }
}

export function toDraftCopyInput(detail: WorkflowTemplateDetail): WorkflowTemplateDraftInput {
  return {
    metadataScope: detail.metadataScope,
    flowName: detail.flowName,
    flowMode: detail.flowMode,
    nodes: deepClone(detail.nodes),
    graphDefinition: deepClone(detail.graphDefinition)
  };
}

function draftInput(value: unknown): WorkflowTemplateDraftInput {
  const raw = objectRecord(value);
  return {
    metadataScope: parseWorkflowTemplateDetail({ ...raw, flowCode: 'import', version: 1, status: 'DRAFT' }).metadataScope,
    flowName: textField(raw.flowName),
    flowMode: flowModeField(raw.flowMode),
    nodes: parseWorkflowTemplateDetail({ ...raw, flowCode: 'import', version: 1, status: 'DRAFT' }).nodes,
    graphDefinition: objectRecord(raw.graphDefinition)
  } as WorkflowTemplateDraftInput;
}

function textField(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error('invalid text field');
  }
  return value;
}

function flowModeField(value: unknown): WorkflowFlowMode {
  if (typeof value === 'string' && flowModes.includes(value as WorkflowFlowMode)) {
    return value as WorkflowFlowMode;
  }
  throw new Error('invalid flow mode');
}

function objectRecord(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error('invalid object');
  }
  return value as Record<string, unknown>;
}


function deepClone<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T;
}
