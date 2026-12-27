import { LockOutlined } from '@ant-design/icons';
import { DatePicker, Form, Input, InputNumber, Select, Tooltip } from 'antd';
import dayjs from 'dayjs';
import { useId } from 'react';

import { parameterLabel } from './parameterLabels';
import { reportScalarInput, type ReportParameterDefinition, type ReportParameterErrors, type ReportParameterInputs } from './reportParameters';
import './reportParameters.css';

export type ReportParameterFormProps = {
  definitions: ReportParameterDefinition[];
  values: ReportParameterInputs;
  errors?: ReportParameterErrors;
  lockedParameterKeys?: string[];
  disabled?: boolean;
  onChange: (values: ReportParameterInputs) => void;
  onSubmit?: () => void;
};

export function ReportParameterForm({ definitions, values, errors = {}, lockedParameterKeys = [], disabled = false, onChange, onSubmit }: ReportParameterFormProps) {
  const formId = useId();
  return <Form className="report-parameters" layout="vertical" component="div">{definitions.map((parameter, index) => {
    const key = parameter.parameterKey;
    const id = `${formId}-${index}`;
    const label = parameterLabel(key);
    const locked = lockedParameterKeys.includes(key);
    const value = values[key] ?? reportScalarInput(parameter.defaultValue);
    const common = {
      id, 'aria-label': label, 'aria-invalid': Boolean(errors[key]), 'aria-required': parameter.required,
      'aria-describedby': errors[key] ? `${id}-error` : undefined,
      disabled: disabled || locked, style: { width: '100%' }
    };
    const update = (next: string) => onChange({ ...values, [key]: next });
    const date = value === '' ? null : dayjs(value);
    const dateTime = parameter.valueType === 'DATETIME';
    const dateFormat = dateTime ? 'YYYY-MM-DD HH:mm:ss.SSS' : 'YYYY-MM-DD';
    return <Form.Item key={key} data-parameter-key={key} htmlFor={id} required={parameter.required}
      label={<>{label}{locked && <Tooltip title="由业务页面指定，无法修改"><LockOutlined aria-label="已锁定" /></Tooltip>}</>}
      validateStatus={errors[key] ? 'error' : undefined} help={errors[key] && <span id={`${id}-error`}>{errors[key]}</span>}>
      {parameter.valueType === 'BOOLEAN'
        ? <Select showSearch optionFilterProp="label" {...common} placeholder="请选择" notFoundContent="暂无可用选项" allowClear
            value={value || undefined} options={[{ value: 'true', label: '是' }, { value: 'false', label: '否' }]}
            onChange={(next: string | undefined) => update(next ?? '')} />
        : parameter.valueType === 'DATE' || dateTime
          ? <DatePicker {...common} placeholder={dateTime ? '请选择日期时间' : '请选择日期'}
            value={date?.isValid() && (dateTime || date.format(dateFormat) === value) ? date : null}
            preserveInvalidOnBlur onBlur={event => {
              if (!(event.target instanceof HTMLInputElement)) return;
              const formatted = date?.isValid() ? date.format(dateFormat) : '';
              const text = event.target.value;
              if (text !== formatted) update(dateTime ? text.replace(' ', 'T') : text);
            }}
            classNames={{ popup: { root: 'report-date-time-popup' } }} showTime={dateTime} format={dateFormat}
            onChange={date => update(date?.format(dateTime ? 'YYYY-MM-DDTHH:mm:ss.SSS' : dateFormat) ?? '')} />
          : parameter.valueType === 'NUMBER'
            ? <InputNumber {...common} stringMode value={value || null} onInput={update} onChange={next => update(next === null ? '' : String(next))}
                onPressEnter={event => { if (!event.nativeEvent.isComposing) onSubmit?.(); }} />
            : <Input {...common} disabled={common.disabled || parameter.valueType === 'NULL'} value={parameter.valueType === 'NULL' ? '空值' : value}
                onPressEnter={event => { if (!event.nativeEvent.isComposing) onSubmit?.(); }}
                onChange={event => update(event.target.value)} />}
    </Form.Item>;
  })}</Form>;
}
