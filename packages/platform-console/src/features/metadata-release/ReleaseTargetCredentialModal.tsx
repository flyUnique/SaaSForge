import { Alert, Form, Modal, Typography } from 'antd';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { releaseTargetError } from './releaseTargetErrors';
import { replaceReleaseTargetCredential, type ReleaseTargetView } from '../../shared/api/metadataReleaseApi';
import { useReleaseTargetEditor } from './useReleaseTargetEditor';
import { CredentialSelect } from '../credentials/CredentialSelect';

type Props = {
  target: ReleaseTargetView;
  opener: HTMLElement;
  returnFocusTo: () => HTMLElement | null;
  onClose: (refresh: boolean) => void;
  onUpdated: (updated: ReleaseTargetView) => void;
};

export function ReleaseTargetCredentialModal({ target, opener, returnFocusTo, onClose, onUpdated }: Props) {
  useOverlayFocusRestore(true, opener, returnFocusTo);
  const [form] = Form.useForm<{ credentialId?: string }>();
  const credentialId = Form.useWatch('credentialId', form);
  const editor = useReleaseTargetEditor({ open: true, identity: target.targetId, onClose });

  function replace() {
    if (!credentialId) return;
    void editor.submit(async isCurrent => {
      if (!isCurrent()) return;
      try {
        const updated = await replaceReleaseTargetCredential(target.targetId, target.versionNo, credentialId);
        if (!isCurrent()) return;
        editor.markClean();
        onUpdated(updated);
        onClose(false);
      } catch (caught) {
        if (!isCurrent()) return;
        const failure = releaseTargetError(caught);
        if (failure?.field === 'credentialId') editor.reportFieldError(form, failure.field, failure.message);
        else editor.reportFailure(caught, '目标 API Key 替换失败');
      }
    });
  }

  return <Modal title={`替换目标 API Key · ${target.targetCode}`} open
    maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}
    cancelButtonProps={{ disabled: editor.pending }} onCancel={() => void editor.close()}
    onOk={replace} okText="验证并替换" okButtonProps={{ disabled: !credentialId }} confirmLoading={editor.pending}>
    <Typography.Paragraph type="secondary">验证成功后，新发布会使用所选凭据，已有发布继续使用其原凭据查询收据和补传附件。</Typography.Paragraph>
    {editor.error && <Alert type="error" showIcon message={editor.error} />}
    <Form form={form} disabled={editor.pending} onValuesChange={({ credentialId: value }) => {
      editor.setError(undefined);
      if (value) editor.markDirty();
      else editor.markClean();
    }}>
      <Form.Item name="credentialId" rules={[{ required: true, message: '请选择 App API Key' }]}>
        <CredentialSelect label="新 App API Key" scope="app" kinds={['API_KEY']} disabled={editor.pending} />
      </Form.Item>
    </Form>
  </Modal>;
}
