import type {
  WorkflowTemplateDetail,
  WorkflowNodeType
} from '../../../packages/platform-console/src/entities/workflow/types';
import { defaultPortsForNodeType } from '../../../packages/platform-console/src/features/workflow-designer/workflowGraphMapper';
import {
  createNativeCondition,
  createNativeConditionRule
} from '../../../packages/platform-console/src/features/workflow-designer/workflowNativeCondition';
import type { Fields } from './runtime';

export type Template = WorkflowTemplateDetail & { id: string; revision: string; updatedAt: string };

const node = (nodeKey: string, nodeName: string, nodeType: WorkflowNodeType, sortNo: number, config: Fields = {}) => ({
  nodeKey,
  nodeName,
  nodeType,
  sortNo,
  config,
  ownerType: 'PLATFORM',
  viewCode: nodeKey,
  required: true,
  nextRules: {},
  actionSchema: nodeType === 'FORM' ? { actions: ['SAVE_DRAFT', 'SUBMIT'] } : {},
  extension: { ports: defaultPortsForNodeType(nodeType) }
});
const edge = (sourceNodeKey: string, targetNodeKey: string, sourcePort = 'success') => ({
  edgeKey: [sourceNodeKey, targetNodeKey, sourcePort].join('-'),
  sourceNodeKey,
  targetNodeKey,
  sourcePort,
  inputMapping: {}
});

export function demoWorkflow(
  flowCode: string,
  flowName: string,
  id: string,
  metadataScope: 'TENANT' | 'APP',
  review: boolean
): Template {
  const updatedAt = new Date().toISOString();
  const fields = review ? [{ path: 'title', type: 'STRING', required: true, nullable: false }] : [];
  const nodes = [
    node('start', '开始', 'START', 10, {
      startInput: { schemaVersion: 1, mode: review ? 'DECLARED' : 'EMPTY', fields }
    })
  ];
  if (review)
    nodes.push(
      node('collect', '填写申请', 'FORM', 20, {
        form: {
          formCode: metadataScope === 'TENANT' ? 'team_request' : 'request_review',
          schemaVersion: 1,
          fields: [
            { key: 'reason', label: '申请说明', type: 'TEXT', storage: 'CORE', sensitivity: 'NORMAL', required: true },
            {
              key: 'verified',
              label: metadataScope === 'TENANT' ? '已核对团队信息' : '已核对信息',
              type: 'BOOLEAN',
              storage: 'CORE',
              sensitivity: 'NORMAL',
              required: false
            }
          ]
        }
      }),
      node('review', '审核申请', 'APPROVAL', 30, {
        policy: { mode: 'FIRST_DECISION' },
        assigneePolicy: { userIds: ['1001'] },
        deadline: { mode: 'RELATIVE', seconds: 86400 }
      })
    );
  nodes.push(node('end', review ? '审批通过' : '结束', 'END', 40));
  if (review) nodes.push(node('rejected', '审批拒绝', 'END', 50));
  const graphDefinition = {
    edges: review
      ? [
          edge('start', 'collect'),
          edge('collect', 'review'),
          edge('review', 'end', 'approved'),
          edge('review', 'rejected', 'rejected')
        ]
      : [edge('start', 'end')],
    limits: {},
    designerPayload: {
      nodes: Object.fromEntries(
        nodes.map((item, i) => [
          item.nodeKey,
          {
            x: 96 + 310 * Math.min(i, 3),
            y: i === 4 ? 350 : 160,
            width: 232,
            height: 116
          }
        ])
      )
    }
  };
  return {
    id,
    flowCode,
    flowName,
    metadataScope,
    flowMode: 'GRAPH',
    nodes,
    graphDefinition,
    status: review ? 'PUBLISHED' : 'DRAFT',
    publishedAt: review ? updatedAt : undefined,
    updatedAt,
    revision: '1',
    version: 1
  };
}

export function expenseWorkflow(): Template {
  const end = (action: string) => ({
    end: {
      mode: 'CUSTOM',
      fields: [
        { name: 'action', source: 'CONSTANT', type: 'STRING', value: action },
        { name: 'total', source: 'INPUT_FIELD', type: 'NUMBER', path: 'amount' }
      ]
    }
  });
  return {
    id: '7104',
    flowCode: 'expense-check',
    flowName: '费用核对',
    flowMode: 'GRAPH',
    metadataScope: 'APP',
    status: 'DRAFT',
    updatedAt: new Date().toISOString(),
    revision: '1',
    version: 1,
    nodes: [
      node('start', '开始', 'START', 10, {
        startInput: {
          schemaVersion: 1,
          mode: 'DECLARED',
          fields: [{ path: 'total', type: 'NUMBER', required: true, nullable: false }]
        }
      }),
      node('check', '判断金额', 'CONDITION', 20, {
        condition: {
          ...createNativeCondition(),
          rules: [
            {
              ...createNativeConditionRule(1),
              builderDefinition: { field: 'input.amount', operator: 'GREATER_THAN', value: 50 }
            }
          ]
        }
      }),
      node('review', '复核', 'END', 30, end('提交复核')),
      node('finish', '归档', 'END', 40, end('直接归档'))
    ],
    graphDefinition: {
      limits: {},
      designerPayload: {
        nodes: {
          start: { x: 42, y: 210 },
          check: { x: 334, y: 210 },
          review: { x: 640, y: 90 },
          finish: { x: 640, y: 350 }
        }
      },
      edges: [
        { ...edge('start', 'check'), inputMapping: { amount: { source: '$.total', required: true } } },
        edge('check', 'review', 'true'),
        edge('check', 'finish', 'false')
      ]
    }
  };
}
