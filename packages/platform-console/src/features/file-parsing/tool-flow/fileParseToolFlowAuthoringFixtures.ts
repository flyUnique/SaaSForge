import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
export const authoringTool: FileParseToolOption = {
  requiresTargetBinding: false,
  descriptor: {
    code: 'fixture.read',
    version: '1',
    implementationDigest: 'a'.repeat(64),
    allowedStages: ['EXTRACT'],
    supportedTargets: ['IN_PROCESS'],
    inputSchema: {
      type: 'object',
      additionalProperties: false,
      required: ['page'],
      properties: { page: { type: 'string' } }
    },
    outputSchema: {
      type: 'object',
      additionalProperties: false,
      required: ['text'],
      properties: { text: { type: 'string' } }
    },
    parameterSchema: {
      type: 'object',
      additionalProperties: false,
      required: ['amount'],
      properties: { amount: { type: 'number' } }
    },
    effectClass: 'PURE',
    resourceLimits: {
      maximumInputBytes: 100,
      maximumOutputBytes: 100,
      maximumArtifactBytes: 100,
      maximumPixels: 100,
      timeoutSeconds: 1
    },
    supportedContentFailures: [],
    replayContract: 'PURE_RECOMPUTE',
    debugSupport: ['PARSE_COMPARE'],
    outputRoles: [],
    provenanceContract: 'fixture/v1',
    retryContract: {
      retryableFailures: [],
      maximumAttempts: 1,
      nativeQuerySupported: false,
      nativeIdempotencySupported: false
    },
    portGrants: []
  }
};
