import { CredentialSelect } from '../../credentials/CredentialSelect';
import { CredentialConnectionSelect } from '../../credentials/CredentialConnectionSelect';
import { externalAuthModeLabels } from './externalAccountOptions';
import type { CredentialKind } from '../../../entities/credential/types';
import type { ExternalAuthMode } from '../../../entities/external-automation/types';
import { optionalInternalIdRule } from '../../../shared/utils/internalId';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { Alert, Col, Form, Input, Modal, Row, Select } from 'antd';
import { useEffect, useRef } from 'react';

import type {
  ExternalSiteAccount,
  ExternalSiteAccountPayload
} from '../../../entities/external-automation/types';
import {
  JsonObjectEditor,
  type JsonObjectEditorHandle
} from '../../../shared/ui/JsonEditor/JsonObjectEditor';

type ExternalSiteAccountFormModalProps = {
  open: boolean;
  account: ExternalSiteAccount | null;
  loading?: boolean;
  onCancel: () => void;
  onSubmit: (payload: ExternalSiteAccountPayload) => Promise<void> | void;
};

type ExternalSiteAccountFormValues = {
  ownerType?: string;
  ownerId?: string;
  siteCode?: string;
  accountAlias: string;
  loginId?: string;
  credentialId?:string;
  oauthConnectionId?:string;
  authMode?:ExternalAuthMode;
};

const EMPTY_SITE_PROFILE: Record<string, unknown> = {};

export function ExternalSiteAccountFormModal({
  open,
  account,
  loading = false,
  onCancel,
  onSubmit
}: ExternalSiteAccountFormModalProps) {
  const [form] = Form.useForm<ExternalSiteAccountFormValues>();
  const editor = useEditorInteraction({ open, identity: account, busy: loading, onClose: onCancel });
  const jsonEditorRef = useRef<JsonObjectEditorHandle>(null);
  const editing = Boolean(account);
  const authMode=Form.useWatch('authMode',form)??'PASSWORD';
  const credentialId=Form.useWatch('credentialId',form);
  const kinds:CredentialKind[]=authMode==='CERTIFICATE'?['CLIENT_CERTIFICATE']:authMode==='OAUTH'?['BEARER_TOKEN','OAUTH2_CLIENT']:['USERNAME_PASSWORD'];

  useEffect(() => {
    if (!open) {
      return;
    }
    form.setFieldsValue({
      ownerType: account?.ownerType ?? '',
      ownerId: account?.ownerId ?? '',
      siteCode: account?.siteCode ?? '',
      accountAlias: account?.accountAlias ?? '',
      loginId: '',
      credentialId:undefined,oauthConnectionId:undefined,authMode:'PASSWORD'
    });
  }, [account, form, open]);

  async function handleFinish(values: ExternalSiteAccountFormValues) {
    let siteProfile: Record<string, unknown>;
    try {
      siteProfile = jsonEditorRef.current?.validate() ?? {};
    } catch {
      return;
    }
    const accountAlias = values.accountAlias.trim();
    if (editing) {
      await onSubmit({
        accountAlias,
        siteProfile
      });
      return;
    }

    const loginId = requiredText(values.loginId);
    await onSubmit({
      ownerType: requiredText(values.ownerType),
      ownerId: requiredText(values.ownerId),
      siteCode: requiredText(values.siteCode),
      accountAlias,
      loginId,
      authMode:values.authMode ?? 'PASSWORD',
      credentialId:requiredText(values.credentialId),
      oauthConnectionId:values.oauthConnectionId,
      siteProfile
    });
  }

  return (
    <Modal
      title={editing ? `编辑外部账号 · ${account?.accountAlias}` : '新增外部账号'}
      open={open}
      width={760}
      confirmLoading={editor.pending}
      keyboard={!editor.pending}
      closable={!editor.pending}
      maskClosable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}
      okText="保存账号"
      cancelText="取消"
      onCancel={() => void editor.close()}
      onOk={() => form.submit()}
      destroyOnHidden
    >
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form disabled={editor.pending} scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty} form={form} layout="vertical" onFinish={(values) => editor.submit(() => handleFinish(values), form)}>
        <Row gutter={16}>
          {!editing && (
            <Col span={8}>
              <Form.Item name="ownerType" label="归属主体类型" rules={[{ required: true, whitespace: true }]}>
                <Input />
              </Form.Item>
            </Col>
          )}
          {!editing && (
            <Col span={8}>
              <Form.Item name="ownerId" label="归属主体 ID" rules={[{ required: true, whitespace: true }, optionalInternalIdRule('主体 ID')]}>
                <Input />
              </Form.Item>
            </Col>
          )}
          {!editing && (
            <Col span={8}>
              <Form.Item name="siteCode" label="站点" rules={[{ required: true }]}>
                <Input />
              </Form.Item>
            </Col>
          )}
          <Col span={8}>
            <Form.Item name="accountAlias" label="账号别名" rules={[{ required: true }]}>
              <Input />
            </Form.Item>
          </Col>
          {!editing && (
            <>
              <Col span={8}>
                <Form.Item name="loginId" label="登录 ID" rules={[{ required: true }]}>
                  <Input autoComplete="off" />
                </Form.Item>
              </Col>
              <Col span={12}><Form.Item name="authMode" label="认证方式" rules={[{required:true}]}><Select options={Object.entries(externalAuthModeLabels).map(([value,label])=>({value,label}))} onChange={()=>form.setFieldsValue({credentialId:undefined,oauthConnectionId:undefined})}/></Form.Item></Col>
              <Col span={24}><Form.Item name="credentialId" label="通用凭据" rules={[{required:true}]}><CredentialSelect kinds={kinds}/></Form.Item></Col>
              {authMode==='OAUTH'&&<Col span={24}><Form.Item name="oauthConnectionId" label="OAuth 连接（授权码模式需选择）"><CredentialConnectionSelect credentialId={credentialId}/></Form.Item></Col>}
            </>
          )}
          <Col span={24}>
            <Form.Item label="站点配置参数" style={{ marginBottom: 0 }}>
              <JsonObjectEditor
                onEdit={editor.markDirty}
                ref={jsonEditorRef}
                value={account?.siteProfile ?? EMPTY_SITE_PROFILE}
                addButtonLabel="新增参数"
                emptyText="暂无配置参数"
              />
            </Form.Item>
          </Col>
        </Row>
      </Form>
    </Modal>
  );
}

function normalize(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}

function requiredText(value?: string) {
  const normalized = normalize(value);
  if (!normalized) {
    throw new Error('required');
  }
  return normalized;
}
