import { expect, it } from 'vitest';
import { createToolDebugFixtureTransport, fixtureTool } from './toolDebugFixtureTransport';

it.each(['FILE', 'JSON', 'EXPRESSION'] as const)('keeps current %s preview execution at v1 with the registered output shape', async kind => {
  const tool = fixtureTool(kind), api = createToolDebugFixtureTransport(tool, kind, 'SUCCEEDED');
  const capability = await api.capabilities(tool.descriptor.code, '1');
  expect(tool.descriptor.version).toBe('1');
  expect(capability.toolVersion).toBe('1');
  expect(tool.descriptor.provenanceContract).not.toBe('independent-tool-debug/v2');
  const session = await api.createSession({ toolCode: tool.descriptor.code, toolVersion: '1', implementationDigest: tool.descriptor.implementationDigest });
  const run = await api.submit(session.sessionId, { idempotencyKey: 'fixture', fileCode: null, inputSource: '{}', parametersSource: '{}', executionSource: '{}' });
  expect(run.toolVersion).toBe('1');
  const output = JSON.parse((await api.output(run.runId)).literal);
  if (kind === 'EXPRESSION') {
    expect(tool.descriptor.outputSchema).toMatchObject({ properties: { value: { type: 'boolean' } } });
    expect(output).toEqual({ value: true });
  } else if (kind === 'JSON') {
    expect(output.projection.candidates[0].value).toEqual({ amount: 12, name: '样例' });
    expect(output).not.toHaveProperty('candidate');
  } else {
    expect(output).toMatchObject({ artifact: { toolDebugArtifactId: '301', checksumSha256: 'f'.repeat(64) } });
    expect(run.artifacts).toContainEqual(expect.objectContaining({ artifactId: '301', role: 'PREPROCESS_PAGE', contentType: 'image/png' }));
    expect((await api.artifact(run.runId, '301')).blob.type).toBe('image/png');
  }
});
