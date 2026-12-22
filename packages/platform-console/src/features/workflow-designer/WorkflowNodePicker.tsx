import { Button, Input, type InputRef } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowNodeSource } from './workflowGraphDocument';
import type { WorkflowDesignerPoint, WorkflowUnavailableNodeTypes } from './workflowDesignerModel';
import { WORKFLOW_NODE_DEFINITIONS } from './workflowNodeRegistry';

type PickerLocation = { anchor?: WorkflowDesignerPoint; position?: WorkflowDesignerPoint };
export type WorkflowNodePickerRequest = PickerLocation & (
  | { kind: 'source'; source: WorkflowNodeSource; sourceLabel?: string }
  | { kind: 'edge'; edgeKey: string }
  | { kind: 'blank' }
);
export type WorkflowNodePickerSelection =
  | { type: WorkflowNodeType; source?: WorkflowNodeSource; position?: WorkflowDesignerPoint }
  | { type: WorkflowNodeType; edgeKey: string };

type WorkflowNodePickerProps = {
  request: WorkflowNodePickerRequest;
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes;
  recentTypes?: WorkflowNodeType[];
  onClose: () => void;
  onSelect: (selection: WorkflowNodePickerSelection) => void;
};

export function WorkflowNodePicker({ request, unavailableNodeTypes, recentTypes = [], onClose, onSelect }: WorkflowNodePickerProps) {
  const [query, setQuery] = useState('');
  const inputRef = useRef<InputRef>(null);
  useEffect(() => {
    inputRef.current?.focus();
    const close = (event: KeyboardEvent) => {
      if (event.key === 'Escape') { event.stopPropagation(); onClose(); }
    };
    window.addEventListener('keydown', close);
    return () => window.removeEventListener('keydown', close);
  }, [onClose]);
  const normalizedQuery = query.trim().toLocaleLowerCase();
  function unavailableReason(definition: typeof WORKFLOW_NODE_DEFINITIONS[number]) {
    return unavailableNodeTypes?.[definition.type]
      ?? (definition.availability !== 'available' ? '当前运行环境暂不支持此节点' : undefined)
      ?? (request.kind === 'edge' && definition.type === 'END' ? '结束节点没有输出端口，不能插入连线' : undefined);
  }
  const definitions = WORKFLOW_NODE_DEFINITIONS.filter((definition) => definition.availability === 'available' && definition.type !== 'START'
    && (!normalizedQuery || `${definition.type} ${definition.label} ${definition.description}`.toLocaleLowerCase().includes(normalizedQuery)))
    .sort((a, b) => Number(Boolean(unavailableReason(a))) - Number(Boolean(unavailableReason(b)))
      || Number(recentTypes.includes(b.type)) - Number(recentTypes.includes(a.type)));

  return (
    <div className="workflow-node-picker" role="dialog" aria-modal="false" aria-label="选择下一节点" style={request.anchor ? { left: request.anchor.x, top: request.anchor.y, right: 'auto', transform: 'none' } : undefined}>
      <div className="workflow-node-picker__header">
        <div>
          <strong>{request.kind === 'edge' ? '插入节点' : request.kind === 'blank' ? '添加节点' : '添加下一节点'}</strong>
          <span>{request.kind === 'edge' ? '先预览，再确认插入' : request.kind === 'source' ? `从 ${request.sourceLabel ?? request.source.portKey} 继续` : '选择步骤类型 · Esc 取消'}</span>
        </div>
        <Button htmlType="button" aria-label="关闭节点选择器" onClick={onClose}>×</Button>
      </div>
      <Input ref={inputRef} type="search" aria-label="搜索可添加节点" placeholder="搜索节点类型" value={query} onChange={(event) => setQuery(event.target.value)} />
      <div className="workflow-node-picker__grid">
        {definitions.map((definition) => {
          const reason = unavailableReason(definition);
          return <button key={definition.type} type="button" disabled={Boolean(reason)} title={reason} onClick={() => onSelect(request.kind === 'edge'
            ? { type: definition.type, edgeKey: request.edgeKey }
            : { type: definition.type, ...(request.kind === 'source' ? { source: request.source } : {}), ...(request.position ? { position: request.position } : {}) })}>
            <span style={{ background: definition.tint, color: definition.color }} aria-hidden="true">+</span>
            <strong>{definition.label}</strong>
            <small>{reason ?? definition.description}</small>
            {recentTypes.includes(definition.type) ? <small className="workflow-node-picker__recent">最近使用</small> : null}
          </button>;
        })}
        {definitions.length === 0 ? <p role="status">没有匹配的节点</p> : null}
      </div>
    </div>
  );
}
