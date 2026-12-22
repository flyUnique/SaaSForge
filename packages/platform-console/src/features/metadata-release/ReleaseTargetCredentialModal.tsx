import { Alert, Modal, Typography } from 'antd';
import { useState } from 'react';
import { replaceReleaseTargetCredential, type ReleaseTargetView } from '../../shared/api/metadataReleaseApi';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { CredentialSelect } from '../credentials/CredentialSelect';

type Props = {
  target: ReleaseTargetView;
  onClose: () => void;
  onUpdated: (updated: ReleaseTargetView) => void;
};

export function ReleaseTargetCredentialModal({ target, onClose, onUpdated }: Props) {
  const [credentialId, setCredentialId] = useState<string>();
  const [error, setError] = useState<string>();
  const editor = useEditorInteraction({ open: true, identity: target.targetId, onClose });

  function replace() {
    if (!credentialId) return;
    void editor.submit(async isCurrent => {
      if (!isCurrent()) return;
      setError(undefined);
      try {
        const updated = await replaceReleaseTargetCredential(target.targetId, target.versionNo, credentialId);
        if (!isCurrent()) return;
        editor.markClean();
        onUpdated(updated);
        onClose();
      } catch (caught) {
        if (isCurrent()) setError(caught instanceof Error ? caught.message : '目标 API Key 替换失败');
      }
    });
  }

  return <Modal title={`替换目标 API Key · ${target.targetCode}`} open
    maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}
    cancelButtonProps={{ disabled: editor.pending }} onCancel={() => void editor.close()}
    onOk={replace} okText="验证并替换" okButtonProps={{ disabled: !credentialId }} confirmLoading={editor.pending}>
    <Typography.Paragraph type="secondary">验证成功后，新发布会使用所选凭据，已有发布继续使用其原凭据查询收据和补传附件。</Typography.Paragraph>
    {(error || editor.error) && <Alert type="error" showIcon message={error ?? editor.error} />}
    <CredentialSelect label="新 App API Key" scope="app" kinds={['API_KEY']} disabled={editor.pending}
      value={credentialId} onChange={value => {
        setCredentialId(value);
        setError(undefined);
        if (value) editor.markDirty();
        else editor.markClean();
      }} />
  </Modal>;
}
