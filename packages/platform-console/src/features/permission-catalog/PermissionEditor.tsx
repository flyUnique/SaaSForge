import { Checkbox, Form, Input, Modal, Typography } from 'antd';

import { updatePermission, type IamPermission } from '../../shared/api/iamApi';
import { ConfirmationError } from '../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';

export type PermissionEditTarget = {
  permission: IamPermission;
  trigger: HTMLElement;
  returnFocusTo: () => HTMLElement | null | undefined;
};

export function PermissionEditor({ permission, trigger, returnFocusTo, onSaved, onClose }: PermissionEditTarget & {
  onSaved: (saved: IamPermission) => void; onClose: () => void;
}) {
  useOverlayFocusRestore(true, trigger, returnFocusTo);
  const [form] = Form.useForm<Pick<IamPermission, 'permissionName' | 'description' | 'apiKeyEnabled'>>();
  const editor = useEditorInteraction({ open: true, identity: permission.permissionId, onClose });
  const { hasRouter } = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const api = permission.permissionType === 'API';

  function save() {
    return editor.submit(async isCurrent => {
      const values = await form.validateFields();
      if (!isCurrent()) return;
      const result = await updatePermission(permission.permissionId, {
        permissionName: values.permissionName.trim(), description: values.description,
        apiKeyEnabled: api && Boolean(values.apiKeyEnabled)
      });
      if (!isCurrent()) return;
      if (result.permissionId !== permission.permissionId || result.permissionType !== permission.permissionType) {
        editor.setError('返回的权限点与当前记录不一致，请刷新目录后核对。');
        return;
      }
      onSaved(result);
    }, form);
  }

  return <Modal open title="编辑权限点" maskClosable={!editor.pending} keyboard={!editor.pending}
    closable={!editor.pending} cancelButtonProps={{ disabled: editor.pending }} confirmLoading={editor.pending}
    okText="保存" cancelText="取消" onCancel={() => void editor.close()} onOk={() => void save()}>
    {hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <Typography.Paragraph type="secondary">{permission.permissionType} · {permission.permissionCode}</Typography.Paragraph>
    <Form form={form} layout="vertical" disabled={editor.pending} preserve={false}
      initialValues={{ ...permission, apiKeyEnabled: api && Boolean(permission.apiKeyEnabled) }}
      scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty}>
      <Form.Item label="权限名称" name="permissionName" rules={[{ required: true, whitespace: true, message: '请输入权限名称' }]}>
        <Input />
      </Form.Item>
      <Form.Item label="描述" name="description">
        <Input.TextArea rows={3} />
      </Form.Item>
      <Form.Item name="apiKeyEnabled" valuePropName="checked">
        <Checkbox disabled={!api || editor.pending}>允许 API Key 授权（仅服务端动作）</Checkbox>
      </Form.Item>
    </Form>
    {!editor.pending && editor.error && <ConfirmationError message={editor.error} />}
  </Modal>;
}
