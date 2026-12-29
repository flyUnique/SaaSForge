import { Button, Input, Typography, type InputRef } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import type { FileParseFlowNodeType } from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { toolPresentation } from '../tool-catalog/fileParseToolCatalogModel';
import { flowNodePresentation } from './fileParseFlowCanvasModel';
import { flowNodeTypes } from './fileParseToolFlowModel';
import type { FlowAddAnchor } from './FileParseFlowCanvas';

type Props = {
  anchor?: FlowAddAnchor;
  container: HTMLElement | null;
  target: string;
  tools: FileParseToolOption[];
  disabled?: boolean;
  onSelect: (type: FileParseFlowNodeType, tool?: FileParseToolOption) => void;
  onClose: (restoreFocus?: boolean) => void;
};
export function FileParseFlowNodePicker({
  anchor,
  container,
  target,
  tools,
  disabled,
  onSelect,
  onClose
}: Props) {
  const picker = useRef<HTMLDivElement>(null),
    input = useRef<InputRef>(null);
  const [query, setQuery] = useState('');
  const [position, setPosition] = useState({
    left: 8,
    top: 8,
    width: 340,
    maxHeight: 440
  });
  useLayoutEffect(() => {
    const measure = () => {
      const bounds = container?.getBoundingClientRect();
      // The modal zoom transforms the viewport rect without resizing the layout.
      // Position in layout pixels so the picker stays usable when the zoom ends.
      const width = container?.clientWidth || bounds?.width || 900,
        height = container?.clientHeight || bounds?.height || 600;
      const popupWidth = Math.max(160, Math.min(360, width - 16));
      const maxHeight = Math.max(120, Math.min(440, height - 16));
      const x =
        anchor && bounds?.width
          ? ((anchor.x - bounds.left) * width) / bounds.width
          : (width - popupWidth) / 2;
      const y =
        anchor && bounds?.height
          ? ((anchor.y - bounds.top) * height) / bounds.height
          : 58;
      setPosition({
        width: popupWidth,
        maxHeight,
        left: Math.max(8, Math.min(x, width - popupWidth - 8)),
        top: Math.max(8, Math.min(y, height - maxHeight - 8))
      });
    };
    measure();
    input.current?.focus({ preventScroll: true });
    const observer =
      typeof ResizeObserver === 'undefined'
        ? undefined
        : new ResizeObserver(measure);
    if (container) observer?.observe(container);
    window.addEventListener('resize', measure);
    return () => {
      observer?.disconnect();
      window.removeEventListener('resize', measure);
    };
  }, [anchor, container]);
  useEffect(() => {
    const outside = (event: PointerEvent) => {
      if (
        event.target instanceof Node &&
        !picker.current?.contains(event.target)
      )
        onClose(false);
    };
    document.addEventListener('pointerdown', outside, true);
    return () => document.removeEventListener('pointerdown', outside, true);
  }, [onClose]);
  const matches = (value: string) =>
    value.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase());
  const types = flowNodeTypes.filter((type) =>
    matches(
      `${type} ${flowNodePresentation[type].label} ${flowNodePresentation[type].description}`
    )
  );
  const knownTools = tools.filter((tool) => {
    const copy = toolPresentation(tool);
    return matches(
      `${tool.descriptor.code} ${tool.descriptor.version} ${copy.name} ${copy.description}`
    );
  });
  return (
    <div
      ref={picker}
      role="dialog"
      aria-modal="false"
      aria-label="选择 Flow 节点"
      className="file-parse-flow-node-picker"
      style={position}
      onKeyDownCapture={(event) => {
        if (event.key === 'Tab') {
          // The surrounding modal also has controls, including a return action behind this picker.
          const items = event.currentTarget.querySelectorAll<HTMLElement>('button:enabled, input:enabled');
          const first = items[0], last = items[items.length - 1];
          if (first && last && event.target === (event.shiftKey ? first : last)) {
            event.preventDefault();
            event.stopPropagation();
            (event.shiftKey ? last : first).focus();
          }
        } else if (event.key === 'Escape' && !event.nativeEvent.isComposing) {
          event.preventDefault();
          event.stopPropagation();
          onClose();
        }
      }}
    >
      <div className="file-parse-flow-node-picker__heading">
        <div>
          <Typography.Text strong>添加节点</Typography.Text>
          <Typography.Text type="secondary">添加至 {target}</Typography.Text>
        </div>
        <Button
          type="text"
          aria-label="关闭 Flow 节点选择器"
          onClick={() => onClose()}
        >
          ×
        </Button>
      </div>
      <Input
        ref={input}
        type="search"
        aria-label="搜索可添加的 Flow 节点"
        placeholder="搜索节点或已加载工具"
        value={query}
        onChange={(event) => setQuery(event.target.value)}
      />
      <div className="file-parse-flow-node-picker__options">
        {types.length > 0 && (
          <>
            <h4>步骤类型</h4>
            <div className="file-parse-flow-node-picker__types">
              {types.map((type) => {
                const copy = flowNodePresentation[type];
                return (
                  <Button
                    key={type}
                    aria-label={`选择 ${type} 节点`}
                    disabled={Boolean(disabled)}
                    onClick={() => onSelect(type)}
                  >
                    <strong>
                      <span style={{ color: copy.color }}>{copy.icon}</span>{' '}
                      {copy.label}
                    </strong>
                    <small>{copy.description}</small>
                  </Button>
                );
              })}
            </div>
          </>
        )}
        {knownTools.length > 0 && (
          <>
            <h4>注册工具</h4>
            <div className="file-parse-flow-node-picker__tools">
              {knownTools.map((tool) => {
                const copy = toolPresentation(tool);
                return (
                  <Button
                    key={`${tool.descriptor.code}@${tool.descriptor.version}`}
                    aria-label={`选择工具 ${tool.descriptor.code}@${tool.descriptor.version}`}
                    disabled={Boolean(disabled)}
                    onClick={() => onSelect('TOOL', tool)}
                  >
                    <strong>
                      {copy.name} <small>v{tool.descriptor.version}</small>
                    </strong>
                    <span>{copy.description}</span>
                  </Button>
                );
              })}
            </div>
          </>
        )}
        {!types.length && !knownTools.length && (
          <p role="status">没有匹配的节点或已加载工具</p>
        )}
      </div>
    </div>
  );
}
