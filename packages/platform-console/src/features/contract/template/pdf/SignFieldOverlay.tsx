import { Button } from 'antd';
import { useRef, type KeyboardEvent, type PointerEvent } from 'react';
import type { ContractSignFieldDefinition as Field } from '../../../../entities/contract/types';
import type { CssRect } from './contractPdfCoordinates';
import type { ResizeCorner } from './contractPdfEditorModel';

export type Adjustment = 'move' | ResizeCorner;

type Props = {
  field: Field;
  rect: CssRect;
  color: string;
  active: boolean;
  readonly: boolean;
  invalid?: boolean;
  instructions?: string;
  onAdjust: (field: Field, mode: Adjustment, dx: number, dy: number) => void;
  onSelect: () => void;
  onDelete: () => void;
  activeRef?: (element: HTMLElement | null) => void;
};

type Drag = { id: number; field: Field; mode: Adjustment; x: number; y: number };

const corners: ResizeCorner[] = ['top-left', 'top-right', 'bottom-left', 'bottom-right'];
const arrows: Record<string, [number, number]> = {
  ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1]
};

/** One tab stop per field. Its four handles and keyboard commands share PDF coordinate conversion. */
export function SignFieldOverlay({
  field, rect, color, active, readonly, invalid, instructions, onAdjust, onSelect, onDelete, activeRef
}: Props) {
  const drag = useRef<Drag>();
  const coordinate = field.positionType === 'COORDINATE';
  const { fieldKey } = field;
  const label = coordinate ? '签署区' : '最终签署区';

  function pointerDown(event: PointerEvent<HTMLElement>) {
    if (readonly || !event.isPrimary || event.button !== 0) return;
    const target = event.target;
    const corner = target instanceof HTMLElement && corners.find(value => value === target.dataset.corner);
    onSelect();
    drag.current = { id: event.pointerId, field, mode: corner || 'move', x: event.clientX, y: event.clientY };
    event.currentTarget.setPointerCapture?.(event.pointerId);
  }

  function pointerMove(event: PointerEvent<HTMLElement>) {
    const start = drag.current;
    if (!start || readonly || start.id !== event.pointerId) return;
    onAdjust(start.field, start.mode, event.clientX - start.x, event.clientY - start.y);
  }

  function release(event: PointerEvent<HTMLElement>) {
    if (drag.current?.id === event.pointerId) drag.current = undefined;
  }

  function keyDown(event: KeyboardEvent<HTMLElement>) {
    if (readonly || event.ctrlKey || event.metaKey || event.altKey || event.nativeEvent.isComposing) return;
    if (event.key === 'Delete' || event.key === 'Backspace') {
      event.preventDefault();
      if (!event.repeat) onDelete();
      return;
    }
    const delta = arrows[event.key];
    if (!delta || (event.shiftKey && !coordinate)) return;
    event.preventDefault();
    if (!active) onSelect();
    onAdjust(field, event.shiftKey ? 'bottom-right' : 'move', ...delta);
  }

  return <Button
    type="text"
    className="contract-pdf-field"
    ref={active ? activeRef : undefined}
    aria-label={`${label} ${fieldKey}`}
    aria-pressed={active}
    aria-describedby={instructions}
    data-active={active}
    data-invalid={invalid}
    onClick={onSelect}
    onPointerDown={pointerDown}
    onPointerMove={pointerMove}
    onPointerUp={release}
    onPointerCancel={release}
    onLostPointerCapture={release}
    onKeyDown={keyDown}
    style={{
      ...rect, borderColor: color, background: `${color}22`,
      cursor: readonly ? 'pointer' : 'move', touchAction: readonly ? 'auto' : 'none'
    }}
  >
    <span className="contract-pdf-field__name">{fieldKey}</span>
    {!readonly && coordinate && corners.map(corner => (
      <span key={corner} aria-hidden="true" data-corner={corner}
        className={`contract-pdf-field__handle contract-pdf-field__handle--${corner}`} />
    ))}
  </Button>;
}
