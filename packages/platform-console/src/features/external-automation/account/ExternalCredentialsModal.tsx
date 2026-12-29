import { Alert, Form, Modal, Typography } from 'antd';
import { useEffect } from 'react';
import type { ExternalCredentialSelection, ExternalSiteAccount } from '../../../entities/external-automation/types';
import { ExternalCredentialFields } from './ExternalCredentialFields';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
export function ExternalCredentialsModal({open,account,loading=false,canReadCredential=false,onCancel,onSubmit}:{open:boolean;account:ExternalSiteAccount|null;loading?:boolean;canReadCredential?:boolean;onCancel:()=>void;onSubmit:(credential:ExternalCredentialSelection)=>Promise<void>|void}){
 const [form]=Form.useForm<ExternalCredentialSelection>();const editor=useEditorInteraction({open,identity:account,busy:loading,onClose:onCancel});
 useEffect(()=>{form.resetFields();},[open,account,form]);
 return <Modal open={open} title={account?`更换凭据绑定 · ${account.accountAlias}`:'更换凭据绑定'} onCancel={()=>void editor.close()} onOk={()=>form.submit()} okText="保存绑定" cancelText="取消" confirmLoading={editor.pending} keyboard={!editor.pending} closable={!editor.pending} maskClosable={!editor.pending} cancelButtonProps={{disabled:editor.pending}} destroyOnHidden>
 <Alert type="warning" showIcon message="更换绑定后，旧身份验证立即失效，需要重新验证账号。"/>{editor.error&&<Alert type="error" message={editor.error}/>}
 {canReadCredential&&<Typography.Paragraph><a href="/platform/credentials?tab=tenant" target="_blank" rel="noreferrer">维护租户凭据及 OAuth 授权</a></Typography.Paragraph>}
 <Form form={form} layout="vertical" disabled={editor.pending} onValuesChange={editor.markDirty} onFinish={v=>editor.submit(async()=>{await onSubmit(v);},form)} scrollToFirstError={{focus:true}}>
 <ExternalCredentialFields mode={account?.authMode} />
 </Form></Modal>;
}
