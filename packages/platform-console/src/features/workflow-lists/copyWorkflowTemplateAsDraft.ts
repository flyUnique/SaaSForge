import type { WorkflowTemplateSummary } from '../../entities/workflow/types';
import { createWorkflowTemplateDraft, getWorkflowTemplate } from '../../shared/api/workflowTemplateApi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { toDraftCopyInput } from '../workflow-designer/workflowTemplateImportExport';

export class WorkflowTemplateCopyOutcomeUnknownError extends Error {
  constructor() {
    super('复制结果暂时未知，请关闭确认后核对版本历史。');
  }
}

export async function copyWorkflowTemplateAsDraft(template: WorkflowTemplateSummary) {
  const detail = await getWorkflowTemplate(template.flowCode, template.latestVersion, template.metadataScope);
  const input = toDraftCopyInput(detail);
  try {
    return await createWorkflowTemplateDraft(template.flowCode, input);
  } catch (error) {
    if (isMutationRejected(error)) throw error;
    throw new WorkflowTemplateCopyOutcomeUnknownError();
  }
}
