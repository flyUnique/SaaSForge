import { expect, it } from 'vitest';
import { serializeFileParseFlowDefinition } from '../../../shared/api/fileParsingToolFlowContract';
import { projectFileParseFlow } from './fileParseFlowCanvasModel';
import {
  createFlowEditorKeys,
  createFlowNode,
  flowEditorRows
} from './fileParseToolFlowModel';
it('projects real sequence order rather than a parent-to-all-children execution graph', () => {
  const body = createFlowNode('SEQUENCE', 'root');
  if (body.type !== 'SEQUENCE') throw Error('fixture');
  body.steps = [
    createFlowNode('TOOL', 'first'),
    createFlowNode('TOOL', 'second')
  ];
  const value = { schemaVersion: 'file-parse-tool-flow/v1' as const, body },
    keys = createFlowEditorKeys();
  const rows = flowEditorRows(value, keys),
    projection = projectFileParseFlow(value, keys);
  expect(projection.edges).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ source: rows[0]!.key, target: rows[1]!.key }),
      expect.objectContaining({ source: rows[1]!.key, target: rows[2]!.key })
    ])
  );
  expect(projection.edges).not.toContainEqual(
    expect.objectContaining({ source: rows[0]!.key, target: rows[2]!.key })
  );
  expect(
    projection.nodes.every(
      (node) => Number.isFinite(node.x) && Number.isFinite(node.y)
    )
  ).toBe(true);
});
it('projects branches and a synthetic merge without changing the logical Flow', () => {
  const body = createFlowNode('PARALLEL', 'parallel');
  if (body.type !== 'PARALLEL') throw Error('fixture');
  body.branches.push({ code: 'second', body: createFlowNode('TOOL', 'other') });
  const value = { schemaVersion: 'file-parse-tool-flow/v1' as const, body },
    before = JSON.stringify(value);
  const projection = projectFileParseFlow(value, createFlowEditorKeys());
  expect(projection.nodes).toContainEqual(
    expect.objectContaining({ label: '全部完成', synthetic: true })
  );
  expect(
    projection.edges.filter((edge) => edge.label?.startsWith('分支'))
  ).toHaveLength(2);
  expect(projection.edges.every((edge) => !edge.insertion)).toBe(true);
  expect(JSON.stringify(value)).toBe(before);
});

it('uses compact default-order entries for root and iteration scopes without changing their definition', () => {
  const root = createFlowNode('SEQUENCE', 'extract');
  const loop = createFlowNode('FOREACH', 'pages');
  const page = createFlowNode('SEQUENCE', 'page');
  if (
    root.type !== 'SEQUENCE' ||
    loop.type !== 'FOREACH' ||
    page.type !== 'SEQUENCE'
  )
    throw Error('fixture');
  page.steps = [
    createFlowNode('TOOL', 'inspect'),
    createFlowNode('PARALLEL', 'parallel')
  ];
  page.yield = {
    type: 'REFERENCE',
    from: 'NODE_OUTPUT',
    node: 'parallel',
    pointer: ''
  };
  loop.body = page;
  loop.parallelism = 2;
  root.steps = [loop, createFlowNode('TOOL', 'collect')];
  root.yield = {
    type: 'REFERENCE',
    from: 'NODE_OUTPUT',
    node: 'collect',
    pointer: ''
  };
  const value = {
    schemaVersion: 'file-parse-tool-flow/v1' as const,
    body: root
  };
  const before = JSON.stringify(value),
    wireBefore = serializeFileParseFlowDefinition(value),
    keys = createFlowEditorKeys();
  const projection = projectFileParseFlow(value, keys);
  expect(
    projection.nodes.find((node) => node.key === keys.get(root))
  ).toMatchObject({ label: '流程步骤', sequenceScope: 'root', height: 36 });
  expect(
    projection.nodes.find((node) => node.key === keys.get(page))
  ).toMatchObject({
    label: '每项步骤',
    sequenceScope: 'iteration',
    height: 36
  });
  expect(projection.nodes.map((node) => node.key)).not.toContain(
    `${keys.get(root)}::join`
  );
  expect(projection.nodes.map((node) => node.key)).not.toContain(
    `${keys.get(page)}::join`
  );
  expect(projection.edges).toContainEqual(
    expect.objectContaining({
      source: `${keys.get(page.steps[1]!)}::join`,
      target: `${keys.get(loop)}::join`
    })
  );
  expect(projection.edges).toContainEqual(
    expect.objectContaining({
      source: `${keys.get(loop)}::join`,
      target: keys.get(root.steps[1]!),
      insertion: { key: keys.get(loop), placement: 'after' }
    })
  );
  expect(JSON.stringify(value)).toBe(before);
  expect(projection.edges).toContainEqual(
    expect.objectContaining({
      source: keys.get(page),
      target: keys.get(page.steps[0]!),
      insertion: { key: keys.get(page.steps[0]!), placement: 'before' }
    })
  );
  expect(serializeFileParseFlowDefinition(value)).toBe(wireBefore);
});

it('keeps empty default scopes selectable and does not manufacture sequence nodes around direct tools', () => {
  const body = createFlowNode('SEQUENCE', 'empty'),
    keys = createFlowEditorKeys();
  const projection = projectFileParseFlow(
    { schemaVersion: 'file-parse-tool-flow/v1', body },
    keys
  );
  expect(projection.nodes).toHaveLength(1);
  expect(projection.nodes[0]).toMatchObject({
    key: keys.get(body),
    sequenceScope: 'root'
  });
  expect(projection.edges).toEqual([]);
  const loop = createFlowNode('FOREACH', 'pages');
  const direct = projectFileParseFlow(
    { schemaVersion: 'file-parse-tool-flow/v1', body: loop },
    keys
  );
  expect(direct.nodes.some((node) => node.sequenceScope)).toBe(false);
  expect(direct.nodes.map((node) => node.type)).toEqual([
    'FOREACH',
    'TOOL',
    'FOREACH'
  ]);
});

it('preserves explicit branch step groups and their output joins', () => {
  const body = createFlowNode('SWITCH', 'choice'),
    steps = createFlowNode('SEQUENCE', 'group');
  if (body.type !== 'SWITCH' || steps.type !== 'SEQUENCE')
    throw Error('fixture');
  steps.steps = [
    createFlowNode('TOOL', 'first'),
    createFlowNode('TOOL', 'last')
  ];
  body.default.body = steps;
  const keys = createFlowEditorKeys(),
    projection = projectFileParseFlow(
      { schemaVersion: 'file-parse-tool-flow/v1', body },
      keys
    );
  expect(
    projection.nodes.find((node) => node.key === keys.get(steps))
  ).toMatchObject({ label: '步骤组', height: 76 });
  expect(
    projection.nodes.find((node) => node.key === keys.get(steps))?.sequenceScope
  ).toBeUndefined();
  expect(projection.edges).toContainEqual(
    expect.objectContaining({
      source: `${keys.get(steps)}::join`,
      target: `${keys.get(body)}::join`
    })
  );
});

it('maps sequence entry, empty, intermediate and exit edges to their own logical insertion points', () => {
  const root = createFlowNode('SEQUENCE', 'root'),
    group = createFlowNode('SEQUENCE', 'group'),
    empty = createFlowNode('SEQUENCE', 'empty'),
    last = createFlowNode('TOOL', 'last');
  if (root.type !== 'SEQUENCE' || group.type !== 'SEQUENCE')
    throw Error('fixture');
  root.steps = [group];
  group.steps = [empty, last];
  const keys = createFlowEditorKeys();
  const { edges } = projectFileParseFlow(
    { schemaVersion: 'file-parse-tool-flow/v1', body: root },
    keys
  );
  const entry = (source: string, target: string) =>
    edges.find((edge) => edge.source === source && edge.target === target)
      ?.insertion;
  const a = keys.get(root),
    b = keys.get(group),
    c = keys.get(empty),
    d = keys.get(last);
  expect(entry(a, b)).toEqual({ key: b, placement: 'before' });
  expect(entry(b, c)).toEqual({ key: c, placement: 'before' });
  expect(entry(c, c + '::join')).toEqual({ key: c, placement: 'inside' });
  expect(entry(c + '::join', d)).toEqual({ key: c, placement: 'after' });
  expect(entry(d, b + '::join')).toEqual({ key: d, placement: 'after' });
});
