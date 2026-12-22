import { describe, expect, it } from 'vitest';
import * as model from './fileParseToolFlowModel';
import { serializeFileParseFlowDefinition } from '../../../shared/api/fileParsingToolFlowContract';

const flow = (body: ReturnType<typeof model.createFlowNode>) => ({
  schemaVersion: 'file-parse-tool-flow/v1' as const,
  body
});
const sequence = (...ids: string[]) => {
  const root = model.createFlowNode('SEQUENCE', 'root');
  if (root.type !== 'SEQUENCE') throw Error('fixture');
  root.steps = ids.map((id) => model.createFlowNode('TOOL', id));
  return flow(root);
};
describe('structured Flow authoring operations', () => {
  it('keeps authoring identity independent of empty or duplicate editable IDs', () => {
    const value = sequence('same', 'same'),
      keys = model.createFlowEditorKeys();
    const rows = model.flowEditorRows(value, keys);
    expect(rows[1]!.key).not.toBe(rows[2]!.key);
    const changed = model.replaceEditorFlowNode(
      value,
      rows[2]!.key,
      { ...rows[2]!.node, id: '' },
      keys
    );
    expect(
      model.flowEditorRows(changed, keys).map((row) => row.node.id)
    ).toEqual(['root', 'same', '']);
    expect(model.flowEditorRows(changed, keys)[2]!.key).toBe(rows[2]!.key);
  });
  it('inserts into a sequence without adding UI state to the transport', () => {
    const value = sequence('first', 'last'),
      keys = model.createFlowEditorKeys();
    const first = model.flowEditorRows(value, keys)[1]!;
    const next = model.insertEditorFlowNode(
      value,
      first.key,
      model.createFlowNode('TOOL', 'middle'),
      keys,
      'after'
    );
    expect(model.flowEditorRows(next, keys).map((row) => row.node.id)).toEqual([
      'root',
      'first',
      'middle',
      'last'
    ]);
    expect(serializeFileParseFlowDefinition(next)).not.toMatch(
      /position|editorKey|layout/
    );
  });
  it('reorders whole conditional and fallback branches with their metadata', () => {
    const root = model.createFlowNode('SWITCH', 'choice');
    if (root.type !== 'SWITCH') throw Error('fixture');
    root.cases = ['a', 'b'].map((code) => ({
      code,
      when: {
        ...model.defaultFlowCondition(),
        definition: {
          ...model.defaultFlowCondition().definition,
          source: code === 'a' ? 'true' : 'false'
        }
      },
      body: model.createFlowNode('TOOL', code)
    }));
    const keys = model.createFlowEditorKeys(),
      value = flow(root);
    const next = model.moveEditorFlowNode(
      value,
      model.flowEditorRows(value, keys).find((row) => row.node.id === 'b')!.key,
      -1,
      keys
    );
    if (next.body.type !== 'SWITCH') throw Error('fixture');
    expect(
      next.body.cases.map((item) => [item.code, item.when.definition.source])
    ).toEqual([
      ['b', 'false'],
      ['a', 'true']
    ]);
    const fallback = model.createFlowNode('FALLBACK', 'fallback');
    if (fallback.type !== 'FALLBACK') throw Error('fixture');
    fallback.attempts = [
      {
        code: 'one',
        body: model.createFlowNode('TOOL', 'one'),
        acceptance: {
          requiredPaths: ['/amount'],
          minimumConfidence: '0.90000000000000001'
        }
      },
      { code: 'two', body: model.createFlowNode('TOOL', 'two') }
    ];
    const f = flow(fallback),
      k = model.createFlowEditorKeys();
    const moved = model.moveEditorFlowNode(
      f,
      model.flowEditorRows(f, k).find((row) => row.node.id === 'two')!.key,
      -1,
      k
    );
    if (moved.body.type !== 'FALLBACK') throw Error('fixture');
    expect(moved.body.attempts[1]!.acceptance).toEqual(
      fallback.attempts[0]!.acceptance
    );
  });
  it('adds inside a loop without replacing its existing body', () => {
    const root = model.createFlowNode('FOREACH', 'pages');
    if (root.type !== 'FOREACH') throw Error('fixture');
    const keys = model.createFlowEditorKeys(),
      value = flow(root),
      original = root.body;
    const next = model.insertEditorFlowNode(
      value,
      model.flowEditorRows(value, keys)[0]!.key,
      model.createFlowNode('TOOL', 'extra'),
      keys,
      'inside'
    );
    if (next.body.type !== 'FOREACH' || next.body.body.type !== 'SEQUENCE')
      throw Error('loop body should become a sequence');
    expect(next.body.body.steps).toEqual([
      original,
      expect.objectContaining({ id: 'extra' })
    ]);
    expect(next.body.items).toBe(root.items);
  });
  it('removes only the selected duplicate-ID node and guards mandatory roots', () => {
    const value = sequence('same', 'same'),
      keys = model.createFlowEditorKeys(),
      rows = model.flowEditorRows(value, keys);
    expect(
      model.flowEditorRows(
        model.removeEditorFlowNode(value, rows[2]!.key, keys),
        keys
      )
    ).toHaveLength(2);
    expect(() =>
      model.removeEditorFlowNode(value, rows[0]!.key, keys)
    ).toThrow();
  });
});
it('reserves inserted subtree IDs when wrapping a loop body', () => {
  const root = model.createFlowNode('FOREACH', 'pages'),
    value = flow(root),
    keys = model.createFlowEditorKeys();
  const next = model.insertEditorFlowNode(
    value,
    model.flowEditorRows(value, keys)[0]!.key,
    model.createFlowNode('SEQUENCE', 'sequence_1'),
    keys,
    'inside'
  );
  const ids = model.flowEditorRows(next, keys).map((row) => row.node.id);
  expect(new Set(ids).size).toBe(ids.length);
  expect(() => model.validateFlowModel(next)).not.toThrow();
});
it('preserves wrapper output and retargets outer fallback acceptance without rewriting opaque parameters', () => {
  const root=model.createFlowNode('FALLBACK','root'); if(root.type!=='FALLBACK') throw Error('fixture');
  const original=root.attempts[0]!.body;if(original.type!=='TOOL')throw Error('fixture');
  original.parameters={literal:'{"node":"root.primary"}',children:{},entries:[]};
  root.attempts[0]!.acceptance={requiredPaths:[],expression:{...model.defaultFlowCondition(),inputs:{result:{type:'REFERENCE',from:'NODE_OUTPUT',node:original.id,pointer:'/ok'}}}};
  const value=flow(root),keys=model.createFlowEditorKeys(),key=keys.get(original);
  const next=model.insertEditorFlowNode(value,key,model.createFlowNode('TOOL','after'),keys,'after');
  if(next.body.type!=='FALLBACK')throw Error('fixture');const branch=next.body.attempts[0]!;
  if(branch.body.type!=='SEQUENCE')throw Error('wrapper');
  expect(branch.body.yield).toEqual({type:'REFERENCE',from:'NODE_OUTPUT',node:original.id,pointer:''});
  expect(branch.acceptance!.expression!.inputs.result).toMatchObject({node:branch.body.id,pointer:'/ok'});
  expect(branch.body.steps[0]).toBe(original);
  expect(serializeFileParseFlowDefinition(next)).toContain('"parameters":{"node":"root.primary"}');
});
