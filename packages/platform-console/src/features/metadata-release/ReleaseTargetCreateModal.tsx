import { useReleaseTargetEditor } from './useReleaseTargetEditor';
import { Alert, Button, Form, Input, Modal, Space, Typography } from 'antd';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { releaseTargetError } from './releaseTargetErrors';
import { CredentialSelect } from '../credentials/CredentialSelect';

import { createReleaseTarget } from '../../shared/api/metadataReleaseApi';
import type { CreateReleaseTargetInput, ReleaseTargetView } from '../../shared/api/metadataReleaseApi';

type TargetFormValues = {
  targetCode: string;
  targetEnvironmentId: string;
  serviceBaseUrl: string;
  credentialId: string;
};

type Props = {
  open: boolean;
  appCode?: string;
  onClose: (refresh: boolean) => void;
  onCreated: (target: ReleaseTargetView) => void;
};

export function ReleaseTargetCreateModal({ open, appCode, onClose, onCreated }: Props) {
  const [form] = Form.useForm<TargetFormValues>();
  useOverlayFocusRestore(open);
  const editor = useReleaseTargetEditor({ open, identity: appCode, onClose: close });

  function close(refresh: boolean) {
    form.resetFields();
    onClose(refresh);
  }

  function save(values: TargetFormValues) {
    return editor.submit(async isCurrent => {
      if (!appCode || !isCurrent()) return;
      const input: CreateReleaseTargetInput = {
        targetCode: values.targetCode.trim(),
        targetEnvironmentId: values.targetEnvironmentId.trim(),
        serviceBaseUrl: values.serviceBaseUrl.trim(),
        credentialId: values.credentialId
      };
      try {
        const target = await createReleaseTarget(input);
        if (!isCurrent()) return;
        editor.markClean();
        onCreated(target);
        close(false);
      } catch (caught) {
        if (!isCurrent()) return;
        const failure = releaseTargetError(caught);
        if (failure) editor.reportFieldError(form, failure.field, failure.message);
        else editor.reportFailure(caught, '目标环境登记失败');
      }
    }, form);
  }

  return (
    <Modal maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}
      title="登记目标环境" open={open} onCancel={() => void editor.close()} footer={null} destroyOnHidden>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert type="info" showIcon message="验证目标身份后登记，不会立即推送"
          description="从目标环境管理员获取环境 ID，并在当前 App 的通用凭据中选择该环境的专用 API Key。" />
        <Form disabled={editor.pending} scrollToFirstError={{ focus: true }} onValuesChange={() => { editor.markDirty(); editor.setError(undefined); }}
          form={form} layout="vertical" onFinish={save}>
          <Form.Item label="当前 App">
            <Input value={appCode ?? ''} readOnly aria-label="当前 App" />
          </Form.Item>
          <Form.Item name="targetCode" label="目标代码" rules={[{ required: true, whitespace: true, message: '请输入目标代码' }]}>
            <Input aria-label="目标代码" placeholder="例如 test" maxLength={100} />
          </Form.Item>
          <Form.Item name="targetEnvironmentId" label="目标环境 ID"
            rules={[{ required: true, whitespace: true, message: '请输入目标环境 ID' }]}>
            <Input aria-label="目标环境 ID" maxLength={128} />
          </Form.Item>
          <Form.Item name="serviceBaseUrl" label="目标服务地址" rules={[{ required: true, whitespace: true, message: '请输入目标服务地址' }, { type: 'url', message: '请输入完整的 HTTP 或 HTTPS URL' }]}>
            <Input aria-label="目标服务地址" placeholder="https://target.example.com" />
          </Form.Item>
          <Form.Item name="credentialId" label="目标 App API Key" rules={[{ required: true, message: '请选择 App API Key' }]}>
            <CredentialSelect scope="app" kinds={['API_KEY']} label="目标 App API Key" />
          </Form.Item>
          <Typography.Text type="secondary">非本机环境只允许 HTTPS。验证成功后，目标会使用选中凭据的当前材料版本。</Typography.Text>
          <Form.Item style={{ marginTop: 16, marginBottom: 0 }}>
            <Space>
              <Button onClick={() => void editor.close()} disabled={editor.pending}>取消</Button>
              <Button type="primary" htmlType="submit" loading={editor.pending} disabled={!appCode}>验证并登记</Button>
            </Space>
          </Form.Item>
        </Form>
      </Space>
    </Modal>
  );
}
