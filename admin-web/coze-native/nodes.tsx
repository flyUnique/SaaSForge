import { useLayoutEffect } from 'react';

import {
  useCurrentEntity,
  WorkflowNodePortsData,
  type FormMetaV2,
} from '@flowgram-adapter/free-layout-editor';
import { StandardNodeType, useWorkflowNode, type WorkflowNodeRegistry } from '@coze-workflow/base';
import { DEFAULT_NODE_META_PATH, DEFAULT_NODE_SIZE } from '@coze-workflow/nodes';

import { getTemplates, type NodeSummary, type Port as SaaSForgePort } from '@/saasforge-bridge';
import { Field } from '@/components/node-render/node-render-new/fields/field';
import { Port } from '@/components/node-render/node-render-new/fields/port';
import { fireNodeTitleChange } from '@/node-registries/common/effects';

type SaaSForgeNodeData = {
  nodeMeta?: { title: string; description: string };
  saasforgePorts?: SaaSForgePort[];
  saasforgeSummary?: NodeSummary[];
  saasforgeOrigin?: string;
  saasforgeStatus?: { label: string; tone: string };
};

export function SaaSForgeNodeContent({ className }: { className: string }) {
  const node = useCurrentEntity();
  const { data } = useWorkflowNode();
  const { saasforgePorts = [], saasforgeSummary = [], saasforgeStatus } = (data ?? {}) as SaaSForgeNodeData;
  const inputs = saasforgePorts.filter(port => port.direction === 'input');
  const outputs = saasforgePorts.filter(port => port.direction === 'output');
  const ports = node.getData<WorkflowNodePortsData>(WorkflowNodePortsData);

  useLayoutEffect(() => {
    ports.updateStaticPorts([
      ...inputs.map(port => ({ type: 'input' as const, portID: port.portKey })),
      ...(outputs.length === 1 ? [{ type: 'output' as const, portID: outputs[0].portKey }] : []),
    ]);
  }, [ports, saasforgePorts]);

  return (
    <div className={className} data-saasforge-node={node.id} data-saasforge-status={saasforgeStatus?.tone}>
      {saasforgeStatus && <Field label="运行状态"><span>{saasforgeStatus.label}</span></Field>}
      {saasforgeSummary.map(item => <Field key={item.label} label={item.label} contentClassName="w-full"><span className="truncate">{item.value}</span></Field>)}
      {outputs.length > 1 && outputs.map(port => (
        <Field key={port.portKey} label={port.label} contentClassName="w-full">
          <span className="coz-fg-secondary">{port.portKey}</span>
          <Port id={port.portKey} type="output" />
        </Field>
      ))}
    </div>
  );
}

export function saasforgeNodeRegistries(): WorkflowNodeRegistry[] {
  return getTemplates().map(template => {
    const type = template.type as StandardNodeType;
    const start = type === StandardNodeType.Start;
    const end = type === StandardNodeType.End;
    const formMeta: FormMetaV2<SaaSForgeNodeData> = {
      render: () => null,
      formatOnInit: (value?: SaaSForgeNodeData) => ({
        nodeMeta: { title: template.title, description: template.description },
        saasforgePorts: template.saasforgePorts,
        saasforgeSummary: template.saasforgeSummary,
        ...value,
      }),
      effect: { nodeMeta: fireNodeTitleChange },
    };
    return {
      type,
      meta: {
        nodeDTOType: type,
        size: { width: DEFAULT_NODE_SIZE.width, height: 88 },
        nodeMetaPath: DEFAULT_NODE_META_PATH,
        useDynamicPort: true,
        defaultPorts: template.saasforgePorts.map(port => ({ type: port.direction, portID: port.portKey })),
        isStart: start,
        isNodeEnd: end,
        copyDisable: start,
        deleteDisable: start,
        headerReadonly: start || end,
      },
      formMeta,
    };
  });
}
