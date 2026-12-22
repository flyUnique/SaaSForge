import { describe, expect, it } from 'vitest';

import {
  buildWorkflowTemplateExportPayload,
  parseWorkflowTemplateImportPayload,
  serializeWorkflowTemplateExportPayload
} from './workflowTemplateImportExport';
import type { WorkflowTemplateDetail } from '../../entities/workflow/types';

describe('workflowTemplateImportExport', () => {
  it('builds a portable export payload from a template detail', () => {
    const payload = buildWorkflowTemplateExportPayload(templateDetail(), '2026-08-26T10:00:00.000Z');

    expect(payload).toEqual({
      format: 'platform.workflow-template.v2',
      exportedAt: '2026-08-26T10:00:00.000Z',
      flowCode: 'agent-onboarding',
      sourceVersion: 2,
      template: {
        flowName: 'Agent onboarding',
        metadataScope: 'APP',
        flowMode: 'GRAPH',
        nodes: [
          expect.objectContaining({ nodeKey: 'approval', nodeName: 'Approval' })
        ],
        graphDefinition: expect.objectContaining({
          designerPayload: {
            nodes: {
              approval: { x: 80, y: 120, width: 180, height: 72 }
            }
          }
        })
      }
    });
  });

  it('parses a portable export payload for draft import', () => {
    const serialized = serializeWorkflowTemplateExportPayload(
      buildWorkflowTemplateExportPayload(templateDetail(), '2026-08-26T10:00:00.000Z')
    );

    expect(parseWorkflowTemplateImportPayload(serialized)).toEqual({
      flowCode: 'agent-onboarding',
      template: expect.objectContaining({
        flowName: 'Agent onboarding',
        metadataScope: 'APP',
        flowMode: 'GRAPH'
      })
    });
  });

  it('rejects a payload carrying the previous export format', () => {
    const payload = buildWorkflowTemplateExportPayload(templateDetail());

    expect(() => parseWorkflowTemplateImportPayload(JSON.stringify({
      ...payload,
      format: 'saasforge.workflow-template.v1'
    }))).toThrow('Workflow template import payload is invalid');
  });

  it('rejects an envelope missing the current export format', () => {
    const { flowCode, template } = buildWorkflowTemplateExportPayload(templateDetail());

    expect(() => parseWorkflowTemplateImportPayload(JSON.stringify({ flowCode, template })))
      .toThrow('Workflow template import payload is invalid');
  });

  it('rejects a raw draft instead of the export envelope', () => {
    const { flowCode, template } = buildWorkflowTemplateExportPayload(templateDetail());

    expect(() => parseWorkflowTemplateImportPayload(JSON.stringify({ flowCode, ...template })))
      .toThrow('Workflow template import payload is invalid');
  });

  it('rejects import payloads without flow code', () => {
    expect(() => parseWorkflowTemplateImportPayload(JSON.stringify({
      format: 'platform.workflow-template.v2',
      template: {}
    }))).toThrow('Workflow template import payload is invalid');
  });
});

function templateDetail(): WorkflowTemplateDetail {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 2,
    status: 'PUBLISHED',
    nodes: [
      {
        nodeKey: 'approval',
        nodeType: 'APPROVAL',
        nodeName: 'Approval',
        ownerType: 'PLATFORM',
        viewCode: 'approval',
        sortNo: 20,
        required: true,
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {

          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'approve', label: 'approve', direction: 'output' },
            { portKey: 'reject', label: 'reject', direction: 'output' }
          ]
        }
      }
    ],
    graphDefinition: {
      edges: [],
      limits: {},
      designerPayload: {
        nodes: {
          approval: { x: 80, y: 120, width: 180, height: 72 }
        }
      }
    }
  };
}
