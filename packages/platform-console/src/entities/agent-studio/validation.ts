import type { AgentStudioDraftContent, AgentStudioValidationIssue } from './types';

export function validateAgentStudioDraft(content: AgentStudioDraftContent): AgentStudioValidationIssue[] {
  const issues: AgentStudioValidationIssue[] = [];
  if (!content.systemInstruction.trim()) {
    issues.push(issue('persona', '/systemInstruction', 'SYSTEM_INSTRUCTION_REQUIRED', '请填写人设与回复逻辑'));
  }
  if (!content.modelProfileCode) {
    issues.push(issue('model', '/modelProfileCode', 'MODEL_PROFILE_REQUIRED', '请选择模型'));
  }
  if (!content.audiences.length) {
    issues.push(issue('access', '/audiences', 'AUDIENCE_REQUIRED', '至少配置一个调用端'));
  }
  return issues;
}

function issue(section: string, path: string, code: string, message: string): AgentStudioValidationIssue {
  return { section, path, code, message };
}

const utf8 = new TextEncoder();

/** These byte limits mirror AgentDraftContent and AgentConversationExperience. */
export function draftTextErrors(content: AgentStudioDraftContent) {
  const { prologue, suggestedQuestions } = content.conversationExperience;
  const errors: { instruction?: string; prologue?: string; questions?: string } = {};
  const instructionLength = utf8.encode(content.systemInstruction).length;
  const prologueLength = utf8.encode(prologue).length;
  if (instructionLength > 16384) errors.instruction = `系统指令为 ${instructionLength} 字节，最多 16384 字节。`;
  if (prologueLength > 4096) errors.prologue = `开场白为 ${prologueLength} 字节，最多 4096 字节。`;
  const oversized = suggestedQuestions.findIndex(question => utf8.encode(question).length > 500);
  if (suggestedQuestions.length > 8) errors.questions = `已输入 ${suggestedQuestions.length} 条，最多 8 条。请删减后再保存。`;
  else if (oversized !== -1) errors.questions = `第 ${oversized + 1} 条问题超过 500 字节，请缩短后再保存。`;
  return errors;
}

export function canPersistAgentDraft(content: AgentStudioDraftContent) {
  return Object.keys(draftTextErrors(content)).length === 0;
}
