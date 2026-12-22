import { Button, Input } from 'antd';
import { useMemo, useState, type CSSProperties, type DragEvent } from 'react';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowUnavailableNodeTypes } from './workflowDesignerModel';
import type { WorkflowNodeCategory } from './workflowNodeInspectorModel';
import {
  WORKFLOW_NODE_DEFINITIONS,
  type WorkflowNodeDefinition
} from './workflowNodeRegistry';

export const WORKFLOW_NODE_DRAG_MIME = 'application/x-saasforge-workflow-node';

type WorkflowNodeLibraryProps = {
  editable: boolean;
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes;
  onAdd: (nodeType: WorkflowNodeType) => void;
  onDragStart?: (nodeType: WorkflowNodeType, event: DragEvent<HTMLButtonElement>) => void;
};

type CategoryFilter = 'all' | WorkflowNodeCategory;

const categoryOptions: Array<{ value: CategoryFilter; label: string }> = [
  { value: 'all', label: '全部' },
  { value: 'control', label: '控制流' },
  { value: 'human', label: '人工协作' },
  { value: 'automation', label: '自动化' },
  { value: 'ai', label: 'AI' }
];

export function WorkflowNodeLibrary({
  editable,
  unavailableNodeTypes,
  onAdd,
  onDragStart
}: WorkflowNodeLibraryProps) {
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState<CategoryFilter>('all');
  const visibleDefinitions = useMemo(() => {
    const normalizedQuery = query.trim().toLocaleLowerCase();
    return WORKFLOW_NODE_DEFINITIONS.filter((definition) => (
      definition.availability === 'available'
        && (category === 'all' || definition.category === category)
        && (!normalizedQuery || searchableText(definition).includes(normalizedQuery))
    ));
  }, [category, query]);

  return (
    <div className="workflow-node-library">
      <div className="workflow-node-library__search">
        <span aria-hidden="true">⌕</span>
        <Input
          type="search"
          aria-label="搜索节点"
          placeholder="搜索节点"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
        />
      </div>
      <div className="workflow-node-library__categories" aria-label="节点分类">
        {categoryOptions.map((option) => (
          <Button
            key={option.value}
            htmlType="button"
            aria-pressed={category === option.value}
            onClick={() => setCategory(option.value)}
          >
            {option.label}
          </Button>
        ))}
      </div>
      <div className="workflow-node-library__list" aria-live="polite">
        {visibleDefinitions.length > 0 ? visibleDefinitions.map((definition) => {
          const disabledReason = nodeDisabledReason(definition, editable, unavailableNodeTypes);
          return (
            <button
              key={definition.type}
              type="button"
              className="workflow-node-library__item"
              disabled={Boolean(disabledReason)}
              draggable={!disabledReason}
              onClick={() => {
                if (!disabledReason) {
                  onAdd(definition.type);
                }
              }}
              onDragStart={(event) => {
                if (disabledReason) {
                  event.preventDefault();
                  return;
                }
                event.dataTransfer.effectAllowed = 'copy';
                event.dataTransfer.setData(WORKFLOW_NODE_DRAG_MIME, definition.type);
                onDragStart?.(definition.type, event);
              }}
            >
              <span
                className="workflow-node-library__icon"
                style={{ '--workflow-library-accent': definition.color } as CSSProperties}
                aria-hidden="true"
              >
                {nodeMonogram(definition.type)}
              </span>
              <span className="workflow-node-library__copy">
                <strong>{definition.label}</strong>
                <span>{disabledReason ?? definition.description}</span>
              </span>
              {!disabledReason && editable ? <span className="workflow-node-library__drag" aria-hidden="true">⋮⋮</span> : null}
            </button>
          );
        }) : (
          <p className="workflow-node-library__empty">没有匹配的节点</p>
        )}
      </div>
    </div>
  );
}

function searchableText(definition: WorkflowNodeDefinition) {
  return `${definition.type} ${definition.label} ${definition.description}`.toLocaleLowerCase();
}

function nodeDisabledReason(
  definition: WorkflowNodeDefinition,
  editable: boolean,
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes
) {
  if (!editable) {
    return '当前版本只读';
  }
  const unavailableReason = unavailableNodeTypes?.[definition.type];
  if (unavailableReason) {
    return unavailableReason;
  }
  if (definition.type === 'START') {
    return '开始节点由流程自动创建';
  }
  if (definition.availability === 'runtime-disabled') {
    return '运行时暂未支持';
  }
  return undefined;
}

function nodeMonogram(nodeType: WorkflowNodeType) {
  const monograms: Partial<Record<WorkflowNodeType, string>> = {
    START: '▶',
    END: '■',
    FORM: '▤',
    CONDITION: '◇',
    FORK: '⑂',
    JOIN: '⑃',
    LOOP: '↻',
    WAIT: '◷',
    APPROVAL: '✓',
    TOOL: '⚙',
    AGENT: 'AI',
    SANDBOX: '>_',
    HTTP: 'H',
    SUB_WORKFLOW: '↳'
  };
  return monograms[nodeType] ?? nodeType.slice(0, 2);
}
