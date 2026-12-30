import { CopyableText } from '../../shared/design/CopyableText';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { Alert, Button, Form, Input, Modal, Select, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { HttpEndpointProfile, HttpMethod } from '../../entities/http-profile/types';
import { submitHttpCallback } from '../../shared/api/httpProfileApi';
import { ApiError } from '../../shared/api/httpClient';
import type { HttpCallbackPayload } from '../../shared/api/httpProfileApi';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { jsonObjectField, JsonObjectEditor } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import type { JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { useAuth } from '../auth/AuthProvider';

type Values = { path: string; method: HttpMethod; body?: string };
export function HttpCallbackDialog({ profile, onClose }: { profile: HttpEndpointProfile; onClose: () => void }) {
  useOverlayFocusRestore();
  const { sessionVersion } = useAuth();
  const [form] = Form.useForm<Values>();
  const headers = useRef<JsonObjectEditorHandle>(null);
  const [jobId, setJobId] = useState<string>();
  const [submitted, setSubmitted] = useState(false);
  const snapshot = useRef<HttpCallbackPayload>();
  const editor = useEditorInteraction({ open: true, identity: `${sessionVersion}:${profile.id}`, onClose });
  useEffect(() => { snapshot.current = undefined; setSubmitted(false); setJobId(undefined); form.resetFields(); }, [sessionVersion, profile.id, form]);
  async function submit() {
    return editor.submit(async isCurrent => {
      if (!snapshot.current) {
        const values = await form.validateFields();
        const raw = headers.current?.validate() ?? {};
        if (Object.values(raw).some(value => typeof value !== 'string')) {
          editor.setError('业务请求头的值必须是字符串'); return;
        }
        snapshot.current = { path: values.path, method: values.method, body: values.body ?? '', headers: raw as Record<string, string>, idempotencyKey: crypto.randomUUID() };
      }
      setSubmitted(true);
      try {
        const result = await submitHttpCallback(profile.id, snapshot.current);
        if (!isCurrent()) return;
        editor.markClean(); setJobId(result.jobId);
      } catch (failure) {
        if (!isCurrent()) return;
        if (failure instanceof ApiError && failure.status != null && [400, 401, 403, 404, 409, 422].includes(failure.status)) {
          snapshot.current = undefined; setSubmitted(false);
          editor.setError('调用未被受理，请检查端点权限、路径和请求参数后修改重试。');
        } else {
          editor.setError('提交结果尚未确认，请重试以核对同一调用；输入已保留。');
        }
      }
    }, form);
  }
  return <Modal open title={`异步调用 ${profile.profileName}`} onCancel={() => void editor.close()} destroyOnHidden
    maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}
    footer={<Space><Button disabled={editor.pending} onClick={() => void editor.close()}>关闭</Button>
      {!jobId && <Button type="primary" loading={editor.pending} onClick={() => void submit()}>提交调用</Button>}</Space>}>
    {editor.error && <Alert type="error" showIcon message={editor.error} />}
    {jobId ? <Space direction="vertical"><Alert type="success" showIcon message="调用已提交" />
      <CopyableText label="异步任务 ID" value={jobId} />
      <Typography.Link href={`/platform/async-jobs?jobId=${encodeURIComponent(jobId)}`}>查看异步任务</Typography.Link>
    </Space> : <Form form={form} layout="vertical" initialValues={{ method: profile.allowedMethods[0], path: '' }}
      disabled={editor.pending || submitted} onValuesChange={editor.markDirty}>
      <Form.Item label="请求路径" name="path" rules={[{ required: true, message: '请输入请求路径' }, { pattern: /^\/(?!\/)/, message: '请输入端点下的绝对路径' }]}><Input aria-label="请求路径" /></Form.Item>
      <Form.Item label="请求方法" name="method" rules={[{ required: true }]}><Select aria-label="请求方法" options={profile.allowedMethods.map(value => ({ value, label: value }))} /></Form.Item>
      <Form.Item {...jsonObjectField('业务请求头')} extra="认证材料由凭据绑定注入。"><JsonObjectEditor ref={headers} ariaLabelPrefix="业务请求头" addButtonLabel="新增请求头" emptyText="无业务请求头" disabled={editor.pending || submitted} onEdit={editor.markDirty} /></Form.Item>
      <Form.Item label="请求正文" name="body"><Input.TextArea aria-label="请求正文" autoSize={{ minRows: 3, maxRows: 10 }} /></Form.Item>
    </Form>}
  </Modal>;
}
