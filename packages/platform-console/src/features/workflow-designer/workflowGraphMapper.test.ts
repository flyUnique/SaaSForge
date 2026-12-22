import { describe, expect, it } from 'vitest';

import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { fromTemplateDetail, toTemplateDraft } from './workflowGraphMapper';

describe('workflowGraphMapper', () => {
  it('roundtrips explicit node types even when legacy extension is absent or contradictory', () => {
    const detail = templateDetail();
    detail.nodes = (['START', 'TOOL', 'END'] as const).map((nodeType, index) => ({ ...detail.nodes[0], nodeKey: `node-${index}`, nodeType, extension: index === 1 ? { nodeType: 'FORM' } : {} }));
    const document = fromTemplateDetail(detail);
    expect(document.nodes.map(node => node.nodeType)).toEqual(['START', 'TOOL', 'END']);
    expect(toTemplateDraft(document).nodes.map(node => node.nodeType)).toEqual(['START', 'TOOL', 'END']);
  });

  it.each([null, {}, 'ports', [null], [{ portKey: 'out', direction: 'side' }], [{ portKey: '', direction: 'output' }], [{ portKey: 'out', direction: 'output', label: 1 }]])('rejects malformed declared ports %j without discarding entries', (ports) => {
    const detail = templateDetail();
    detail.nodes[0].extension.ports = ports;
    expect(() => fromTemplateDetail(detail)).toThrow('Workflow ports are invalid');
  });

  it('uses current default ports only when the optional declaration is absent', () => {
    const detail = templateDetail();
    delete detail.nodes[0].extension.ports;
    expect(fromTemplateDetail(detail).nodes[0].ports).toEqual([{ portKey: 'success', label: '成功', direction: 'output' }]);
    detail.nodes[0].extension.ports = [];
    expect(fromTemplateDetail(detail).nodes[0].ports).toEqual([]);
  });

  it('maps graph template detail to designer document and back to draft request', () => {
    const document = fromTemplateDetail(templateDetail());

    expect(document.nodes.map((node) => node.nodeKey)).toEqual(['start', 'collect']);
    expect(document.nodes[0].position).toEqual({ x: 80, y: 120 });
    expect(document.edges[0]).toMatchObject({
      edgeKey: 'start_to_collect',
      sourceNodeKey: 'start',
      sourcePort: 'success',
      targetNodeKey: 'collect'
    });

    const draft = toTemplateDraft(document);

    expect(draft.flowMode).toBe('GRAPH');
    expect(draft.graphDefinition.edges[0].edgeKey).toBe('start_to_collect');
    expect(draft.graphDefinition.designerPayload.nodes).toEqual(expect.objectContaining({
      start: expect.objectContaining({ x: 80, y: 120 })
    }));
    expect(draft.nodes[0].extension).toEqual(expect.objectContaining({
      ports: expect.arrayContaining([expect.objectContaining({ portKey: 'success' })])
    }));
  });

  it('round-trips unknown edge metadata and display groups when saving a draft', () => {
    const detail = templateDetail();
    detail.graphDefinition.edges[0] = { ...detail.graphDefinition.edges[0], future: { rule: ['keep'] } } as typeof detail.graphDefinition.edges[number];
    detail.graphDefinition.designerPayload.displayGroups = [{ id: 'g1', title: '资料', description: '仅展示', nodeKeys: ['collect'] }];
    const draft = toTemplateDraft(fromTemplateDetail(detail));
    expect(draft.graphDefinition.edges[0]).toMatchObject({ future: { rule: ['keep'] } });
    expect(draft.graphDefinition.designerPayload.displayGroups).toEqual([{ id: 'g1', title: '资料', description: '仅展示', nodeKeys: ['collect'] }]);
  });

  it('creates stable default layout when designer payload has no coordinates', () => {
    const detail = {
      ...templateDetail(),
      graphDefinition: { ...templateDetail().graphDefinition, designerPayload: {} }
    };

    const document = fromTemplateDetail(detail);

    expect(document.nodes[0].position).toEqual({ x: 80, y: 120 });
    expect(document.nodes[1].position).toEqual({ x: 360, y: 120 });
  });

  it('round-trips explicit undersized legacy node layouts without rewriting persisted sizes', () => {
    const detail = templateDetail();
    detail.nodes.push({
      ...detail.nodes[1],
      nodeKey: 'end',
      nodeType: 'END',
      nodeName: 'End',
      viewCode: 'end',
      sortNo: 30,
      extension: {}
    });
    detail.graphDefinition.designerPayload = {
      nodes: {
        start: { x: 80, y: 120, width: 180, height: 72 },
        collect: { x: 360, y: 120, width: 220, height: 80 },
        end: { x: 640, y: 120, width: 180, height: 72 }
      }
    };

    const document = fromTemplateDetail(detail);

    expect(document.nodes.map((node) => node.size)).toEqual([
      { width: 180, height: 72 },
      { width: 220, height: 80 },
      { width: 180, height: 72 }
    ]);
    expect(document.nodes.map((node) => node.position)).toEqual([
      { x: 80, y: 120 },
      { x: 360, y: 120 },
      { x: 640, y: 120 }
    ]);
    expect(toTemplateDraft(document).graphDefinition.designerPayload.nodes).toEqual({
      start: { x: 80, y: 120, width: 180, height: 72 },
      collect: { x: 360, y: 120, width: 220, height: 80 },
      end: { x: 640, y: 120, width: 180, height: 72 }
    });
  });

  it('uses node-type minimum sizes when persisted dimensions are missing or invalid', () => {
    const detail = templateDetail();
    detail.graphDefinition.designerPayload = {
      nodes: {
        start: { x: 80, y: 120 },
        collect: { x: 360, y: 120, width: '220', height: Number.NaN }
      }
    };

    const document = fromTemplateDetail(detail);

    expect(document.nodes.map((node) => node.size)).toEqual([
      { width: 180, height: 88 },
      { width: 232, height: 116 }
    ]);
  });


  it('preserves existing graph edges, explicit ports, unknown config and custom layout on round trip', () => {
    const detail = templateDetail();
    detail.nodes[0] = {
      ...detail.nodes[0],
      config: { legacyStartSetting: { enabled: true } },
      extension: {
        nodeType: 'START',
        legacyRenderer: 'v1',
        ports: [{ portKey: 'success', label: '继续', direction: 'output' }]
      }
    };
    detail.nodes[1] = {
      ...detail.nodes[1],
      nodeName: 'End',
      viewCode: 'end',
      config: { legacyEndSetting: ['keep-me'] },
      extension: {
        nodeType: 'END',
        legacyRenderer: 'v2',
        ports: [{ portKey: 'in', label: '进入', direction: 'input' }]
      }
    };
    detail.graphDefinition.designerPayload = {
      nodes: {
        start: { x: 24, y: 36, width: 196, height: 88, legacyAnchor: 'east' },
        collect: { x: 512, y: 240, width: 244, height: 132 }
      },
      legacyViewport: { scale: 0.8 },
      futureExtension: { enabled: true }
    };

    const draft = toTemplateDraft(fromTemplateDetail(detail));

    expect(draft.graphDefinition.edges).toEqual(detail.graphDefinition.edges);
    expect(draft.nodes[0]).toMatchObject({
      config: { legacyStartSetting: { enabled: true } },
      extension: {
        nodeType: 'START',
        legacyRenderer: 'v1',
        ports: [{ portKey: 'success', label: '继续', direction: 'output' }]
      }
    });
    expect(draft.nodes[1]).toMatchObject({
      config: { legacyEndSetting: ['keep-me'] },
      extension: {
        nodeType: 'END',
        legacyRenderer: 'v2',
        ports: [{ portKey: 'in', label: '进入', direction: 'input' }]
      }
    });
    expect(draft.graphDefinition.designerPayload.nodes).toEqual({
      start: { x: 24, y: 36, width: 196, height: 88, legacyAnchor: 'east' },
      collect: { x: 512, y: 240, width: 244, height: 132 }
    });
    expect(draft.graphDefinition.designerPayload).toEqual(expect.objectContaining({
      legacyViewport: { scale: 0.8 },
      futureExtension: { enabled: true }
    }));
  });
});

function templateDetail(): WorkflowTemplateDetail {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      {
        nodeKey: 'start',
        nodeType: 'START',
        nodeName: 'Start',
        ownerType: 'PLATFORM',
        viewCode: 'start',
        sortNo: 10,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {}
      },
      {
        nodeKey: 'collect',
        nodeType: 'FORM',
        nodeName: 'Collect information',
        ownerType: 'CUSTOMER',
        viewCode: 'collect-form',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: { submit: true },
        config: { schema: { type: 'object' } },
        extension: {}
      }
    ],
    graphDefinition: {
      edges: [
        {
          edgeKey: 'start_to_collect',
          sourceNodeKey: 'start',
          sourcePort: 'success',
          targetNodeKey: 'collect',
          inputMapping: {}
        }
      ],
      limits: { maxNodeExecutions: 20 },
      designerPayload: {
        nodes: {
          start: { x: 80, y: 120, width: 180, height: 72 },
          collect: { x: 360, y: 120, width: 220, height: 80 }
        }
      }
    }
  };
}
