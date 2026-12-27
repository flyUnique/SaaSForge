import { valueTypeLabels } from '../../parameters/parameterLabels';
import dayjs from 'dayjs';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../../../shared/design/useFeedback';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';
import { Alert, Button, DatePicker, Form, Input, InputNumber, Select, Space, Switch } from 'antd';
import { useEffect, useState } from 'react';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../../entities/reporting/formulaTypes';
import {
  renameReportResource,
  validateReportResourceKey
} from './reportResourceModel';

export type ReportParameterValueType = 'NULL' | 'NUMBER' | 'TEXT' | 'BOOLEAN' | 'DATE' | 'DATETIME';

export const reportParameterValueTypes = ['NULL', 'NUMBER', 'TEXT', 'BOOLEAN', 'DATE', 'DATETIME'] as const;

export type ReportParameterDrawerProps = {
  definition: ReportDefinitionPayload;
  parameterKey?: string;
  open: boolean;
  disabled: boolean;
  onClose: () => void;
  returnFocusTo?: DrawerFocusReturnTarget;
  onEditingChange?: (editing: boolean) => void;
  onChange: (nextDefinition: ReportDefinitionPayload) => void;
};

type ParameterFormState = {
  parameterKey: string;
  valueType: ReportParameterValueType;
  defaultValue: string | boolean | undefined;
  required: boolean;
};

const valueTypeOptions = reportParameterValueTypes.map((value) => ({ value, label: valueTypeLabels[value] }));

export function ReportParameterDrawer({
  definition,
  parameterKey,
  open,
  disabled,
  onClose,
  returnFocusTo,
  onChange,
  onEditingChange
}: ReportParameterDrawerProps) {
  const confirmAction = useConfirmAction();
  const existing = definition.parameters.find((parameter) => parameter.parameterKey === parameterKey);
  const [state, setState] = useState<ParameterFormState>(() => formState(existing));
  const [error, setError] = useState<string>();
  const dirty = JSON.stringify(state) !== JSON.stringify(formState(existing));
  const editor = useEditorInteraction({ open, identity: parameterKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useEffect(() => {
    if (open) {
      setState(formState(existing));
      setError(undefined);
    }
  }, [open, parameterKey, existing]);

  function updateValueType(nextValueType: ReportParameterValueType) {
    if (state.valueType === nextValueType) return;
    if (state.valueType === 'NULL' || state.defaultValue !== undefined) {
      confirmAction({
        title: '切换参数类型',
        content: '切换参数类型会清除当前默认值，是否继续？',
        okText: '继续',
        cancelText: '取消',
        onConfirm: async () => setState((current) => ({ ...current, valueType: nextValueType, defaultValue: undefined }))
      });
      return;
    }
    setState((current) => ({ ...current, valueType: nextValueType, defaultValue: nextValueType === 'NULL' ? undefined : current.defaultValue }));
  }

  function save() {
    const nextKey = state.parameterKey.trim();
    const keyError = validateReportResourceKey(nextKey, definition.parameters.map((parameter) => parameter.parameterKey), existing?.parameterKey);
    if (keyError !== undefined) {
      setError(keyError);
      return;
    }
    let defaultValue: ReportScalar | null;
    try {
      defaultValue = parameterDefaultValue(state.valueType, state.defaultValue);
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '参数默认值无效');
      return;
    }

    const nextParameter = {
      parameterKey: nextKey,
      valueType: state.valueType,
      required: state.required,
      defaultValue
    };
    try {
      const renamed = existing !== undefined && existing.parameterKey !== nextKey
        ? renameReportResource(definition, { type: 'PARAMETER', key: existing.parameterKey }, nextKey)
        : definition;
      const nextDefinition = existing === undefined
        ? { ...renamed, parameters: [...renamed.parameters, nextParameter] }
        : {
          ...renamed,
          parameters: renamed.parameters.map((parameter) => parameter.parameterKey === nextKey ? nextParameter : parameter)
        };
      onChange(nextDefinition);
      onClose();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '参数无法保存');
    }
  }

  return <Drawer
    title={existing === undefined ? '新增参数' : '编辑参数'}
    aria-label={existing === undefined ? '新增参数' : '编辑参数'}
    open={open}
    returnFocusTo={returnFocusTo}
    onClose={() => void editor.close()}
    width={440}
    destroyOnClose
    footer={<Space wrap><Button onClick={() => void editor.close()}>取消</Button><Button type="primary" disabled={disabled} onClick={save}>保存参数</Button></Space>}
  >
    {error !== undefined && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="参数键">
        <Input aria-label="参数键" value={state.parameterKey} disabled={disabled} onChange={(event) => setState((current) => ({ ...current, parameterKey: event.target.value }))} />
      </Form.Item>
      <Form.Item label="参数类型">
        <Select showSearch optionFilterProp="label" aria-label="参数类型" value={state.valueType} disabled={disabled} options={valueTypeOptions} onChange={updateValueType} />
      </Form.Item>
      {state.valueType !== 'NULL' && <Form.Item label="参数默认值">
        <DefaultValueEditor valueType={state.valueType} value={state.defaultValue} disabled={disabled} onChange={(defaultValue) => setState((current) => ({ ...current, defaultValue }))} />
      </Form.Item>}
      <Space direction="vertical">
        <Space><Switch aria-label="必填" checked={state.required} disabled={disabled} onChange={(required) => setState((current) => ({ ...current, required }))} />必填</Space>
      </Space>
    </Form>
  </Drawer>;
}

export function parameterDefaultValue(
  valueType: ReportParameterValueType,
  raw: string | boolean | undefined
): ReportScalar | null {
  if (valueType === 'NULL') return { type: 'NULL' };
  if (raw === undefined || raw === '') return null;
  if (valueType === 'NUMBER') {
    const value = Number(raw);
    if (!Number.isFinite(value)) throw new Error('参数默认值必须是有效数字');
    return { type: 'NUMBER', value };
  }
  if (valueType === 'BOOLEAN') return { type: 'BOOLEAN', value: raw === true || raw === 'true' };
  return { type: valueType, value: String(raw) };
}

function DefaultValueEditor({
  valueType,
  value,
  disabled,
  onChange
}: {
  valueType: Exclude<ReportParameterValueType, 'NULL'>;
  value: string | boolean | undefined;
  disabled: boolean;
  onChange: (value: string | boolean | undefined) => void;
}) {
  if (valueType === 'BOOLEAN') {
    return <Select showSearch optionFilterProp="label"
      aria-label="参数默认值"
      value={value === undefined ? undefined : String(value)}
      disabled={disabled}
      placeholder="选择默认值"
      options={[{ value: 'true', label: '是' }, { value: 'false', label: '否' }]}
      onChange={(nextValue: string) => onChange(nextValue === 'true')}
    />;
  }
  const text = typeof value === 'string' ? value : '';
  if (valueType === 'DATE' || valueType === 'DATETIME') {
    const date = text === '' ? null : dayjs(text);
    return <DatePicker aria-label="参数默认值" style={{ width: '100%' }} disabled={disabled}
      value={date?.isValid() && (valueType !== 'DATE' || date.format('YYYY-MM-DD') === text) ? date : null}
      showTime={valueType === 'DATETIME'} format={valueType === 'DATE' ? 'YYYY-MM-DD' : 'YYYY-MM-DDTHH:mm:ss.SSS'}
      preserveInvalidOnBlur onBlur={(event) => {
        if (!(event.target instanceof HTMLInputElement)) return;
        const formatted = date?.isValid() ? date.format(valueType === 'DATE' ? 'YYYY-MM-DD' : 'YYYY-MM-DDTHH:mm:ss.SSS') : '';
        if (event.target.value !== formatted) onChange(event.target.value);
      }}
      onChange={(_, next) => onChange(typeof next === 'string' ? next : '')} />;
  }
  if (valueType === 'NUMBER') {
    return <InputNumber aria-label="参数默认值" style={{ width: '100%' }} disabled={disabled} stringMode
      value={text || null} onInput={(next) => onChange(next)} onChange={(next) => onChange(next === null ? '' : String(next))} />;
  }
  return <Input aria-label="参数默认值" value={text} disabled={disabled} onChange={(event) => onChange(event.target.value)} />;
}

function formState(parameter: ReportDefinitionPayload['parameters'][number] | undefined): ParameterFormState {
  return {
    parameterKey: parameter?.parameterKey ?? '',
    valueType: reportParameterValueType(parameter?.valueType),
    defaultValue: rawDefaultValue(parameter?.defaultValue),
    required: parameter?.required ?? false
  };
}

function reportParameterValueType(valueType: ReportScalar['type'] | undefined): ReportParameterValueType {
  return valueType === undefined || valueType === 'ERROR' ? 'TEXT' : valueType;
}

function rawDefaultValue(defaultValue: ReportScalar | null | undefined): string | boolean | undefined {
  if (defaultValue === undefined || defaultValue === null || defaultValue.type === 'NULL' || defaultValue.type === 'ERROR') return undefined;
  return typeof defaultValue.value === 'number' ? String(defaultValue.value) : defaultValue.value;
}
