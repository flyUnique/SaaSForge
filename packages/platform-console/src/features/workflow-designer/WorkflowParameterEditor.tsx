import { AimOutlined } from '@ant-design/icons';
import { Button, Input, Select } from 'antd';
import { JsonValueEditor } from '../../shared/ui/JsonEditor/JsonValueEditor';
import type { JsonEntry } from '../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { useContext, useEffect, useId, useState } from 'react';
import { CozeWorkflowFormSections } from './CozeWorkflowFormSection';
import { WorkflowReferencePicker, type WorkflowReferenceOption } from './WorkflowReferencePicker';
import { recordValue } from './inspectors/WorkflowInspectorFields';
import {
  hasOwnBinding,
  bindingCompatibility,
  bindingConfig,
  type WorkflowBindingField,
  type WorkflowBindingSource
} from './workflowDataBinding';
import './WorkflowDataEditors.css';

export type WorkflowFieldDraft = { raw: string; error: string; parameterMode?: 'fixed' | 'reference'; durationUnit?: number; jsonDraft?: JsonEntry };
export type WorkflowParameterEditorProps = {
  fields: WorkflowBindingField[];
  inputs: WorkflowBindingSource[];
  config: Record<string, unknown>;
  editable: boolean;
  nodeNames?: Record<string, string>;
  drafts?: Record<string, WorkflowFieldDraft>;
  onChange: (config: Record<string, unknown>) => void;
  onFocusNode?: (nodeKey: string) => void;
  onDraftChange?: (field: string, draft: WorkflowFieldDraft | undefined) => void;
};

export function WorkflowParameterEditor(props: WorkflowParameterEditorProps) {
  const { fields, config } = props;
  const known = new Set(fields.map((field) => field.path));
  const extras = [
    ...new Set([
      ...Object.keys(recordValue(config.arguments)),
      ...Object.keys(recordValue(config.argumentRefs))
    ])
  ].filter((key) => !known.has(key));
  const passThrough =
    !hasOwnBinding(config, 'arguments') &&
    config.argumentRefs == null;
  return (
    <div className="workflow-parameter-editor">
      {passThrough ? (
        <p className="workflow-data-editor__notice">
          当前将整个节点输入传给工具。设置任一参数后，将使用下方明确配置的参数。
        </p>
      ) : null}
      {fields.map((field) => (
        <ParameterRow key={field.path} {...props} field={field} />
      ))}
      {extras.length ? (
        <p className="workflow-data-editor__notice">
          旧参数或未声明参数仍已保留：{extras.join('、')}。可在高级参数中检查。
        </p>
      ) : null}
    </div>
  );
}

function ParameterRow({
  field,
  inputs,
  config,
  editable,
  nodeNames,
  onChange,
  onFocusNode,
  drafts,
  onDraftChange
}: WorkflowParameterEditorProps & { field: WorkflowBindingField }) {
  const id = useId();
  const nativeControls = useContext(CozeWorkflowFormSections);
  const label = field.label || field.path;
  const refs = recordValue(config.argumentRefs);
  const values = recordValue(config.arguments);
  const configuredMode = hasOwnBinding(refs, field.path)
    ? 'reference'
    : hasOwnBinding(values, field.path)
      ? values[field.path] === null && field.nullable
        ? 'null'
        : 'fixed'
      : 'unset';
  const fieldPath = `arguments.${field.path}`;
  const draftMode = drafts?.[fieldPath]?.parameterMode;
  const [mode, setMode] = useState(draftMode ?? configuredMode);
  useEffect(() => setMode(draftMode ?? configuredMode), [configuredMode, draftMode]);
  const ref = refs[field.path];
  const selected = inputs.find(
    (source) => (source.referenceKey ?? source.path) === ref && source.argumentReference !== false
  );
  const refError = selected
    ? bindingCompatibility(field, selected)
    : ref !== undefined
      ? `待修复的引用：${String(ref)}`
      : undefined;
  const selectIndex = selected ? inputs.indexOf(selected) : -1;
  const groups = new Map<string | undefined, WorkflowReferenceOption>();
  if (mode === 'reference') {
    inputs.forEach((source, index) => {
      const key = source.sourceNodeKey;
      let group = groups.get(key);
      if (!group) {
        group = { value: referenceSourceKey(key), label: key ? nodeNames?.[key] || key : '节点输入', children: [] };
        groups.set(key, group);
      }
      const reason = bindingCompatibility(field, source);
      group.children?.push({
        value: String(index),
        disabled: Boolean(reason),
        label: reason ? `${source.path} · ${reason}` : source.path
      });
    });
  }
  return (
    <section className="workflow-parameter-editor__row" data-workflow-field={fieldPath}>
      <div className="workflow-parameter-editor__heading">
        <div className="workflow-parameter-editor__name">
          <strong>
            {label}
            {field.required ? <span aria-label="必填"> *</span> : null}
          </strong>
          {label !== field.path ? <code title={field.path}>{field.path}</code> : null}
        </div>
        <span>
          {typeLabel(field.type)}
          {field.nullable ? ' · 可为空' : ''}
        </span>
      </div>
      {field.description ? <small>{field.description}</small> : null}
      <div className="workflow-parameter-editor__value" data-mode={mode}>
        <Select aria-label={`${label}取值方式`} value={mode} disabled={!editable} style={{ width: '100%' }}
          placeholder="请选择取值方式" notFoundContent="暂无可选项"
          options={[{ value: 'unset', label: '未指定' }, { value: 'fixed', label: '固定值' }, { value: 'reference', label: '上游字段' }, ...(field.nullable ? [{ value: 'null', label: '空值（null）' }] : [])]}
          onChange={(next) => {
            setMode(next);
            if (next === configuredMode) onDraftChange?.(fieldPath, undefined);
            if (next !== 'unset' && next !== 'null' && next !== configuredMode)
              onDraftChange?.(fieldPath, {
                raw: '', parameterMode: next as 'fixed' | 'reference',
                error: next === 'reference' ? '请选择来源字段' : '请输入固定值'
              });
            if (next === 'null') {
              onChange(bindingConfig(config, field.path, { mode: 'fixed', value: null }));
              onDraftChange?.(fieldPath, undefined);
            }
            if (next === 'unset') {
              onChange(bindingConfig(config, field.path, { mode: 'unset' }));
              onDraftChange?.(fieldPath, undefined);
            }
          }}
        />
        {mode === 'fixed' ? (
          <TypedValueField
            key={id}
            field={field}
            label={`${label}固定值`}
            value={values[field.path]}
            disabled={!editable}
            controlledDraft={drafts !== undefined}
            draft={drafts?.[fieldPath]}
            onDraftChange={(draft) => onDraftChange?.(fieldPath, draft ? { ...draft, parameterMode: 'fixed' } : undefined)}
            onChange={(value) =>
              onChange(bindingConfig(config, field.path, { mode: 'fixed', value }))
            }
          />
        ) : null}
        {mode === 'reference' ? (
          <div
            className="workflow-parameter-editor__source"
            data-workflow-field={`argumentRefs.${field.path}`}
          >
            <WorkflowReferencePicker
              label={`${label}来源字段`}
              invalid={Boolean(drafts?.[fieldPath]) || Boolean(refError)}
              value={selectIndex < 0 ? undefined : [referenceSourceKey(selected?.sourceNodeKey), String(selectIndex)]}
              disabled={!editable}
              placeholder={ref !== undefined ? `待修复的引用：${String(ref)}` : '引用上游变量'}
              options={[...groups.values()]}
              onChange={value => {
                if (value.length !== 2) return;
                const source = inputs[Number(value[1])];
                if (!source || value[0] !== referenceSourceKey(source.sourceNodeKey) || bindingCompatibility(field, source)) return;
                onDraftChange?.(fieldPath, undefined);
                onChange(bindingConfig(config, field.path, { mode: 'reference', value: source.referenceKey ?? source.path }));
              }} />
            {selected?.sourceNodeKey && onFocusNode ? (
              <Button type={nativeControls ? 'text' : 'default'}
                icon={nativeControls ? <AimOutlined /> : undefined}
                aria-label={`定位来源 ${nodeNames?.[selected.sourceNodeKey] || selected.sourceNodeKey}`}
                title={`定位来源 ${nodeNames?.[selected.sourceNodeKey] || selected.sourceNodeKey}`}
                onClick={() => onFocusNode(selected.sourceNodeKey!)}>
                {nativeControls ? null : `定位来源 ${nodeNames?.[selected.sourceNodeKey] || selected.sourceNodeKey}`}
              </Button>
            ) : null}
          </div>
        ) : null}
        {mode === 'reference' && inputs.length === 0 ? (
          <small>暂无可引用字段，请检查上游连接和输出。</small>
        ) : null}
        {mode === 'reference' && refError ? <small className="workflow-data-editor__error">{refError}</small> : null}
      </div>
    </section>
  );
}

function referenceSourceKey(nodeKey?: string) {
  return nodeKey ? `node:${nodeKey}` : 'input';
}

export function TypedValueField({
  field,
  label,
  value,
  disabled,
  draft,
  controlledDraft,
  onDraftChange,
  onChange
}: {
  field: WorkflowBindingField;
  label: string;
  value: unknown;
  disabled: boolean;
  draft?: WorkflowFieldDraft;
  controlledDraft?: boolean;
  onDraftChange?: (draft: WorkflowFieldDraft | undefined) => void;
  onChange: (value: unknown) => void;
}) {
  const errorId = useId();
  const [localDraft, setLocalDraft] = useState<WorkflowFieldDraft>();
  const errorDraft = controlledDraft ? draft : localDraft;
  const raw =
    value === undefined
      ? ''
      : field.type === 'STRING'
        ? String(value)
        : JSON.stringify(value, null, 2);
  function commit(text: string) {
    let parsed: unknown;
    let error: string | undefined;
    if (field.type === 'STRING') parsed = text;
    else if (field.type === 'NUMBER') {
      parsed = text.trim() ? Number(text) : Number.NaN;
      if (!Number.isFinite(parsed) || (field.integer && !Number.isSafeInteger(parsed)))
        error = field.integer ? '请输入安全范围内的整数' : '请输入有效数字';
    }
    const next = error ? { raw: text, error } : undefined;
    setLocalDraft(next);
    onDraftChange?.(next);
    if (!error) onChange(parsed);
  }
  if (field.type === 'OBJECT' || field.type === 'LIST') {
    return (
      <JsonValueEditor
        label={label}
        value={value}
        kind={field.type === 'LIST' ? 'array' : 'object'}
        disabled={disabled}
        draft={errorDraft?.jsonDraft}
        onChange={onChange}
        onDraftChange={(jsonDraft, error) => {
          const next = jsonDraft
            ? { raw: '', error: error || '请完成字段输入', jsonDraft }
            : undefined;
          setLocalDraft(next);
          onDraftChange?.(next);
        }}
        onValidityChange={(valid, error) => {
          if (!valid && !errorDraft) {
            const next = { raw: '', error: error || '字段类型不正确' };
            setLocalDraft(next);
            onDraftChange?.(next);
          }
        }}
      />
    );
  }
  if (field.enumValues?.length || field.type === 'BOOLEAN') {
    const choices = field.enumValues?.length ? field.enumValues : [true, false];
    const index = choices.findIndex((option) => JSON.stringify(option) === JSON.stringify(value));
    return (
      <Select data-workflow-value="" aria-label={label} value={index < 0 ? undefined : String(index)} disabled={disabled} style={{ width: '100%' }}
        showSearch optionFilterProp="label"
        placeholder={value !== undefined ? `待修复：${JSON.stringify(value)}` : '请选择'} notFoundContent="暂无可选项"
        options={choices.map((option, i) => ({ value: String(i), label: option === true ? '是' : option === false ? '否' : typeof option === 'string' ? option : JSON.stringify(option) }))}
        onChange={next => { setLocalDraft(undefined); onDraftChange?.(undefined); onChange(choices[Number(next)]); }} />
    );
  }
  return (
    <>
      <Input
        data-workflow-value=""
        aria-label={label}
        aria-invalid={Boolean(errorDraft)}
        aria-describedby={errorDraft ? errorId : undefined}
        value={errorDraft?.raw ?? raw}
        disabled={disabled}
        onChange={event => commit(event.target.value)}
        placeholder={`请输入${label}`}
        inputMode={field.type === 'NUMBER' ? 'decimal' : undefined}
      />
      {errorDraft ? (
        <small id={errorId} role="alert" className="workflow-data-editor__error">
          {errorDraft.error}
        </small>
      ) : null}
    </>
  );
}

function typeLabel(type: string) {
  return (
    (
      { STRING: '文本', NUMBER: '数字', BOOLEAN: '是/否', OBJECT: '对象', LIST: '列表' } as Record<
        string,
        string
      >
    )[type] || type
  );
}
