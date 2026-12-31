import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { Alert, Form, Input, Modal, Select } from 'antd';
import { useEffect } from 'react';
import type { Credential, CredentialCloudVendor, CredentialKind, CredentialMaterial, CredentialPayload, CredentialRecordScope, CredentialSigningAlgorithm } from '../../entities/credential/types';
import { credentialCloudVendors, credentialKindsFor, credentialSigningAlgorithms } from '../../entities/credential/types';
import { credentialExpiryNanos } from '../../entities/credential/expiry';
import { ApiError } from '../../shared/api/httpClient';
import { createCredential, rotateCredential } from '../../shared/api/credentialApi';
import { ConfirmationError } from '../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';

type Values = {code:string;name:string;kind:CredentialKind;username?:string;password?:string;token?:string;key?:string;keyBase64?:string;authentication?:'NONE'|'CLIENT_SECRET_BASIC'|'CLIENT_SECRET_POST'|'PRIVATE_KEY_JWT';clientSecret?:string;algorithm?:CredentialSigningAlgorithm;format?:'PEM'|'PKCS12';certificate?:string;privateKey?:string;accessKeyId?:string;secretAccessKey?:string;sessionToken?:string;expiresAt?:string;cloudVendor?:CredentialCloudVendor;stsToken?:string;stsExpiresAt?:string;rocketAccessKey?:string;rocketSecretKey?:string};
export const credentialKindLabels:Record<CredentialKind,string>={USERNAME_PASSWORD:'用户名与密码',BEARER_TOKEN:'Bearer Token',API_KEY:'API Key',OAUTH2_CLIENT:'OAuth2 客户端',CLIENT_CERTIFICATE:'客户端证书',SIGNING_KEY:'签名密钥',AES_256_GCM_KEY:'AES-256-GCM 密钥',AWS_ACCESS_KEY:'AWS Access Key',CLOUD_ACCESS_KEY:'云服务 Access Key',ROCKETMQ_ACL:'RocketMQ ACL'};
function material(v:Values):CredentialMaterial {
 switch(v.kind){
 case 'USERNAME_PASSWORD':return {kind:v.kind,username:v.username ?? '',password:v.password ?? ''};
 case 'BEARER_TOKEN':return {kind:v.kind,token:v.token ?? '',expiresAt:v.expiresAt||undefined};
 case 'API_KEY':return {kind:v.kind,key:v.key ?? ''};
 case 'OAUTH2_CLIENT':return {kind:v.kind,authentication:v.authentication ?? 'CLIENT_SECRET_BASIC',clientSecret:v.authentication==='NONE'||v.authentication==='PRIVATE_KEY_JWT'?undefined:v.clientSecret,privateKey:v.authentication==='PRIVATE_KEY_JWT'?{kind:'SIGNING_KEY',algorithm:v.algorithm==='EC_PKCS8'?'EC_PKCS8':'RSA_PKCS8',key:v.privateKey ?? ''}:undefined};
 case 'CLIENT_CERTIFICATE':return {kind:v.kind,format:v.format ?? 'PEM',certificate:v.certificate ?? '',privateKey:v.format==='PKCS12'?undefined:v.privateKey,password:v.password};
 case 'SIGNING_KEY':return {kind:v.kind,algorithm:v.algorithm ?? 'HMAC_SHA256',key:v.key ?? ''};
 case 'AES_256_GCM_KEY':return {kind:v.kind,keyBase64:v.keyBase64 ?? ''};
 case 'AWS_ACCESS_KEY':return {kind:v.kind,accessKeyId:v.accessKeyId ?? '',secretAccessKey:v.secretAccessKey ?? '',sessionToken:v.sessionToken||undefined,expiresAt:v.expiresAt||undefined};
 case 'CLOUD_ACCESS_KEY': {
  if (!v.cloudVendor) throw new Error('CREDENTIAL_CLOUD_VENDOR_REQUIRED');
  const fields = {kind:v.kind,vendor:v.cloudVendor,accessKeyId:v.accessKeyId ?? '',secretAccessKey:v.secretAccessKey ?? ''};
  return v.stsToken && v.stsExpiresAt ? {...fields,sessionToken:v.stsToken,expiresAt:v.stsExpiresAt} : fields;
 }
 case 'ROCKETMQ_ACL':return {kind:v.kind,accessKey:v.rocketAccessKey ?? '',secretKey:v.rocketSecretKey ?? ''};
 }
}
export function CredentialEditor({open,credential,onClose,onSaved,onSubmit,identity,scope='tenant'}:{open:boolean;credential?:Credential;onClose:()=>void;onSaved:()=>void|Promise<void>;onSubmit?:(payload:CredentialPayload)=>Promise<unknown>;identity?:unknown;scope?:CredentialRecordScope}){
 useOverlayFocusRestore(open);
 const [form]=Form.useForm<Values>();
 const editor=useEditorInteraction({open,identity:identity ?? credential?.id,onClose});
 const navigation = useDraftNavigationGuard(open && editor.dirty, undefined, { pending: open && editor.pending });
 const kind=Form.useWatch('kind',form) ?? credential?.kind ?? 'USERNAME_PASSWORD';
 const auth=Form.useWatch('authentication',form);const format=Form.useWatch('format',form);
 useEffect(()=>{form.resetFields();if(open)form.setFieldsValue({code:credential?.code??'',name:credential?.name??'',kind:credential?.kind??'USERNAME_PASSWORD',cloudVendor:credential?.cloudVendor,authentication:'CLIENT_SECRET_BASIC',algorithm:'HMAC_SHA256',format:'PEM'});},[open,credential,identity,form]);
 const secret=(name:keyof Values,label:string,required=true,multiline=false)=><Form.Item key={name} name={name} label={label} rules={required?[{required:true,message:`请输入${label}`}]:undefined}>{multiline?<Input.TextArea aria-label={label} autoComplete="off" autoSize={{minRows:3,maxRows:6}}/>:<Input.Password aria-label={label} autoComplete="new-password"/>}</Form.Item>;
 return <>
 {open && navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
 <Modal open={open} title={credential?'整体替换材料':'创建凭据'} width={620} destroyOnHidden onCancel={()=>void editor.close()} onOk={()=>form.submit()} okText="保存" cancelText="取消" confirmLoading={editor.pending} keyboard={!editor.pending} closable={!editor.pending} maskClosable={!editor.pending} cancelButtonProps={{disabled:editor.pending}}>
 <Alert type="info" showIcon message={scope === 'tenant' ? '材料保存后不回显。替换会生成新版本，引用此凭据的外部账号需要重新验证。' : '材料保存后不回显。若有资源固定使用当前版本，请先处理该资源的引用。'}/>
 {!editor.pending && editor.error && <ConfirmationError message={editor.error} />}
 <Form form={form} preserve={false} layout="vertical" disabled={editor.pending} scrollToFirstError={false}
   onFinishFailed={({ errorFields, outOfDate }) => {
     // Type-specific inputs mount after the common deadline, but appear above it.
     const first = errorFields.find(field => field.name[0] !== 'expiresAt') ?? errorFields[0];
     if (!outOfDate && first) form.scrollToField(first.name, { focus: true, block: 'center' });
   }} onValuesChange={editor.markDirty} onFinish={v=>editor.submit(async current=>{
     const payload = { code: v.code, name: v.name, material: material(v), expiresAt: v.expiresAt || undefined };
     try {
       if (onSubmit) await onSubmit(payload);
       else if (credential) await rotateCredential(credential.id, payload.material, credential.versionNo, payload.expiresAt, scope);
       else await createCredential(payload, scope);
     } catch (error) {
       if (!current()) return;
       if (!(error instanceof ApiError) || error.code !== 'CREDENTIAL_MATERIAL_PINNED') throw error;
       editor.setError('当前材料版本仍被资源固定引用，输入已保留。请先为引用资源更换凭据，再替换材料。');
       return;
     }
     if (!current()) return;
     form.resetFields();
     editor.markClean();
     onClose();
     await onSaved();
   },form)}>
 <Form.Item name="code" label="凭据编码" rules={[{required:true},{pattern:/^[a-z0-9][a-z0-9._-]{0,127}$/,message:'使用小写字母、数字、点、下划线或短横线'}]}><Input aria-label="凭据编码" disabled={!!credential}/></Form.Item>
 <Form.Item name="name" label="名称" rules={[{required:true}]}><Input aria-label="名称" maxLength={128} disabled={!!credential}/></Form.Item>
 <Form.Item name="kind" label="材料类型" rules={[{required:true}]}><Select aria-label="材料类型" disabled={!!credential} options={credentialKindsFor(scope).map(value=>({value,label:credentialKindLabels[value]}))} onChange={()=>{const values=form.getFieldsValue(['code','name','kind']);form.resetFields();form.setFieldsValue({...values,authentication:'CLIENT_SECRET_BASIC',algorithm:'HMAC_SHA256',format:'PEM'});}}/></Form.Item>
 {kind==='USERNAME_PASSWORD'&&<><Form.Item name="username" label="用户名" rules={[{required:true}]}><Input aria-label="用户名" autoComplete="off"/></Form.Item>{secret('password','密码')}</>}
 {kind==='BEARER_TOKEN'&&secret('token','Token')}
 {kind==='API_KEY'&&secret('key','API Key')}
 {kind==='OAUTH2_CLIENT'&&<><Form.Item name="authentication" label="客户端认证" rules={[{required:true}]}><Select aria-label="客户端认证" onChange={value=>{if(value==='PRIVATE_KEY_JWT')form.setFieldValue('algorithm','RSA_PKCS8');}} options={['CLIENT_SECRET_BASIC','CLIENT_SECRET_POST','PRIVATE_KEY_JWT','NONE'].map(value=>({value,label:value}))}/></Form.Item>{auth==='PRIVATE_KEY_JWT'?<><Form.Item name="algorithm" label="私钥算法"><Select options={['RSA_PKCS8','EC_PKCS8'].map(value=>({value,label:value}))}/></Form.Item>{secret('privateKey','客户端私钥',true,true)}</>:auth!=='NONE'&&secret('clientSecret','Client Secret')}</>}
 {kind==='CLIENT_CERTIFICATE'&&<><Form.Item name="format" label="证书格式"><Select options={['PEM','PKCS12'].map(value=>({value,label:value}))}/></Form.Item>{secret('certificate',format==='PKCS12'?'PKCS12（Base64）':'证书 PEM',true,true)}{format!=='PKCS12'&&secret('privateKey','证书私钥 PEM',true,true)}{secret('password','证书密码',false)}</>}
 {kind==='SIGNING_KEY'&&<><Form.Item name="algorithm" label="签名算法"><Select options={credentialSigningAlgorithms.map(value=>({value,label:value}))}/></Form.Item>{secret('key','签名密钥',true,true)}</>}
 {kind==='AES_256_GCM_KEY'&&<Form.Item name="keyBase64" label="AES 密钥（Base64）" rules={[
  {required:true,message:'请输入 AES 密钥'},
  {pattern:/^[A-Za-z0-9+/]{43}=$/,message:'请输入编码前为 32 字节的 Base64 密钥'}
 ]}><Input.Password aria-label="AES 密钥（Base64）" autoComplete="new-password"/></Form.Item>}
 {kind==='AWS_ACCESS_KEY'&&<>{secret('accessKeyId','Access Key ID')}{secret('secretAccessKey','Secret Access Key')}{secret('sessionToken','Session Token',false)}</>}
 {kind==='CLOUD_ACCESS_KEY'&&<>
  <Form.Item name="cloudVendor" label="云厂商" rules={[{required:true}]}><Select aria-label="云厂商" disabled={!!credential}
    options={credentialCloudVendors.map(value=>({value,label:value}))}
    onChange={()=>form.resetFields(['accessKeyId','secretAccessKey','stsToken','stsExpiresAt'])}/></Form.Item>
  {secret('accessKeyId','Access Key ID')}{secret('secretAccessKey','Secret Access Key')}
  <Form.Item name="stsToken" label="STS Session Token" dependencies={['stsExpiresAt']} rules={[
    {validator:(_,value)=>value||!form.getFieldValue('stsExpiresAt')?Promise.resolve():Promise.reject(new Error('请输入 STS Session Token'))}
  ]}><Input.Password aria-label="STS Session Token" autoComplete="new-password"/></Form.Item>
  <Form.Item name="stsExpiresAt" label="STS 到期时间" dependencies={['stsToken']} rules={[
    {validator:async (_,value)=>{
      if (!value && form.getFieldValue('stsToken')) throw new Error('请输入 STS 到期时间');
      if (value) credentialExpiryNanos(value);
    }}
  ]}><Input aria-label="STS 到期时间" placeholder="2027-01-01T00:00:00Z"/></Form.Item>
 </>}
 {kind==='ROCKETMQ_ACL'&&<>{secret('rocketAccessKey','Access Key')}{secret('rocketSecretKey','Secret Key')}</>}
 <Form.Item name="expiresAt" label="材料到期时间（可选）" rules={[{validator:async (_,value)=>{if(value) credentialExpiryNanos(value);}}]}><Input aria-label="材料到期时间" placeholder="2027-01-01T00:00:00Z"/></Form.Item>
 </Form></Modal></>;
}
