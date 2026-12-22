import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, it } from 'vitest';
import { parseFileParseFlowDefinition, serializeFileParseFlowDefinition } from './fileParsingToolFlowContract';
import { createFlowEditorKeys, flattenFlowNodes } from '../../features/file-parsing/tool-flow/fileParseToolFlowModel';
import { projectFileParseFlow } from '../../features/file-parsing/tool-flow/fileParseFlowCanvasModel';

const reference = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), '../../../../../backend/saasforge-modules/file-parsing/src/main/resources/file-parsing/demo-flow-v4.json'), 'utf8');

it('opens and exactly round-trips the actual backend v4 reference in the workflow designer', () => {
  const flow = parseFileParseFlowDefinition(reference);
  expect(JSON.parse(serializeFileParseFlowDefinition(flow))).toEqual(JSON.parse(reference));
  const nodes = flattenFlowNodes(flow);
  const canvas = projectFileParseFlow(flow, createFlowEditorKeys());
  expect(canvas.nodes.filter(node => !node.synthetic)).toHaveLength(nodes.length);
  expect(nodes.map(({ node }) => node.type)).toEqual(expect.arrayContaining(['SWITCH', 'FOREACH', 'FALLBACK']));
});

it('preserves an explicitly empty required-path list without accepting invalid values', () => {
  const raw = JSON.parse(reference);
  const quality = raw.body.steps[0].body.steps[1].cases[0].body.steps[1];
  quality.attempts.forEach((attempt: { acceptance: { requiredPaths?: unknown } }) => { attempt.acceptance.requiredPaths = []; });
  const absent = raw.body.steps[0].body.steps[1].default.body.steps[1];
  absent.attempts.forEach((attempt: { acceptance: { requiredPaths?: unknown } }) => { attempt.acceptance.requiredPaths = []; });
  const flow = parseFileParseFlowDefinition(JSON.stringify(raw));
  expect(JSON.parse(serializeFileParseFlowDefinition(flow))).toEqual(raw);
  for (const invalid of [null, 'text', [null], ['not-a-pointer']]) {
    quality.attempts[0].acceptance.requiredPaths = invalid;
    expect(() => parseFileParseFlowDefinition(JSON.stringify(raw))).toThrow();
  }
});
