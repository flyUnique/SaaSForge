import { Button, Form, Input, Select, Space } from 'antd';

import {
  createManagedTenant, updateManagedTenant,
  type IamManagedTenant, type IamManagedTenantStatus, type IamManagedTenantType
} from '../../shared/api/iamApi';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { ConfirmationError } from '../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { activeAppIds, tenantErrorMessage, tenantStatuses, tenantTypes } from './tenantPresentation';

type Values = Pick<IamManagedTenant, 'tenantName' | 'tenantCode' | 'tenantType' | 'status'>;
const types: IamManagedTenantType[] = ['PLATFORM', 'ORGANIZATION'];
const statuses: IamManagedTenantStatus[] = ['ACTIVE', 'DISABLED', 'SUSPENDED'];

export function TenantEditor({ tenant, current, onSaved, onClose, returnFocusTo }: {
  tenant?: IamManagedTenant; current: boolean;
  onSaved: (row: IamManagedTenant) => void; onClose: () => void; returnFocusTo: DrawerFocusReturnTarget;
}) {
  const [form] = Form.useForm<Values>();
  const editor = useEditorInteraction({ open: true, identity: tenant?.tenantId, onClose });
  const { hasRouter } = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const editableTypes = tenant?.tenantType === 'ADMIN' ? [tenant.tenantType] : types;
  const title = tenant ? '编辑租户' : '新建租户';
  const save = () => editor.submit(async isCurrent => {
    const values = await form.validateFields();
    if (!isCurrent()) return;
    const tenantName = values.tenantName.trim();
    try {
      let saved: IamManagedTenant;
      if (tenant) {
        saved = await updateManagedTenant(tenant.tenantId, {
          tenantName, status: current || tenant.builtin ? tenant.status : values.status, appIds: activeAppIds(tenant),
          tenantType: tenant.builtin ? tenant.tenantType : values.tenantType
        });
        if (saved.tenantId !== tenant.tenantId) throw new Error('租户信息不匹配');
      } else {
        if (values.tenantType === 'ADMIN') throw new Error('租户类型无效');
        saved = await createManagedTenant({
          tenantCode: values.tenantCode.trim(), tenantName, tenantType: values.tenantType, status: values.status, appIds: []
        });
      }
      if (isCurrent()) onSaved(saved);
    } catch (error) {
      if (isCurrent()) editor.setError(tenantErrorMessage(error, '保存失败，已保留输入，请重试。'));
    }
  }, form);

  return <DetailDrawer title={title} open width={480} returnFocusTo={returnFocusTo}
    closable={!editor.pending} onClose={() => void editor.close()}
    footer={<Space wrap>
      <Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button>
      <Button type="primary" loading={editor.pending} onClick={() => void save()}>{tenant ? '保存' : '创建'}</Button>
    </Space>}>
    {hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <Form<Values> form={form} layout="vertical" disabled={editor.pending} preserve={false}
      initialValues={tenant ?? { status: 'ACTIVE' }} onValuesChange={editor.markDirty}
      scrollToFirstError={{ focus: true }} onFinish={() => void save()}>
      <Form.Item label="租户编码" name="tenantCode" rules={[{ required: !tenant, whitespace: true, message: '请输入租户编码' }]}>
        <Input disabled={Boolean(tenant) || editor.pending} />
      </Form.Item>
      <Form.Item label="租户名称" name="tenantName" rules={[{ required: true, whitespace: true, message: '请输入租户名称' }]}>
        <Input />
      </Form.Item>
      <Form.Item label="类型" name="tenantType" rules={[{ required: true, message: '请选择类型' }]}>
        <Select disabled={tenant?.builtin || editor.pending}
          options={editableTypes.map(value => ({ value, label: tenantTypes[value] }))} />
      </Form.Item>
      <Form.Item label="状态" name="status" rules={[{ required: true, message: '请选择状态' }]}
        extra={tenant?.builtin ? '内置管理租户的类型和状态不可修改。' : current ? '当前登录租户须保持启用。' : undefined}>
        <Select disabled={tenant?.builtin || current || editor.pending}
          options={statuses.map(value => ({ value, label: tenantStatuses[value] }))} />
      </Form.Item>
    </Form>
    {!editor.pending && editor.error && <ConfirmationError message={editor.error} />}
  </DetailDrawer>;
}
