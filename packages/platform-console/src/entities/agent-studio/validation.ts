import { maxBudgetCount, textBudgetError, validTextBudget } from '../agent/budget';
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

export const draftCounts = [
  ['maxModelTurns', '模型轮次'], ['maxToolCalls', '工具调用'], ['maxWriteActions', '写操作']
] as const;
export type DraftInputErrors = Partial<Record<
  'instruction' | 'prologue' | 'questions' | 'temperature' | 'maxOutputTokens' | 'maxWallClockMillis' | typeof draftCounts[number][0], string
>>;

/** A missing override uses the Studio default. A cleared control stays empty until corrected. */
export function studioTemperature(content: AgentStudioDraftContent): number | null {
  const value = content.modelParameterOverrides.temperature;
  if (value === undefined) return 0.3;
  if (typeof value === 'boolean' || (typeof value === 'string' && !value.trim())) return null;
  const temperature = Number(value);
  return Number.isFinite(temperature) ? temperature : null;
}

/** Validate editable Studio inputs before manual or automatic draft persistence. */
export function draftInputErrors(content: AgentStudioDraftContent) {
  const { prologue, suggestedQuestions } = content.conversationExperience;
  const errors: DraftInputErrors = {};
  const temperature = studioTemperature(content);
  if (temperature === null || temperature < 0 || temperature > 2) {
    errors.temperature = 'Temperature 须为 0 至 2 的数字';
  }
  for (const [field, label] of draftCounts) {
    const count = content[field];
    if (!Number.isInteger(count) || count < 1 || count > maxBudgetCount) {
      errors[field] = `${label}须为 1 至 ${maxBudgetCount} 的整数`;
    }
  }
  if (!validTextBudget(content.maxWallClockMillis)) errors.maxWallClockMillis = textBudgetError;
  if (!validTextBudget(content.maxOutputTokens)) errors.maxOutputTokens = textBudgetError;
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
  return Object.keys(draftInputErrors(content)).length === 0;
}
