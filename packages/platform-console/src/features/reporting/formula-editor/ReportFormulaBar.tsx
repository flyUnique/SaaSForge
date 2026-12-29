import { CheckOutlined, CloseOutlined } from '@ant-design/icons';
import { Button, Input, Space, Tooltip } from 'antd';
import type { InputRef } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState, type Ref } from 'react';

// On narrow screens these hints overlap the workspace switch above the formula bar.
const hintStyles = { root: { pointerEvents: 'none' } } as const;

export type ReportFormulaReferenceInsertion = {
  id: number;
  text: string;
};

type ReportFormulaBarProps = {
  value: string;
  disabled: boolean;
  address?: string;
  errorId?: string;
  addressRef?: Ref<InputRef>;
  onLocate?: (address: string) => boolean;
  referenceInsertion?: ReportFormulaReferenceInsertion;
  onCommit: (formula: string) => boolean | void;
  onEditingChange?: (editing: boolean) => void;
  onCancel?: () => void;
};

export function ReportFormulaBar({
  value,
  disabled,
  address,
  errorId,
  addressRef,
  onLocate,
  referenceInsertion,
  onCommit,
  onEditingChange,
  onCancel
}: ReportFormulaBarProps) {
  const [formula, setFormula] = useState(value);
  const [editing, setEditing] = useState(false);
  const [destination, setDestination] = useState<string>();
  const inputRef = useRef<InputRef>(null);
  const focusAfterJump = useRef(false);
  const lastInsertionIdRef = useRef<number>();

  useEffect(() => setFormula(value), [value]);
  useLayoutEffect(() => {
    // Select the destination formula only after its controlled value has reached the input.
    if (!focusAfterJump.current || value !== formula) return;
    focusAfterJump.current = false;
    if (!disabled) inputRef.current?.focus({ cursor: 'all' });
  });
  useEffect(() => {
    if (!referenceInsertion || lastInsertionIdRef.current === referenceInsertion.id) return;
    lastInsertionIdRef.current = referenceInsertion.id;
    const input = inputRef.current?.input;
    const text = input?.value ?? '';
    const start = input?.selectionStart ?? text.length;
    const end = input?.selectionEnd ?? start;
    const inserted = (text ? '' : '=') + referenceInsertion.text;
    setFormula(text.slice(0, start) + inserted + text.slice(end));
    const timer = window.setTimeout(() => {
      inputRef.current?.focus();
      inputRef.current?.input?.setSelectionRange(start + inserted.length, start + inserted.length);
    }, 0);
    return () => window.clearTimeout(timer);
  }, [referenceInsertion]);

  function changeEditing(next: boolean) {
    setEditing(next);
    onEditingChange?.(next);
  }

  function cancel() {
    setFormula(value);
    changeEditing(false);
    onCancel?.();
    inputRef.current?.focus();
  }

  function commit() {
    if (!editing || disabled) return;
    if (onCommit(formula) === false) {
      inputRef.current?.focus();
      return;
    }
    changeEditing(false);
  }

  return (
    <div className="report-designer-formula-bar">
      {onLocate && <Tooltip styles={hintStyles} mouseLeaveDelay={0} title="Ctrl / ⌘ + G 定位到地址栏，输入地址后按 Enter 跳转" trigger="hover">
        <Input
          ref={addressRef}
          aria-label="单元格地址"
          aria-keyshortcuts="Control+g Meta+g"
          className="report-designer-address"
          value={destination ?? address ?? ''}
          placeholder="A1"
          disabled={editing}
          onFocus={event => event.target.select()}
          onChange={event => setDestination(event.target.value)}
          onBlur={() => setDestination(undefined)}
          onPressEnter={event => {
            if (event.nativeEvent.isComposing) return;
            if (onLocate(event.currentTarget.value)) {
              focusAfterJump.current = true;
              setDestination(undefined);
            } else {
              event.currentTarget.select();
            }
          }}
          onKeyDown={event => {
            if (event.key === 'Escape') {
              event.stopPropagation();
              event.currentTarget.blur();
            }
          }}
        />
      </Tooltip>}
      <Space.Compact block>
        <span className="report-designer-fx" aria-hidden>fx</span>
        <Input
          ref={inputRef}
          aria-label="公式"
          aria-invalid={errorId ? true : undefined}
          aria-describedby={errorId}
          status={errorId ? 'error' : undefined}
          value={formula}
          disabled={disabled}
          placeholder={disabled ? undefined : '输入公式，例如 =A1+B1'}
          onChange={event => {
            setFormula(event.target.value);
            changeEditing(true);
          }}
          onKeyDown={event => {
            if (event.key === 'Escape' && editing && !event.nativeEvent.isComposing) {
              event.stopPropagation();
              cancel();
            }
          }}
          onPressEnter={event => { if (!event.nativeEvent.isComposing) commit(); }}
        />
        {editing && <Tooltip styles={hintStyles} mouseLeaveDelay={0} title="取消编辑 (Esc)">
          <Button aria-label="取消公式编辑" icon={<CloseOutlined />} disabled={disabled} onClick={cancel} />
        </Tooltip>}
        <Tooltip styles={hintStyles} mouseLeaveDelay={0} title={editing && !disabled ? '应用公式 (Enter)' : null}>
          <Button type={editing ? 'primary' : 'default'} aria-label="应用公式" icon={<CheckOutlined />} disabled={disabled || !editing} onClick={commit} />
        </Tooltip>
      </Space.Compact>
    </div>
  );
}
