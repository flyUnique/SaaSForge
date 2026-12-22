import { Cascader } from 'antd';
import { useContext, useId, useLayoutEffect, useRef } from 'react';
import { CozeWorkflowFormSections } from './CozeWorkflowFormSection';

export type WorkflowReferenceOption = {
  label: string;
  value: string;
  disabled?: boolean;
  children?: WorkflowReferenceOption[];
};

type Props = {
  label: string;
  value?: string[];
  options: WorkflowReferenceOption[];
  placeholder: string;
  disabled: boolean;
  invalid: boolean;
  onChange: (value: string[]) => void;
};

export function WorkflowReferencePicker(props: Props) {
  if (useContext(CozeWorkflowFormSections)) return <NativeReferencePicker {...props} />;
  return (
    <Cascader<WorkflowReferenceOption>
      aria-label={props.label}
      aria-invalid={props.invalid}
      value={props.value}
      options={props.options}
      placeholder={props.placeholder}
      disabled={props.disabled}
      onChange={props.onChange}
      allowClear={false}
      expandTrigger="hover"
      style={{ width: '100%' }}
      showSearch
      notFoundContent="暂无可引用字段"
    />
  );
}

function NativeReferencePicker({ onChange, ...props }: Props) {
  const id = useId();
  const outlet = useRef<HTMLDivElement>(null);
  const change = useRef(onChange);

  useLayoutEffect(() => {
    change.current = onChange;
  });

  // Keep the native picker mounted across contract refreshes and value changes.
  const presentation = JSON.stringify(props);
  useLayoutEffect(() => {
    const element = outlet.current!;
    const slot = element.closest('#saasforge-workflow-properties')!;
    const frame = element.ownerDocument.defaultView!;
    slot.dispatchEvent(new frame.CustomEvent('saasforge:property-reference', {
      detail: { ...JSON.parse(presentation), id, element, onChange: (value: string[]) => change.current(value) }
    }));
  }, [id, presentation]);

  useLayoutEffect(() => {
    const element = outlet.current!;
    const slot = element.closest('#saasforge-workflow-properties')!;
    const frame = element.ownerDocument.defaultView!;
    return () => {
      slot.dispatchEvent(new frame.CustomEvent('saasforge:property-reference-closed', { detail: element }));
    };
  }, []);

  return <div ref={outlet} className="workflow-reference-picker" />;
}
