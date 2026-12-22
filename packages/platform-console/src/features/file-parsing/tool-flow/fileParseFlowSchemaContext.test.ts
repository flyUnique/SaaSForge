import { expect, it } from 'vitest';
import { createFlowNode } from './fileParseToolFlowModel';
import {
  flowBindingContext,
  schemaPointerChoices
} from './fileParseFlowSchemaContext';
import { authoringTool } from './fileParseToolFlowAuthoringFixtures';
import type { FileParseFlowNode } from '../../../entities/file-parsing/toolFlowTypes';
const tool = (id: string): FileParseFlowNode =>
  ({
    ...createFlowNode('TOOL', id),
    tool: { code: 'fixture.read', version: '1' }
  }) as FileParseFlowNode;
it('lists only lexically completed siblings and ancestor loops, never future or parallel branch internals', () => {
  const flow = {
    schemaVersion: 'file-parse-tool-flow/v1' as const,
    body: {
      type: 'SEQUENCE' as const,
      id: 'root',
      steps: [
        tool('first'),
        {
          type: 'PARALLEL' as const,
          id: 'fork',
          join: 'ALL' as const,
          branches: [
            { code: 'left', body: tool('left') },
            { code: 'right', body: tool('right') }
          ]
        },
        {
          type: 'FOREACH' as const,
          id: 'pages',
          items: {
            type: 'REFERENCE' as const,
            from: 'STAGE_INPUT' as const,
            pointer: '/pages'
          },
          parallelism: 2,
          failurePolicy: 'REQUIRE_ALL' as const,
          body: tool('read')
        },
        tool('last')
      ],
      yield: {
        type: 'REFERENCE' as const,
        from: 'NODE_OUTPUT' as const,
        node: 'last',
        pointer: '/text'
      }
    }
  };
  const input = {
    type: 'object',
    properties: {
      pages: { type: 'array', maxItems: 2, items: { type: 'string' } }
    }
  };
  expect(
    flowBindingContext(flow, 'right', [authoringTool], input).nodes.map(
      (node) => node.id
    )
  ).toEqual(['first']);
  const nested = flowBindingContext(flow, 'read', [authoringTool], input);
  expect(nested.nodes.map((node) => node.id)).toEqual(['first', 'fork']);
  expect(nested.loops.map((loop) => loop.id)).toEqual(['pages']);
  expect(nested.loops[0].schema).toEqual({ type: 'string' });
  expect(
    flowBindingContext(flow, 'pages', [authoringTool], input).loops
  ).toEqual([]);
  expect(
    flowBindingContext(flow, 'root', [authoringTool], input).nodes.map(
      (node) => node.id
    )
  ).toEqual(['first', 'fork', 'pages', 'last']);
});
it('escapes literal pointer tokens and represents bounded array positions without enumerating items', () => {
  const choices = schemaPointerChoices({
    type: 'object',
    properties: {
      'a/b~c': {
        type: 'array',
        maxItems: 10000,
        items: { type: 'object', properties: { value: { type: 'string' } } }
      }
    }
  });
  expect(choices.map((choice) => choice.pointer)).toContain(
    '/a~1b~0c/{index}/value'
  );
  expect(choices.length).toBeLessThan(10);
});

it('rejects inherited object names and invalid pointer escaping instead of treating them as declared fields', async () => {
  const { schemaAtPointer } = await import('./fileParseFlowSchemaContext');
  expect(
    schemaAtPointer({ type: 'object', properties: {} }, '/constructor')
  ).toBeUndefined();
  expect(
    schemaAtPointer(
      { type: 'object', properties: { 'a~2': { type: 'string' } } },
      '/a~2'
    )
  ).toBeUndefined();
});
