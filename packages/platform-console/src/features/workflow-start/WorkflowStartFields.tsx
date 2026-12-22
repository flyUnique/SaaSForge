import { Button, Checkbox, Form, Input, Select, Typography } from 'antd';
import { useEffect, useId, useRef, useState } from 'react';

import type { WorkflowStartField, WorkflowStartPreview } from '../../shared/api/workflowManualStartApi';
import { revealTextareaSelection } from '../../shared/utils/textareaSelection';
import { fieldType, maxListItems, maxStringBytes, type StartFieldError, type StartValues } from './workflowStartInput';

type Props = {
  fields: WorkflowStartField[];
  values: StartValues;
  error?: StartFieldError;
  pending: boolean;
  onChange: (draft: StartValues, path: string) => void;
};

function useStartErrorFocus(id: string, error: StartFieldError | undefined, pending: boolean) {
  useEffect(() => {
    if (!error || pending) return;
    const control = document.getElementById(id);
    control?.focus({ preventScroll: true });
    if (control instanceof HTMLTextAreaElement && error.selection) revealTextareaSelection(control, ...error.selection);
    control?.scrollIntoView?.({ block: 'center' });
  }, [error, id, pending]);
}

function PreviousStartValues({ previous, values }: { previous: WorkflowStartPreview; values: StartValues }) {
  const [open, setOpen] = useState(false);
  const id = useId();
  const entered = new Map(Object.entries(values));
  const fields = previous.fields.filter(({ path }) => entered.get(path) !== undefined && entered.get(path) !== '');
  if (!fields.length) return null;
  return <>
    <Button aria-expanded={open} aria-controls={id} onClick={() => setOpen(!open)}>
      {open ? '收起原输入' : '查看原输入'}
    </Button>
    <div hidden={!open} id={id}>
      {open && <>
        <Typography.Paragraph>{previous.flowCode} · v{previous.version} · 只读，可复制</Typography.Paragraph>
        {fields.map((field, index) => {
          const value = entered.get(field.path);
          return <Form.Item key={field.path} htmlFor={id + index} label={'原输入 ' + field.path}
            extra={value === null ? '空值（null）' : fieldType(field)}>
            <Input.TextArea id={id + index} readOnly value={value ?? 'null'} autoSize={{ minRows: 1, maxRows: 4 }} />
          </Form.Item>;
        })}
      </>}
    </div>
  </>;
}

export function WorkflowStartVersionFields({ code, version, readOnly, error, pending, previous, values, onChange, onInspect }: {
  code: string;
  version: string;
  readOnly: boolean;
  error?: StartFieldError;
  pending: boolean;
  previous?: WorkflowStartPreview;
  values: StartValues;
  onChange: (field: 'flowCode' | 'version', value: string) => void;
  onInspect: () => void;
}) {
  const id = useId();
  useStartErrorFocus(id + error?.path, error, pending);
  function input(field: 'flowCode' | 'version', label: string, value: string, hint?: string) {
    const inputId = id + field;
    const invalid = error?.path === field;
    const description = [invalid && inputId + '-error', hint && inputId + '-hint'].filter(Boolean).join(' ');
    return <Form.Item label={label} htmlFor={inputId} required={field === 'flowCode'}
      validateStatus={invalid ? 'error' : undefined}
      help={invalid && <span role="alert" id={inputId + '-error'}>{error.message}</span>}
      extra={hint && <span id={inputId + '-hint'}>{hint}</span>}>
      <Input id={inputId} value={value} readOnly={readOnly} inputMode={field === 'version' ? 'numeric' : undefined}
        autoFocus={!!previous && !readOnly && field === 'flowCode'}
        aria-required={field === 'flowCode'} aria-invalid={invalid || undefined} aria-describedby={description || undefined}
        onPressEnter={event => {
          if (event.nativeEvent.isComposing) return;
          event.preventDefault();
          onInspect();
        }}
        onChange={event => onChange(field, event.target.value)} />
    </Form.Item>;
  }
  return <>
    {input('flowCode', '流程编码', code)}
    {input('version', '指定版本（可选）', version, '仅支持当前有效的发布版。留空将自动检查当前版本。')}
    {previous && <PreviousStartValues previous={previous} values={values} />}
  </>;
}

export function WorkflowStartFields({ fields, values, error, pending, onChange }: Props) {
  const id = useId();
  // Undo is local to this preview. A recheck or close discards any hidden values.
  const beforeNull = useRef(new Map<string, string>());
  const index = error ? fields.findIndex(field => field.path === error.path) : -1;
  const isNull = error && values[error.path] === null;
  useStartErrorFocus(id + index + (isNull ? '-null' : ''), error, pending);
  if (!fields.length) return <Typography.Paragraph>此版本无启动参数。</Typography.Paragraph>;
  return <>{fields.map((field, index) => {
    const path = field.path;
    const value = Object.prototype.hasOwnProperty.call(values, path) ? values[path] : undefined;
    const set = (text: string | undefined | null) => onChange({ ...values, [path]: text }, path);
    const toggleNull = (checked: boolean) => {
      if (checked) {
        if (typeof value === 'string') beforeNull.current.set(path, value);
        set(null);
      } else {
        set(beforeNull.current.get(path));
        beforeNull.current.delete(path);
      }
    };
    const invalid = error?.path === path;
    const inputId = id + index;
    const description = invalid ? inputId + '-error ' + inputId + '-type' : inputId + '-type';
    const props = {
      id: inputId, 'aria-label': path, disabled: value === null ? true : undefined, value: value ?? '',
      'aria-required': field.required && value !== null, 'aria-invalid': invalid || undefined, 'aria-describedby': description
    };
    return (
      <Form.Item key={path} label={path} htmlFor={props.id} required={field.required}
        validateStatus={invalid ? 'error' : undefined}
        help={invalid && <span role="alert" id={inputId + '-error'}>{error.message}</span>}
        extra={<span id={inputId + '-type'}>{fieldType(field)}
          {field.type === 'LIST' && `，请填写 JSON 数组，最多 ${maxListItems} 项`}
          {field.type === 'STRING' && `，最多 ${maxStringBytes} 字节`}
          {field.elementType === 'STRING' && `，每项最多 ${maxStringBytes} 字节`}
        </span>}>
        {field.type === 'BOOLEAN'
          ? <Select {...props} value={value ?? undefined} placeholder="请选择" allowClear onChange={set}
              options={[{ value: 'true', label: '是' }, { value: 'false', label: '否' }]} />
          : field.type === 'LIST'
            ? <Input.TextArea {...props} autoSize={{ minRows: 2, maxRows: 5 }} onChange={e => set(e.target.value)} />
            : <Input {...props} inputMode={field.type === 'NUMBER' ? 'decimal' : 'text'} onChange={e => set(e.target.value)} />}
        {field.nullable && <Checkbox id={inputId + '-null'} checked={value === null}
          aria-invalid={(value === null && invalid) || undefined}
          aria-describedby={value === null && invalid ? description : undefined} onChange={e => toggleNull(e.target.checked)}>
          将 {path} 设为空值（null）
        </Checkbox>}
      </Form.Item>
    );
  })}</>;
}
