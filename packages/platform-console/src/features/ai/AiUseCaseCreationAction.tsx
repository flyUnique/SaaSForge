import { executionModeOptions } from '../../entities/ai/executionMode';
import { PlusOutlined } from '@ant-design/icons';
import { Alert, Button, Form, Input, InputNumber, Select, Space, Switch } from 'antd';
import { useState } from 'react';
import type { AiModelProfileSummary, AiUseCaseDetail, AiUseCaseOwnerScope, CreateAiUseCasePayload } from '../../entities/ai/types';
import { createAiUseCase } from '../../shared/api/aiUseCaseApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { AiModelProfileSelect } from './AiUseCaseModelSelector';

type Props = {
  profiles: AiModelProfileSummary[];
  loading: boolean;
  catalogError?: string;
  canWrite: boolean;
  canCreateApp: boolean;
  disabled?: boolean;
  onCreated: (detail: AiUseCaseDetail, scope: AiUseCaseOwnerScope) => void;
};

/** First ordinary aggregate creation; activation remains in the existing prompt editor. */
export function AiUseCaseCreationAction({ profiles, loading, catalogError, canWrite, canCreateApp, disabled, onCreated }: Props) {
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm<CreateAiUseCasePayload>();
  const editor = useEditorInteraction({ open, busy: disabled, onClose: () => setOpen(false) });
  const scopeOptions = [{ value: 'TENANT', label: '当前租户' }, ...(canCreateApp ? [{ value: 'APP', label: 'App 共享' }] : [])];
  async function create() {
    if (!canWrite || loading || catalogError || profiles.length === 0) return;
    await editor.submit(async isCurrent => {
      const values = await form.validateFields();
      if (values.ownerScope === 'APP' && !canCreateApp) return;
      try {
        const next = await createAiUseCase(values);
        if (!isCurrent()) return;
        editor.markClean();
        setOpen(false);
        onCreated(next, values.ownerScope);
      } catch (failure) {
        if (isCurrent()) editor.setError(failure instanceof Error ? failure.message : '创建失败，输入已保留。');
      }
    }, form);
  }
  if (!canWrite) return null;
  return <>
    <Button type="primary" icon={<PlusOutlined aria-hidden />} disabled={disabled || editor.pending} onClick={() => {
      setOpen(true);
    }}>新建用例</Button>
    <DetailDrawer title="新建 AI 用例" open={open} width={720} destroyOnHidden
      closable={!editor.pending} keyboard={!editor.pending} maskClosable={!editor.pending} onClose={() => void editor.close()}
      footer={<Space><Button disabled={editor.pending} onClick={() => void editor.close()}>关闭</Button>
        <Button type="primary" loading={editor.pending} disabled={disabled || loading || Boolean(catalogError) || profiles.length === 0}
          onClick={() => void create()}>创建草稿</Button></Space>}>
      <Alert type="info" showIcon message="创建用例和首个草稿。创建后可继续编辑，并激活提示词供后续调用。" />
      {catalogError && <Alert type="error" showIcon message={catalogError} />}
      {editor.error && <Alert type="error" showIcon message={editor.error} description="输入已保留，请检查后重试。" />}
      <Form form={form} clearOnDestroy layout="vertical" disabled={editor.pending} scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty}
        initialValues={{ ownerScope: 'TENANT', executionMode: 'SYNC', allowRawInput: false, variableSchemaJson: '{}',
          outputJsonSchema: '{}', temperature: '0.1', maxOutputTokens: 200 }}>
        <Form.Item name="ownerScope" label="作用域" rules={[{ required: true }]}><Select options={scopeOptions} /></Form.Item>
        <Form.Item name="useCaseCode" label="用例编码" rules={[{ required: true, whitespace: true }]}><Input /></Form.Item>
        <Form.Item name="modelProfileCode" label="模型" rules={[{ required: true, message: '请选择已注册模型' }, {
          validator: (_, value) => profiles.some(profile => profile.code === value) ? Promise.resolve() : Promise.reject(new Error('请选择可用的已注册模型'))
        }]}><AiModelProfileSelect profiles={profiles} loading={loading} catalogError={catalogError} disabled={editor.pending} /></Form.Item>
        <Form.Item name="executionMode" label="执行模式" rules={[{ required: true }]}><Select options={executionModeOptions} /></Form.Item>
        <Form.Item name="allowRawInput" label="允许原文" valuePropName="checked"><Switch /></Form.Item>
        <Form.Item name="requiredSensitivePermission" label="敏感权限码" dependencies={['allowRawInput']}
          rules={[({ getFieldValue }) => ({ validator: (_, value) => !getFieldValue('allowRawInput') || typeof value === 'string' && value.trim()
            ? Promise.resolve() : Promise.reject(new Error('允许原文时必须声明敏感权限码')) })]}><Input /></Form.Item>
        <Form.Item name="systemPromptTemplate" label="系统提示词" rules={[{ required: true, whitespace: true }]}><Input.TextArea rows={4} /></Form.Item>
        <Form.Item name="userPromptTemplate" label="用户提示词" rules={[{ required: true, whitespace: true }]}><Input.TextArea rows={4} /></Form.Item>
        <Form.Item name="variableSchemaJson" label="变量 Schema JSON" rules={[{ required: true }, { validator: jsonObject }]}><Input.TextArea rows={4} /></Form.Item>
        <Form.Item name="outputJsonSchema" label="输出 Schema JSON" rules={[{ required: true }, { validator: jsonObject }]}><Input.TextArea rows={4} /></Form.Item>
        <Form.Item name="temperature" label="temperature" rules={[{ required: true }, { validator: (_, value) => typeof value === 'string' && value.trim() &&
          Number.isFinite(Number(value)) && Number(value) >= 0 && Number(value) <= 2 ? Promise.resolve() : Promise.reject(new Error('temperature 必须介于 0 和 2')) }]}><Input /></Form.Item>
        <Form.Item name="maxOutputTokens" label="最大输出 Token" rules={[{ required: true }]}><InputNumber min={1} precision={0} style={{ width: '100%' }} /></Form.Item>
      </Form>
    </DetailDrawer>
  </>;
}
async function jsonObject(_: unknown, value: string) {
  try {
    const parsed: unknown = JSON.parse(value);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('object');
  } catch { throw new Error('请输入 JSON 对象'); }
}
