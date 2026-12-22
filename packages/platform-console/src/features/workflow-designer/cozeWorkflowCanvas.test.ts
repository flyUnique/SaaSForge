import { describe, expect, it } from 'vitest';

import { applyCozeWorkflowCanvas, toCozeWorkflowCanvas } from './cozeWorkflowCanvas';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';

function fixture(): WorkflowDesignerDocument {
  const document: WorkflowDesignerDocument = {
    metadataScope: 'APP',
    flowCode: 'service-flow',
    flowName: '服务工作流',
    version: 7,
    status: 'DRAFT',
    flowMode: 'GRAPH',
    nodes: [],
    edges: [],
    limits: { maxExecutions: 10 },
    designerPayload: { futureLayout: { zoom: 2 } }
  };
  for (const type of ['START', 'LOOP', 'HTTP', 'END'] as const) {
    const node = createWorkflowDesignerNode(document, type, { x: 40 + document.nodes.length * 300, y: 100 });
    document.nodes.push({ ...node, config: { ...node.config, localOption: type } });
  }
  const [start, loop, http, end] = document.nodes;
  document.edges = [
    { edgeKey: 'entry', sourceNodeKey: start.nodeKey, sourcePort: 'success', targetNodeKey: loop.nodeKey, inputMapping: {} },
    { edgeKey: 'body', sourceNodeKey: loop.nodeKey, sourcePort: 'body', targetNodeKey: http.nodeKey, inputMapping: { value: { source: 'request' } } },
    { edgeKey: 'back', sourceNodeKey: http.nodeKey, sourcePort: 'success', targetNodeKey: loop.nodeKey, inputMapping: {} },
    { edgeKey: 'done', sourceNodeKey: loop.nodeKey, sourcePort: 'done', targetNodeKey: end.nodeKey, inputMapping: {} }
  ];
  return document;
}

describe('Coze workflow canvas projection', () => {
  it('round-trips SaaSForge ports, loop return edges and private node configuration', () => {
    const document = fixture();
    const canvas = toCozeWorkflowCanvas(document);
    expect(JSON.stringify(canvas)).not.toContain('localOption');
    expect(canvas.edges).toHaveLength(4);
    canvas.edges.reverse();
    canvas.nodes.reverse();
    expect(applyCozeWorkflowCanvas(document, canvas)).toEqual(document);
  });

  it('saves a native node description alongside existing extension data and copies it with the node', () => {
    const document = fixture();
    const original = document.nodes[2];
    original.extension = { ...original.extension, keep: { custom: true } };
    const canvas = toCozeWorkflowCanvas(document);
    canvas.nodes[2].data.nodeMeta.description = '调用已发布的端点配置';
    const edited = applyCozeWorkflowCanvas(document, canvas);
    expect(edited.nodes[2].extension).toMatchObject({ keep: { custom: true }, description: '调用已发布的端点配置' });
    const projected = toCozeWorkflowCanvas(edited);
    projected.nodes.push({ ...projected.nodes[2], id: 'httpcopy' });
    const copied = applyCozeWorkflowCanvas(edited, projected);
    expect(copied.nodes.find(node => node.nodeKey === 'httpcopy')?.extension).toEqual(edited.nodes[2].extension);
  });

  it('keeps dangling and duplicate edges from an incomplete stored draft', () => {
    const document = fixture();
    const [entry] = document.edges;
    document.edges.splice(1, 0,
      { ...entry, edgeKey: 'duplicate', inputMapping: { keep: true } },
      { ...entry, edgeKey: 'dangling', targetNodeKey: 'missing', inputMapping: { keep: 'future' } }
    );
    const canvas = toCozeWorkflowCanvas(document);
    expect(canvas.edges).toHaveLength(4);
    expect(applyCozeWorkflowCanvas(document, canvas)).toEqual(document);
  });

  it('round-trips a persisted key reserved by the native graph library', () => {
    const document = fixture();
    const previous = document.nodes[0].nodeKey;
    document.nodes[0].nodeKey = 'root';
    document.edges[0].sourceNodeKey = 'root';
    const canvas = toCozeWorkflowCanvas(document);
    expect(canvas.nodes[0].id).not.toBe('root');
    expect(canvas.edges[0].sourceNodeID).toBe(canvas.nodes[0].id);
    expect(document.nodes[0].nodeKey).not.toBe(previous);
    expect(applyCozeWorkflowCanvas(document, canvas)).toEqual(document);
  });

  it('commits a drag without resetting fields changed concurrently in the inspector', () => {
    const document = fixture();
    const canvas = toCozeWorkflowCanvas(document);
    const existing = document.nodes[2];
    existing.config.localOption = 'latest';
    canvas.nodes[2].meta.position.x += 180;
    expect(applyCozeWorkflowCanvas(document, canvas).nodes[2]).toEqual({
      ...existing,
      position: { x: existing.position.x + 100, y: existing.position.y }
    });
  });

  it('preserves edge mapping when inserting a node on a connected path', () => {
    const document = fixture();
    const canvas = toCozeWorkflowCanvas(document);
    const replaced = canvas.edges[1];
    const node = { ...canvas.nodes[2], id: '20008100' };
    canvas.nodes.push(node);
    canvas.edges.splice(1, 1, { ...replaced, targetNodeID: node.id }, {
      sourceNodeID: node.id,
      sourcePortID: 'success',
      targetNodeID: replaced.targetNodeID,
      targetPortID: replaced.targetPortID
    });
    const next = applyCozeWorkflowCanvas(document, canvas);
    expect(next.nodes.find(item => item.nodeKey === node.id)).toMatchObject({ nodeType: 'HTTP' });
    expect(next.edges.find(edge => edge.targetNodeKey === document.nodes[2].nodeKey && edge.sourceNodeKey === node.id)).toMatchObject({
      inputMapping: document.edges[1].inputMapping,
      edgeKey: 'body'
    });
  });

  it('preserves local settings and edge mappings when copying a connected selection', () => {
    const document = fixture();
    const canvas = toCozeWorkflowCanvas(document);
    const [loop, http] = canvas.nodes.slice(1, 3);
    canvas.nodes.push({ ...loop, id: 'loopcopy' }, { ...http, id: 'httpcopy' });
    canvas.edges.push({ ...canvas.edges[1], sourceNodeID: 'loopcopy', targetNodeID: 'httpcopy' });
    const next = applyCozeWorkflowCanvas(document, canvas);
    expect(next.nodes.find(node => node.nodeKey === 'httpcopy')?.config).toEqual(document.nodes[2].config);
    const edge = next.edges.find(item => item.targetNodeKey === 'httpcopy');
    expect(edge?.edgeKey).not.toBe(document.edges[1].edgeKey);
    expect(edge?.inputMapping).toEqual(document.edges[1].inputMapping);
  });

  it('rejects an invalid canvas transaction without dropping the original graph', () => {
    const document = fixture();
    const canvas = toCozeWorkflowCanvas(document);
    canvas.edges[0].sourcePortID = 'unknown';
    expect(() => applyCozeWorkflowCanvas(document, canvas)).toThrow();
    expect(document.edges[0].sourcePort).toBe('success');
  });
});
