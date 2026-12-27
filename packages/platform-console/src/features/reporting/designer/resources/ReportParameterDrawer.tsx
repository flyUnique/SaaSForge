import { parseReportParameters } from '../../parameters/reportParameters';
import { useResourceValidation } from './useResourceValidation';
import { valueTypeLabels } from '../../parameters/parameterLabels';
import { ReportDateInput } from '../../parameters/ReportDateInput';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../../../shared/design/useFeedback';
import { useEditorInteraction } from '../../../../shared/hooks/useEditorInteraction';
import { Button, Form, Input, InputNumber, Select, Space, Switch } from 'antd';
import { useEffect, useLayoutEffect, useState } from 'react';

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
  const { field, feedback, reject } = useResourceValidation(state);
  const dirty = JSON.stringify(state) !== JSON.stringify(formState(existing));
  const editor = useEditorInteraction({ open, identity: parameterKey, isDirty: () => dirty, onClose });
  useEffect(() => {
    onEditingChange?.(open && dirty);
    return () => onEditingChange?.(false);
  }, [open, dirty, onEditingChange]);

  useLayoutEffect(() => {
    if (open) {
      setState(formState(existing));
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
      reject('key', keyError);
      return;
    }
    let defaultValue: ReportScalar | null;
    try {
      defaultValue = parameterDefaultValue(state.valueType, state.defaultValue);
    } catch (caught) {
      reject('defaultValue', caught instanceof Error ? caught.message : '参数默认值无效');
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
      reject('key', caught instanceof Error ? caught.message : '参数无法保存');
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
    <Form scrollToFirstError={{ focus: true }} layout="vertical">
      <Form.Item label="参数键">
        <Input {...field('key')} aria-label="参数键" value={state.parameterKey} disabled={disabled} onChange={({ target: { value } }) => setState(current => ({ ...current, parameterKey: value }))} />
        {feedback('key')}
      </Form.Item>
      <Form.Item label="参数类型">
        <Select showSearch optionFilterProp="label" aria-label="参数类型" value={state.valueType} disabled={disabled} options={valueTypeOptions} onChange={updateValueType} />
      </Form.Item>
      {state.valueType !== 'NULL' && <Form.Item label="参数默认值">
        <DefaultValueEditor control={field('defaultValue')} valueType={state.valueType} value={state.defaultValue} disabled={disabled} onChange={(defaultValue) => setState((current) => ({ ...current, defaultValue }))} />
        {feedback('defaultValue')}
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
  if (valueType === 'TEXT') return { type: 'TEXT', value: String(raw) };
  const parsed = parseReportParameters([{ parameterKey: 'value', valueType, required: true }], { value: String(raw) });
  if (!parsed.successful) throw new Error('参数默认值必须是有效' + valueTypeLabels[valueType]);
  return parsed.parameters.value;
}

function DefaultValueEditor({
  control,
  valueType,
  value,
  disabled,
  onChange
}: {
  control: ReturnType<ReturnType<typeof useResourceValidation>['field']>;
  valueType: Exclude<ReportParameterValueType, 'NULL'>;
  value: string | boolean | undefined;
  disabled: boolean;
  onChange: (value: string | boolean | undefined) => void;
}) {
  if (valueType === 'BOOLEAN') {
    return <Select {...control} showSearch optionFilterProp="label"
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
    return <ReportDateInput {...control} aria-label="参数默认值" disabled={disabled}
      value={text} dateTime={valueType === 'DATETIME'} separator="T" onChange={onChange} />;
  }
  if (valueType === 'NUMBER') {
    return <InputNumber {...control} aria-label="参数默认值" style={{ width: '100%' }} disabled={disabled} stringMode
      value={text || null} onInput={(next) => onChange(next)} onChange={(next) => onChange(next === null ? '' : String(next))} />;
  }
  return <Input {...control} aria-label="参数默认值" value={text} disabled={disabled} onChange={(event) => onChange(event.target.value)} />;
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
