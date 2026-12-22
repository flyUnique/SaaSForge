import { Alert, Form, Modal, Typography } from 'antd';
import { useEffect } from 'react';
import type { ExternalCredentialSelection, ExternalSiteAccount } from '../../../entities/external-automation/types';
import type { CredentialKind } from '../../../entities/credential/types';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { CredentialSelect } from '../../credentials/CredentialSelect';
import { CredentialConnectionSelect } from '../../credentials/CredentialConnectionSelect';
export function ExternalCredentialsModal({open,account,loading=false,canReadCredential=false,onCancel,onSubmit}:{open:boolean;account:ExternalSiteAccount|null;loading?:boolean;canReadCredential?:boolean;onCancel:()=>void;onSubmit:(credential:ExternalCredentialSelection)=>Promise<void>|void}){
 const [form]=Form.useForm<ExternalCredentialSelection>();const editor=useEditorInteraction({open,identity:account,busy:loading,onClose:onCancel});const credentialId=Form.useWatch('credentialId',form);
 useEffect(()=>{form.resetFields();},[open,account,form]);
 const kinds:CredentialKind[]=account?.authMode==='CERTIFICATE'?['CLIENT_CERTIFICATE']:account?.authMode==='OAUTH'?['BEARER_TOKEN','OAUTH2_CLIENT']:['USERNAME_PASSWORD'];
 return <Modal open={open} title={account?`更换凭据绑定 · ${account.accountAlias}`:'更换凭据绑定'} onCancel={()=>void editor.close()} onOk={()=>form.submit()} okText="保存绑定" cancelText="取消" confirmLoading={editor.pending} keyboard={!editor.pending} closable={!editor.pending} maskClosable={!editor.pending} cancelButtonProps={{disabled:editor.pending}} destroyOnHidden>
 <Alert type="warning" showIcon message="更换绑定后，旧身份验证立即失效，需要重新验证账号。"/>{editor.error&&<Alert type="error" message={editor.error}/>}
 {canReadCredential&&<Typography.Paragraph><a href="/platform/credentials?tab=tenant" target="_blank" rel="noreferrer">维护租户凭据及 OAuth 授权</a></Typography.Paragraph>}
 <Form form={form} layout="vertical" disabled={editor.pending} onValuesChange={editor.markDirty} onFinish={v=>editor.submit(async()=>{await onSubmit(v);},form)} scrollToFirstError={{focus:true}}>
 <Form.Item name="credentialId" label="通用凭据" rules={[{required:true}]}><CredentialSelect kinds={kinds} onChange={()=>form.setFieldValue('oauthConnectionId',undefined)}/></Form.Item>
 {account?.authMode==='OAUTH'&&<Form.Item name="oauthConnectionId" label="OAuth 连接（授权码模式需选择）"><CredentialConnectionSelect credentialId={credentialId}/></Form.Item>}
 </Form></Modal>;
}
