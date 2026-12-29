import { describe, expect, it } from 'vitest';

import type { AgentStudioDraftContent } from './types';
import { canPersistAgentDraft, draftInputErrors, validateAgentStudioDraft } from './validation';

describe('validateAgentStudioDraft', () => {
  it('maps missing editor fields to stable sections and paths', () => {
    const content = validContent();
    content.systemInstruction = '  ';
    content.modelProfileCode = undefined;
    content.audiences = [];

    expect(validateAgentStudioDraft(content)).toEqual([
      expect.objectContaining({ section: 'persona', path: '/systemInstruction' }),
      expect.objectContaining({ section: 'model', path: '/modelProfileCode' }),
      expect.objectContaining({ section: 'access', path: '/audiences' })
    ]);
  });

  it('accepts a complete draft without built-in service policies', () => {
    expect(validateAgentStudioDraft(validContent())).toEqual([]);
  });
});

it('工作室不覆盖未设置的温度，显式输入只保存范围内的值', () => {
  const content = validContent();
  expect(canPersistAgentDraft(content)).toBe(true);
  for (const temperature of [-0.1, 2.1, NaN, Infinity, '', '  ', true]) {
    content.modelParameterOverrides = { temperature };
    expect(draftInputErrors(content).temperature).toContain('0 至 2');
    expect(canPersistAgentDraft(content)).toBe(false);
  }
  for (const temperature of [0, 0.75, '0.75', 2]) {
    content.modelParameterOverrides = { temperature };
    expect(canPersistAgentDraft(content)).toBe(true);
  }
});

function validContent(): AgentStudioDraftContent {
  return {
    modelProfileCode: 'default', modelParameterOverrides: {}, systemInstruction: 'You are helpful.',
    inputMessageClassification: 'INTERNAL', outputMessageClassification: 'INTERNAL', outputSchema: {},
    retentionPolicy: { messageContent: 'PT24H', toolArguments: 'PT24H', toolResult: 'PT24H', approvalFrozenArguments: 'PT24H' },
    timingPolicy: { approvalTtl: 'PT2M' }, audiences: ['admin-web'], allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['BEARER'], maxModelTurns: 6, maxToolCalls: 12, maxWriteActions: 1,
    maxWallClockMillis: '300000', maxInputTokens: '64000', maxOutputTokens: '8000', maxOutputBytes: '512000',
    minimumRiskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE',
    conversationExperience: { prologue: '', suggestedQuestions: [], suggestReplies: false },
    capabilityBindings: [], skillBindings: []
  };
}
