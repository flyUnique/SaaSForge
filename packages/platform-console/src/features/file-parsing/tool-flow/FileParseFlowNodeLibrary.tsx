import { Button, Empty, Input, Space, Tag, Typography } from 'antd';
import { useState, type ReactNode } from 'react';
import type { FileParseFlowNodeType } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { toolPresentation } from '../tool-catalog/fileParseToolCatalogModel';
import { flowNodeTypes, type FlowEditorRow } from './fileParseToolFlowModel';
import { flowNodePresentation } from './fileParseFlowCanvasModel';

type Props = {
  rows: FlowEditorRow[];
  selected: string;
  disabled?: boolean;
  tools: FileParseToolOption[];
  controls?: ReactNode;
  target: string;
  onAdd: (type: FileParseFlowNodeType, tool?: FileParseToolOption) => void;
  onSelect: (key: string) => void;
};
export function FileParseFlowNodeLibrary({
  rows,
  selected,
  disabled,
  tools,
  controls,
  target,
  onAdd,
  onSelect
}: Props) {
  const [query, setQuery] = useState('');
  const matches = (text: string) =>
    text.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase());
  const filteredTools = tools.filter((tool) => {
    const copy = toolPresentation(tool);
    return matches(`${tool.descriptor.code} ${copy.name} ${copy.description}`);
  });
  return (
    <section
      className="file-parse-flow-library"
      role="region"
      aria-label="Flow 节点库"
    >
      <div className="file-parse-flow-library__heading">
        <Typography.Text strong>节点与工具</Typography.Text>
        <Input
          aria-label="搜索 Flow 节点与工具"
          placeholder="搜索节点或已加载工具"
          value={query}
          disabled={false}
          onChange={(event) => setQuery(event.target.value)}
        />
      </div>
      <Typography.Text
        type="secondary"
        className="file-parse-flow-library__target"
      >
        {disabled ? '只读查看' : `添加位置：${target}`}
      </Typography.Text>
      <h4>控制节点</h4>
      <div className="file-parse-flow-library__types">
        {flowNodeTypes
          .filter((type) =>
            matches(
              `${type} ${flowNodePresentation[type].label} ${flowNodePresentation[type].description}`
            )
          )
          .map((type) => {
            const item = flowNodePresentation[type];
            return (
              <Button
                key={type}
                aria-label={`添加 ${type} 节点`}
                className="file-parse-flow-library__type"
                disabled={disabled}
                onClick={() => onAdd(type)}
                title={item.description}
              >
                <span style={{ color: item.color }}>{item.icon}</span>{' '}
                {item.label}
              </Button>
            );
          })}
      </div>
      <h4>
        注册工具 <Tag>{tools.length}</Tag>
      </h4>
      <div className="file-parse-flow-library__tools">
        {filteredTools.map((tool) => {
          const copy = toolPresentation(tool);
          return (
            <Button
              key={`${tool.descriptor.code}@${tool.descriptor.version}`}
              aria-label={`添加工具 ${tool.descriptor.code}@${tool.descriptor.version}`}
              disabled={disabled}
              className="file-parse-flow-library__tool"
              onClick={() => onAdd('TOOL', tool)}
            >
              <strong>
                {copy.name} <small>v{tool.descriptor.version}</small>
              </strong>
              <span>{copy.description}</span>
            </Button>
          );
        })}
        {!filteredTools.length && (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={
              query ? '当前已加载目录中无匹配工具' : '当前阶段暂无已加载工具'
            }
          />
        )}
      </div>
      {controls && (
        <div className="file-parse-flow-library__catalog">{controls}</div>
      )}
      <h4>流程结构</h4>
      <nav
        aria-label="Flow 结构列表"
        className="file-parse-flow-library__outline"
      >
        <Space direction="vertical" size={4} style={{ width: '100%' }}>
          {rows.map((row) => (
            <Button
              key={row.key}
              aria-label={`选择节点 ${row.node.id} ${row.node.type}`}
              aria-current={selected === row.key ? 'true' : undefined}
              disabled={false}
              type={selected === row.key ? 'primary' : 'text'}
              style={{ paddingInlineStart: 8 + Math.min(row.depth, 3) * 10 }}
              onClick={() => onSelect(row.key)}
            >
              {flowNodePresentation[row.node.type].icon}{' '}
              {row.node.id || '未填写 ID'}
              <small>{flowNodePresentation[row.node.type].label}</small>
            </Button>
          ))}
        </Space>
      </nav>
    </section>
  );
}
