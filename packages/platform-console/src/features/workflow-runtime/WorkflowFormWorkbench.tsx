import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { Alert, Button, Checkbox, Form, Input, Select, Space, Spin, Typography } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';

import { getWorkflowRunForm, saveWorkflowRunFormDraft, submitWorkflowRunForm } from '../../shared/api/workflowRunApi';
import type { WorkflowRunForm } from '../../entities/workflow/types';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';

type Field = {
  key: string; label: string; type: string; required?: boolean; options?: string[];
  defaultValue?: unknown; minLength?: number; maxLength?: number; minimum?: number; maximum?: number;
  visibleWhen?: Condition[]; requiredWhen?: Condition[];
};
type Condition = { field: string; operator: string; value?: unknown };
export type WorkflowFormNavigationProtection = 'dirty' | 'pending';

export function WorkflowFormWorkbench({ runId, nodeRunId, onComplete, onNavigationProtectionChange }: {
  runId: string; nodeRunId: string; onComplete: () => Promise<void>;
  onNavigationProtectionChange?: (nodeRunId: string, protection?: WorkflowFormNavigationProtection) => void;
}) {
  const { message, feedbackError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const [view, setView] = useState<WorkflowRunForm>();
  const [data, setData] = useState<Record<string, unknown>>({});
  const [objectDrafts, setObjectDrafts] = useState<Record<string, Record<string, unknown> | undefined>>({});
  const [error, setError] = useState<string>();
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
  const conditionData = { ...data, ...objectDrafts };
  const writable = Boolean(view?.allowedActions.some(action => action === 'SAVE_DRAFT' || action === 'SUBMIT'));
  const update = (key: string, value: unknown) => { if (lockRef.current) return; setData(current => ({ ...current, [key]: value })); setDirty(true); };
  const act = async (action: 'save' | 'submit') => {
    if (!view || lockRef.current || !view.allowedActions.includes(action === 'save' ? 'SAVE_DRAFT' : 'SUBMIT')) return;
    let submitted: Record<string, unknown>;
    try {
      const values = { ...conditionData };
      for (const field of fields.filter(item => item.type === 'JSON_OBJECT' && matches(item.visibleWhen, conditionData))) {
        const value = data[field.key] ?? field.defaultValue;
        if ((value === undefined || value === '') && !editedObjectFields.current.has(field.key)) continue;
        const editor = objectEditors.current[field.key];
        if (editor) values[field.key] = editor.validate();
      }
      submitted = formPayload(fields, values, action === 'submit');
    }
    catch (failure) { setError(failure instanceof Error ? failure.message : '请检查表单内容'); return; }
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
      if (action === 'submit') await onComplete();
    } catch { setError('操作失败，输入已保留。可重试；如版本冲突，请核对服务器最新内容后重新办理。'); }
    finally { lockRef.current = false; setPending(undefined); }
  };
  return <>{locallyProtected && navigation.hasRouter ? <DraftRouteGuard blocked={dirty} pending={Boolean(pending)} /> : null}{feedbackError}{<Spin spinning={loading && !view}><Space direction="vertical" style={{ width: '100%' }}>
    {error ? <Alert showIcon type="error" message={error} /> : null}
    {view ? <>
      <Typography.Text>所需材料：{fields.filter(field => field.required).map(field => field.label).join('、') || '按下列表单填写'}</Typography.Text>
      <Form scrollToFirstError={{ focus: true }} layout="vertical" disabled={!writable || Boolean(pending)}>
        {fields.map(field => {
          const value = data[field.key] ?? field.defaultValue;
          const required = field.required || Boolean(field.requiredWhen?.length && matches(field.requiredWhen, conditionData));
          return <Form.Item key={field.key} label={field.label} required={required} hidden={!matches(field.visibleWhen, conditionData)}>
            {field.type === 'BOOLEAN' ? <Checkbox aria-label={field.label} checked={value === true} onChange={event => update(field.key, event.target.checked)}>是</Checkbox>
              : field.type === 'SELECT' || field.type === 'MULTI_SELECT' ? <Select aria-label={field.label} mode={field.type === 'MULTI_SELECT' ? 'multiple' : undefined} value={value as string | string[] | undefined} options={(field.options ?? []).map(option => ({ value: option, label: option }))} onChange={next => update(field.key, next)} />
                : field.type === 'JSON_OBJECT' ? <JsonObjectEditor ref={editor => { objectEditors.current[field.key] = editor; }} ariaLabelPrefix={field.label} value={value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : undefined} onEdit={() => { editedObjectFields.current.add(field.key); setDirty(true); }} onDraftChange={draft => setObjectDrafts(current => ({ ...current, [field.key]: draft }))} disabled={!writable || Boolean(pending)} />
                  : field.type === 'TEXTAREA' ? <Input.TextArea aria-label={field.label} value={String(value ?? '')} maxLength={field.maxLength} onChange={event => update(field.key, event.target.value)} />
                    : <Input aria-label={field.label} value={String(value ?? '')} type={field.type === 'DATE' ? 'date' : ['INTEGER', 'DECIMAL'].includes(field.type) ? 'number' : 'text'} placeholder={field.type === 'DATETIME' ? '2026-09-07T09:00:00+08:00' : field.type === 'FILE_REF' ? '填写已上传材料的文件引用' : undefined} maxLength={field.maxLength} min={field.minimum} max={field.maximum} onChange={event => update(field.key, ['INTEGER', 'DECIMAL'].includes(field.type) && event.target.value !== '' ? Number(event.target.value) : event.target.value)} />}
          </Form.Item>;
        })}
      </Form>
      <Space>
        {view.allowedActions.includes('SAVE_DRAFT') ? <Button disabled={Boolean(pending)} loading={pending === 'save'} onClick={() => void act('save')}>保存草稿</Button> : null}
        {view.allowedPorts.length > 1 ? <Select aria-label="提交后流向" value={selectedPort} options={view.allowedPorts.map(port => ({ value: port, label: port }))} onChange={setSelectedPort} disabled={Boolean(pending)} /> : null}
        {view.allowedActions.includes('SUBMIT') ? <Button type="primary" disabled={Boolean(pending)} loading={pending === 'submit'} onClick={() => void act('submit')}>提交表单</Button> : null}
        {!writable ? <Typography.Text type="secondary">当前表单只读</Typography.Text> : null}
      </Space>
    </> : null}
    <Button disabled={Boolean(pending)} onClick={async () => { if (!dirty || await confirmAction({ title: '重新加载表单？', content: '重新加载会覆盖未保存的表单输入。', okText: '重新加载', cancelText: '继续编辑' })) void load(); }}>重新加载表单</Button>
  </Space></Spin>}</>;
}

function fieldsFrom(view?: WorkflowRunForm): Field[] {
  return Array.isArray(view?.formConfig.fields) ? view.formConfig.fields.filter((field): field is Field => Boolean(field) && typeof field === 'object' && typeof field.key === 'string' && typeof field.label === 'string' && typeof field.type === 'string') : [];
}

function matches(conditions: Condition[] | undefined, data: Record<string, unknown>) {
  return !conditions?.length || conditions.every(condition => {
    const value = data[condition.field];
    if (condition.operator === 'EQUALS') return value === condition.value;
    if (condition.operator === 'NOT_EQUALS') return value !== condition.value;
    if (condition.operator === 'CONTAINS') return Array.isArray(value) ? value.includes(condition.value) : typeof value === 'string' && value.includes(String(condition.value));
    if (condition.operator === 'NOT_EMPTY') return !isEmptyConditionValue(value);
    return false;
  });
}

function isEmptyConditionValue(value: unknown) {
  if (value == null) return true;
  if (typeof value === 'string') return value.trim().length === 0;
  if (Array.isArray(value)) return value.length === 0;
  if (typeof value === 'object') return Object.keys(value).length === 0;
  return false;
}

function formPayload(fields: Field[], data: Record<string, unknown>, required: boolean) {
  const payload: Record<string, unknown> = {};
  for (const field of fields.filter(item => matches(item.visibleWhen, data))) {
    const value = data[field.key] ?? field.defaultValue;
    if (value === undefined || value === '' || (Array.isArray(value) && value.length === 0)) {
      if (required && (field.required || Boolean(field.requiredWhen?.length && matches(field.requiredWhen, data)))) throw new Error(`请填写${field.label}`);
      continue;
    }
    if (field.type === 'JSON_OBJECT') {
      if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(`${field.label}必须是有效的对象`);
      payload[field.key] = value;
    } else if (['INTEGER', 'DECIMAL'].includes(field.type)) {
      const number = Number(value);
      if (!Number.isFinite(number) || (field.type === 'INTEGER' && !Number.isSafeInteger(number))) throw new Error(`请检查${field.label}的数值`);
      payload[field.key] = number;
    } else payload[field.key] = value;
  }
  return payload;
}
