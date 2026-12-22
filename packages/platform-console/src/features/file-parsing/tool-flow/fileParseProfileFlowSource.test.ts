import { describe, expect, it } from 'vitest';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { parseFileParseFlowDefinition } from '../../../shared/api/fileParsingToolFlowContract';
import {
  attachProfileFlowSources,
  serializeProfileWithFlows
} from '../../../shared/api/fileParsingToolFlowApi';

const flow =
  '{"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"read","tool":{"code":"test.read","version":"1"},"inputs":{"amount":{"type":"CONSTANT","value":9007199254740993}},"parameters":{"rate":0.123456789012345678901},"retry":{"maxAttempts":1}}}';
describe('profile Flow source boundary', () => {
  it('attaches the exact graph to the projected stage and emits only whitelisted stage fields', () => {
    const raw = parseJsonSource(
      `{"stageConfig":[{"safeParameters":{"flow":${flow}}}]}`
    );
    const profile = {
      stageConfig: [
        {
          stageCode: 'MAP' as const,
          processorCode: 'flow.map',
          processorVersion: '1',
          routePolicyCode: 'local-only-v1',
          weight: 100,
          skipped: false,
          safeParameters: { flow: JSON.parse(flow) },
          layout: { x: 5 },
          frozenFlow: { secret: true }
        }
      ]
    };
    const result = attachProfileFlowSources(profile, raw);
    expect(result.stageConfig[0].flowDefinition?.body.type).toBe('TOOL');
    const text = serializeProfileWithFlows(result);
    expect(text).toContain('9007199254740993');
    expect(text).toContain('0.123456789012345678901');
    expect(text).not.toContain('layout');
    expect(text).not.toContain('frozenFlow');
    expect(text).not.toContain('flowDefinition');
    expect(
      parseFileParseFlowDefinition(
        parseJsonSource(text).children.stageConfig.entries[0].value.children
          .safeParameters.children.flow
      )
    ).toEqual(result.stageConfig[0].flowDefinition);
  });
});
