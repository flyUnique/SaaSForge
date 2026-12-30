import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { Alert, Button, Checkbox, Form, Input, Select, Space, Spin, Typography } from 'antd';
import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';

import { getWorkflowRunForm, saveWorkflowRunFormDraft, submitWorkflowRunForm } from '../../shared/api/workflowRunApi';
import type { WorkflowRunForm } from '../../entities/workflow/types';
import { jsonObjectLabel, JsonObjectEditor, type JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { conditionValues, fieldsFrom, formPayload, matches, requiredField, WorkflowFieldError } from './workflowFormFields';

export type WorkflowFormNavigationProtection = 'dirty' | 'pending';

export function WorkflowFormWorkbench({ runId, nodeRunId, onComplete, onNavigationProtectionChange }: {
  runId: string; nodeRunId: string; onComplete: (trigger: HTMLElement) => Promise<void>;
  onNavigationProtectionChange?: (nodeRunId: string, protection?: WorkflowFormNavigationProtection) => void;
}) {
  const { message, feedbackError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const [view, setView] = useState<WorkflowRunForm>();
  const [data, setData] = useState<Record<string, unknown>>({});
  const [objectDrafts, setObjectDrafts] = useState<Record<string, Record<string, unknown> | undefined>>({});
  const [error, setError] = useState<string | WorkflowFieldError>();
  const fieldId = useId();
  const [loading, setLoading] = useState(false);
  const [pending, setPending] = useState<'save' | 'submit'>();
  const [dirty, setDirty] = useState(false);
  const locallyProtected = !onNavigationProtectionChange;
  const navigation = useDraftNavigationGuard(locallyProtected && dirty, undefined, { pending: locallyProtected && Boolean(pending) });
  const [selectedPort, setSelectedPort] = useState<string>();
  const lockRef = useRef(false);
  const requestRef = useRef<{ fingerprint: string; idempotencyKey: string }>();
  const generationRef = useRef(0);
  const objectEditors = useRef<Record<string, JsonObjectEditorHandle | null>>({});
  const editedObjectFields = useRef(new Set<string>());
  const load = useCallback(async () => {
    const generation = ++generationRef.current;
    setLoading(true);
    try {
      const result = await getWorkflowRunForm(runId, nodeRunId);
      if (generation !== generationRef.current) return;
      setView(result);
      setSelectedPort(result.allowedPorts.includes('success') ? 'success' : result.allowedPorts[0]);
      setData(result.draftPayload);
      setObjectDrafts({});
      editedObjectFields.current.clear();
      setDirty(false);
      setError(undefined);
    } catch { if (generation === generationRef.current) setError('表单加载失败，请重试或确认当前账号的办理权限。'); }
    finally { if (generation === generationRef.current) setLoading(false); }
  }, [nodeRunId, runId]);
  useEffect(() => { void load(); return () => { generationRef.current += 1; }; }, [load]);
  useLayoutEffect(() => {
    onNavigationProtectionChange?.(nodeRunId, pending ? 'pending' : dirty ? 'dirty' : undefined);
  }, [dirty, nodeRunId, onNavigationProtectionChange, pending]);
  useLayoutEffect(() => () => onNavigationProtectionChange?.(nodeRunId), [nodeRunId, onNavigationProtectionChange]);
  const fields = fieldsFrom(view);
  const drafts = { ...data, ...objectDrafts };
  const conditionData = conditionValues(fields, drafts);
  const invalidIndex = error instanceof WorkflowFieldError ? fields.findIndex(field => field.key === error.key) : -1;
  useEffect(() => {
    if (invalidIndex < 0 || loading || pending) return;
    const control = document.getElementById(fieldId + invalidIndex);
    control?.focus({ preventScroll: true });
    control?.scrollIntoView?.({ block: 'center' });
  }, [error, fieldId, invalidIndex, loading, pending]);
  const writable = Boolean(view?.allowedActions.some(action => action === 'SAVE_DRAFT' || action === 'SUBMIT'));
  const disabled = !writable || loading || Boolean(pending);
  const edited = (key: string) => {
    setDirty(true);
    const invalid = fields[invalidIndex];
    if (invalid && (invalid.key === key || invalid.visibleWhen?.some(rule => rule.field === key)
        || invalid.requiredWhen?.some(rule => rule.field === key))) setError(undefined);
  };
  const update = (key: string, value: unknown) => {
    if (disabled || lockRef.current) return;
    setData(current => ({ ...current, [key]: value }));
    edited(key);
  };
  const act = async (action: 'save' | 'submit', trigger: HTMLElement) => {
    if (!view || loading || lockRef.current || !view.allowedActions.includes(action === 'save' ? 'SAVE_DRAFT' : 'SUBMIT')) return;
    let submitted: Record<string, unknown>;
    try {
      const values = { ...drafts };
      for (const field of fields.filter(item => item.type === 'JSON_OBJECT' && matches(item.visibleWhen, conditionData))) {
        const value = data[field.key] ?? field.defaultValue;
        if ((value === undefined || value === '') && !editedObjectFields.current.has(field.key)) continue;
        const editor = objectEditors.current[field.key];
        if (editor) {
          try { values[field.key] = editor.validate(); }
          catch { setError(undefined); return; } // JsonObjectEditor locates and describes the invalid entry.
        }
      }
      submitted = formPayload(fields, values, action === 'submit');
    } catch (failure) {
      setError(failure instanceof WorkflowFieldError ? failure : '请检查表单内容');
      return;
    }
    lockRef.current = true;
    setPending(action);
    setError(undefined);
    const input = { expectedVersionNo: view.versionNo, data: submitted };
    const fingerprint = JSON.stringify(input);
    if (requestRef.current?.fingerprint !== fingerprint) requestRef.current = { fingerprint, idempotencyKey: `form-${nodeRunId}-${crypto.randomUUID()}` };
    try {
      if (action === 'save') {
        const result = await saveWorkflowRunFormDraft(runId, nodeRunId, { ...input, clientRevision: requestRef.current.idempotencyKey });
        setView(result);
        setData(result.draftPayload);
        setObjectDrafts({});
        editedObjectFields.current.clear();
      } else {
        await submitWorkflowRunForm(runId, nodeRunId, { ...input, selectedPorts: selectedPort ? [selectedPort] : [] });
        setView({ ...view, allowedActions: ['VIEW'] });
      }
      setDirty(false);
      message.success(action === 'save' ? '表单草稿已保存' : '表单已提交');
      if (action === 'submit') await onComplete(trigger);
    } catch { setError('操作失败，输入已保留。可重试；如版本冲突，请核对服务器最新内容后重新办理。'); }
    finally { lockRef.current = false; setPending(undefined); }
  };
  return <>{locallyProtected && navigation.hasRouter ? <DraftRouteGuard blocked={dirty} pending={Boolean(pending)} /> : null}{feedbackError}{<Spin spinning={loading && !view}><Space direction="vertical" style={{ width: '100%' }}>
    {typeof error === 'string' ? <Alert showIcon type="error" message={error} /> : null}
    {view ? <>
      <Typography.Text>所需材料：{fields.filter(field => requiredField(field, conditionData) && matches(field.visibleWhen, conditionData)).map(field => field.label).join('、') || '按下列表单填写'}</Typography.Text>
      <Form scrollToFirstError={{ focus: true }} layout="vertical" disabled={disabled}>
        {fields.map((field, index) => {
          const value = data[field.key] ?? field.defaultValue;
          const required = requiredField(field, conditionData);
          const invalid = invalidIndex === index && error instanceof WorkflowFieldError;
          const id = fieldId + index;
          const props = { id, 'aria-label': field.label, 'aria-required': required, 'aria-invalid': invalid || undefined,
            'aria-describedby': invalid ? id + '-error' : undefined };
          return <Form.Item key={field.key} label={field.label} required={required} hidden={!matches(field.visibleWhen, conditionData)}
            {...(field.type === 'JSON_OBJECT' ? jsonObjectLabel : { htmlFor: id })} validateStatus={invalid ? 'error' : undefined}
            help={invalid && <span role="alert" id={id + '-error'}>{error.message}</span>}>
            {field.type === 'BOOLEAN' ? <Checkbox {...props} checked={value === true} onChange={event => update(field.key, event.target.checked)}>是</Checkbox>
              : field.type === 'SELECT' || field.type === 'MULTI_SELECT' ? <Select {...props} mode={field.type === 'MULTI_SELECT' ? 'multiple' : undefined}
                value={value as string | string[] | undefined} options={(field.options ?? []).map(option => ({ value: option, label: option }))} onChange={next => update(field.key, next)} />
                : field.type === 'JSON_OBJECT' ? <div {...props} role="group" tabIndex={-1}>
                  <JsonObjectEditor ref={editor => { objectEditors.current[field.key] = editor; }} ariaLabelPrefix={field.label}
                    value={value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : undefined}
                    onEdit={() => { editedObjectFields.current.add(field.key); edited(field.key); }}
                    onDraftChange={draft => setObjectDrafts(current => ({ ...current, [field.key]: draft }))} disabled={disabled} />
                </div>
                  : field.type === 'TEXTAREA' ? <Input.TextArea {...props} value={String(value ?? '')} maxLength={field.maxLength} onChange={event => update(field.key, event.target.value)} />
                    : <Input {...props} value={String(value ?? '')} type={field.type === 'DATE' ? 'date' : ['INTEGER', 'DECIMAL'].includes(field.type) ? 'number' : 'text'}
                      placeholder={field.type === 'DATETIME' ? '2026-09-07T09:00:00+08:00' : field.type === 'FILE_REF' ? '填写已上传材料的文件引用' : undefined}
                      maxLength={field.maxLength} min={field.minimum} max={field.maximum} step={field.type === 'DECIMAL' ? 'any' : undefined}
                      onChange={event => update(field.key, event.target.value)} />}
          </Form.Item>;
        })}
      </Form>
      <Space wrap>
        {view.allowedActions.includes('SAVE_DRAFT') ? <Button disabled={loading || pending === 'submit'} aria-busy={pending === 'save'} loading={pending === 'save'} onClick={event => void act('save', event.currentTarget)}>保存草稿</Button> : null}
        {view.allowedPorts.length > 1 ? <Select aria-label="提交后流向" value={selectedPort} options={view.allowedPorts.map(port => ({ value: port, label: port }))} onChange={setSelectedPort} disabled={disabled} /> : null}
        {view.allowedActions.includes('SUBMIT') ? <Button type="primary" disabled={loading || pending === 'save'} aria-busy={pending === 'submit'} loading={pending === 'submit'} onClick={event => void act('submit', event.currentTarget)}>提交表单</Button> : null}
        {!writable ? <Typography.Text type="secondary">当前表单只读</Typography.Text> : null}
      </Space>
    </> : null}
    <Button disabled={Boolean(pending)} loading={loading} onClick={async () => { if (!dirty || await confirmAction({ title: '重新加载表单？', content: '重新加载会覆盖未保存的表单输入。', okText: '重新加载', cancelText: '继续编辑' })) void load(); }}>重新加载表单</Button>
  </Space></Spin>}</>;
}
