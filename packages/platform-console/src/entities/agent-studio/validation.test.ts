import { describe, expect, it } from 'vitest';

import type { AgentStudioDraftContent } from './types';
import { validateAgentStudioDraft } from './validation';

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
