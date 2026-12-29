import { isCredentialActive } from '../../entities/credential/expiry';
import { CopyableText } from '../../shared/design/CopyableText';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { formatDateTime } from '../../shared/utils/dateTime';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { OAuthCertificateBindings } from './OAuthCertificateBindings';
import { Alert, Button, Col, Collapse, ConfigProvider, Descriptions, Divider, Form, Input, InputNumber, Row, Select, Space, Switch, Tag, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { Credential, CredentialConnection, OAuthConfiguration, OAuthRegistration } from '../../entities/credential/types';
import { createCredentialConnection, credentialAuthorizationStatus, getOAuthRegistration, listCredentialConnections, revokeCredentialConnection, saveOAuthRegistration, startCredentialAuthorization } from '../../shared/api/credentialApi';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { usePermission } from '../permissions/usePermission';
import {
  audienceRule, clientAuthenticationRule, endpointRule, expiryRule, oauthTextRule, oauthWords as words,
  permittedValuesRule, primaryAudienceRule, scopeRule, tlsBindingRule
} from './oauthFormRules';

type Values={issuer:string;clientId:string;grantType:OAuthConfiguration['grantType'];clientAuthentication:OAuthConfiguration['clientAuthentication'];token:string;authorization?:string;revocation?:string;scopes:string;audiences:string;fixedTtlSeconds?:string;timeoutSeconds:number;maximumResponseBytes:number;tlsBindingId?:string;allowPrivateNetwork:boolean;certificateBoundAccessTokens:boolean;responseMode:'QUERY'|'FORM_POST';supportsIssuerParameter:boolean;audienceParameter:'NONE'|'AUDIENCE'|'RESOURCE';assertionKeyId?:string;accessType?:string;prompt?:string};

const connectionStatuses: Record<CredentialConnection['status'], string> = {
  PENDING_AUTHORIZATION: '待授权', READY: '可用', REAUTH_REQUIRED: '需要重新授权', REVOKED: '已撤销'
};
const attemptStatuses: Record<string, string> = { SUCCEEDED: '已授权', FAILED: '授权失败', EXPIRED: '已过期' };
const denseFormTheme = { components: { Form: { itemMarginBottom: 12 } } };
export type OAuthEditorState = { dirty: boolean; pending: boolean };
export function OAuthCredentialPanel({ credential, onChanged, onEditorChange }: {
  credential: Credential;
  onChanged: () => void | Promise<void>;
  onEditorChange?: (state: OAuthEditorState) => void;
}) {
 const statusButton=useRef<HTMLButtonElement>(null);
 const saveButton = useRef<HTMLButtonElement>(null);
 const restoreFocus = useRef<'status' | 'save'>();
 const [revocation, setRevocation] = useState<string>();
 const [previousAttempt, setPreviousAttempt] = useState<{status:string; endedAt:string}>();
 const [connectionOpen,setConnectionOpen]=useState(false);
 const [advancedOpen,setAdvancedOpen]=useState(false);
 const [form]=Form.useForm<Values>();const [connectionForm]=Form.useForm<{code:string;scopes:string;audiences:string;primaryAudience?:string}>();
 const [registration,setRegistration]=useState<OAuthRegistration|null>();const [connections,setConnections]=useState<CredentialConnection[]>([]);const [error,setError]=useState<string>();const [loading,setLoading]=useState(false);const [attempt,setAttempt]=useState<{id:string;connectionId:string;status:string;url?:string;versionNo:string;registrationId:string}>();
 const active = credential.status === 'ACTIVE';
 const canWrite = usePermission(['credential:record:write']) && active;
 const canAuthorize = usePermission(['credential:oauth:authorize']);
 const canStart = canAuthorize && isCredentialActive(credential) && registration?.configuration.grantType === 'AUTHORIZATION_CODE';
 const canPrivate = usePermission(['credential:oauth:private-network']);
 const epoch=useRef(0);const invalidate=useCallback(()=>{epoch.current++;},[]);const lock=useSubmissionLock();const editor=useEditorInteraction({open:true,identity:credential.id,onClose:()=>undefined});
 const [connectionDirty, setConnectionDirty] = useState(false);
 const confirm = useConfirmAction();
 function resetConnectionDraft() {
   connectionForm.resetFields();
   setConnectionDirty(false);
   setConnectionOpen(false);
 }
 const dirty = editor.dirty || connectionDirty;
 const submitting = editor.pending || lock.pending;
 const pending = submitting || loading;
 const navigation = useDraftNavigationGuard(dirty, undefined, { pending: submitting });
 const statusRequests = useRequestEpoch();
 useEffect(() => { onEditorChange?.({ dirty, pending: submitting }); }, [dirty, submitting, onEditorChange]);
 const activeAttempt = registration && attempt?.registrationId === registration.id
   && attempt.versionNo === registration.versionNo ? attempt : undefined;
 const applyRegistration = useCallback((next: OAuthRegistration | null) => {
   statusRequests.invalidate('status');
   setRegistration(next);
 }, [statusRequests]);
 useEffect(() => {
   if (!attempt || activeAttempt) return;
   setPreviousAttempt({status:attempt.status,endedAt:new Date().toISOString()});
   setAttempt(undefined);
 }, [attempt, activeAttempt]);
 const grant=Form.useWatch('grantType',form);
 const authentication = Form.useWatch('clientAuthentication', form);
 const tokenId = Form.useWatch('tlsBindingId', form);
 const { markClean, setError: setEditorError } = editor;
 const load = useCallback(async () => {
   const token = ++epoch.current;
   setLoading(true);
   setError(undefined);
   setRevocation(undefined);
   try {
     const [next, rows] = await Promise.all([getOAuthRegistration(credential.id), listCredentialConnections(credential.id)]);
     if (token !== epoch.current) return;
     const config = next?.configuration;
     const values = config ? {
       ...config, token: config.endpoints.token, authorization: config.endpoints.authorization,
       revocation: config.endpoints.revocation, scopes: config.allowedScopes.join(' '), audiences: config.allowedAudiences.join(' '),
       ...config.tokenPolicy, ...config.authorizationPolicy, accessType: config.authorizationPolicy.parameters.access_type,
       prompt: config.authorizationPolicy.parameters.prompt
     } : {
       issuer: '', clientId: '', grantType: 'CLIENT_CREDENTIALS' as const, clientAuthentication: 'CLIENT_SECRET_BASIC' as const,
       scopes: '', audiences: '', timeoutSeconds: 10, maximumResponseBytes: 65536, allowPrivateNetwork: false,
       certificateBoundAccessTokens: false, responseMode: 'QUERY' as const, supportsIssuerParameter: false, audienceParameter: 'NONE' as const
     };
     if (form.isFieldsTouched()) form.resetFields();
     form.setFieldsValue(values);
     applyRegistration(next);
     setConnections(rows);
     setEditorError(undefined);
     markClean();
   } catch {
     if (token === epoch.current) setError('OAuth 配置加载失败，请重试。');
   } finally {
     if (token === epoch.current) setLoading(false);
   }
 }, [credential.id, form, applyRegistration, markClean, setEditorError]);
 useEffect(()=>{void load();return invalidate;},[load,invalidate]);
 async function save(v: Values) {
   return editor.submit(async current => {
     const usesCode = v.grantType === 'AUTHORIZATION_CODE';
     if (!usesCode && connectionDirty && !await confirm({
       title: '切换到客户端凭据并放弃连接草稿？',
       content: '保存成功后将清空未提交的授权连接，已创建的连接仍可在列表中查看。',
       okText: '放弃草稿并保存', cancelText: '继续编辑', danger: true
     })) return;
     if (!current()) return;
     // Keep provider parameters the editor does not expose when saving an authorization code client.
     const parameters = { ...registration?.configuration.authorizationPolicy.parameters };
     if (v.accessType) parameters.access_type = v.accessType;
     else delete parameters.access_type;
     if (v.prompt) parameters.prompt = v.prompt;
     else delete parameters.prompt;
     const configuration: OAuthConfiguration = {
       issuer: v.issuer, clientId: v.clientId, grantType: v.grantType, clientAuthentication: v.clientAuthentication,
       endpoints: { token: v.token, authorization: usesCode ? v.authorization : undefined, revocation: v.revocation || undefined },
       allowedScopes: words(v.scopes), allowedAudiences: words(v.audiences),
       tokenPolicy: {
         fixedTtlSeconds: v.fixedTtlSeconds || undefined, timeoutSeconds: v.timeoutSeconds,
         maximumResponseBytes: v.maximumResponseBytes, tlsBindingId: v.tlsBindingId || undefined,
         allowPrivateNetwork: v.allowPrivateNetwork, certificateBoundAccessTokens: v.certificateBoundAccessTokens
       },
       authorizationPolicy: {
         responseMode: usesCode ? v.responseMode : 'QUERY', supportsIssuerParameter: usesCode && v.supportsIssuerParameter,
         audienceParameter: v.audienceParameter, assertionKeyId: v.clientAuthentication === 'PRIVATE_KEY_JWT' ? v.assertionKeyId : undefined,
         parameters: usesCode ? parameters : {}
       }
     };
     restoreFocus.current = 'save';
     const saved = await saveOAuthRegistration(credential.id, configuration, credential.versionNo, registration?.versionNo ?? '0');
     if (!current()) return;
     if (!usesCode && (connectionDirty || connectionOpen)) resetConnectionDraft();
     editor.markClean();
     applyRegistration(saved);
     if (saved.versionNo !== registration?.versionNo || saved.id !== registration?.id) setConnections([]);
     await onChanged();
     if (current()) await load();
   }, form);
 }
 async function action(operation:()=>Promise<unknown>){return lock.run(async()=>{const token=epoch.current;setError(undefined);setRevocation(undefined);try{await operation();if(token===epoch.current){const result=await listCredentialConnections(credential.id);if(token===epoch.current)setConnections(result);}}catch{if(token===epoch.current)setError('OAuth 操作失败，请刷新状态后重试。');}finally{if(token===epoch.current)restoreFocus.current='status';}});}
 async function authorize(c:CredentialConnection){if(!registration)return;return action(async()=>{const token=epoch.current;const result=await startCredentialAuthorization(c);if(token!==epoch.current)return;const uri=new URL(result.authorizationUrl);if(uri.protocol!=='https:')throw Error('invalid authorization URI');setAttempt({id:result.attemptId,connectionId:c.id,status:'等待授权',url:uri.href,versionNo:registration.versionNo,registrationId:registration.id});window.open(uri.href,'_blank','noopener,noreferrer');});}
 useEffect(() => {
   if (!pending && restoreFocus.current) {
     if (restoreFocus.current === 'save') focusDrawerResult(saveButton.current);
     else statusButton.current?.focus();
     restoreFocus.current = undefined;
   }
 }, [pending]);
 const attemptId = activeAttempt?.id;
 const refreshStatus = useCallback(async (manual: boolean) => {
   const current = statusRequests.begin('status');
   try {
     const result = attemptId ? await credentialAuthorizationStatus(attemptId) : undefined;
     if (!current()) return;
     if (result && result.attemptId !== attemptId) throw new Error('Unexpected authorization result');
     const complete = result && ['SUCCEEDED', 'FAILED', 'EXPIRED'].includes(result.status);
     const next = manual || complete ? await listCredentialConnections(credential.id) : undefined;
     if (!current()) return;
     if (next) setConnections(next);
     if (manual) setError(undefined);
     if (result) setAttempt(previous => previous?.id === result.attemptId ? { ...previous, url: complete ? undefined : previous.url, status: result.errorCode ?? result.status } : previous);
     return complete;
   } catch {
     if (current()) setError('授权状态读取失败，请重试。');
     return false;
   }
 }, [attemptId, credential.id, statusRequests]);
 useEffect(() => {
   if (!attemptId) return;
   let stopped = false;
   let timer: number;
   const poll = async () => {
     const complete = await refreshStatus(false);
     if (!stopped && !complete) timer = window.setTimeout(() => void poll(), 2000);
   };
   timer = window.setTimeout(() => void poll(), 2000);
   return () => { stopped = true; clearTimeout(timer); statusRequests.invalidate('status'); };
 }, [attemptId, refreshStatus, statusRequests]);
 const config = <ConfigProvider theme={denseFormTheme}>
   <Form name="credential-oauth-client" form={form} layout="vertical" onValuesChange={editor.markDirty}
     onFinish={save} disabled={!canWrite || pending || registration === undefined} scrollToFirstError={false}
     onTransitionEndCapture={({ propertyName, target, currentTarget }) => {
       // The drawer may not have room to reveal the invalid field until the panel has expanded.
       const focused = currentTarget.ownerDocument.activeElement;
       if (advancedOpen && propertyName === 'height' && target instanceof HTMLElement &&
           focused?.matches('[aria-invalid="true"]') && target.contains(focused)) {
         focused.scrollIntoView({ block: 'center', inline: 'nearest' });
       }
     }}
     onFinishFailed={({ errorFields, outOfDate }) => {
       const name = errorFields[0]?.name[0];
       if (outOfDate || typeof name !== 'string') return;
       if (['fixedTtlSeconds', 'timeoutSeconds', 'maximumResponseBytes', 'tlsBindingId', 'assertionKeyId', 'accessType', 'prompt'].includes(name)) {
         setAdvancedOpen(true);
       }
       requestAnimationFrame(() => form.scrollToField(name, { focus: true, block: 'center', scrollMode: 'always' }));
     }}>
     <Alert type="info" showIcon message="配置改变会使旧绑定与授权失效，需要重新绑定并授权。" />
     {editor.error && <Alert type="error" showIcon message={editor.error} />}
     <Divider orientation="left" plain>客户端</Divider>
     <Row gutter={12}>
       <Col xs={24} sm={12}><Form.Item name="issuer" label="Issuer" rules={[{ required: true }, endpointRule(512)]}><Input /></Form.Item></Col>
       <Col xs={24} sm={12}><Form.Item name="clientId" label="Client ID" rules={[{ required: true }, oauthTextRule()]}><Input /></Form.Item></Col>
       <Col xs={24} sm={12}><Form.Item name="grantType" label="授权方式" rules={[{ required: true }]}>
         <Select options={[{ value: 'CLIENT_CREDENTIALS', label: '客户端凭据' }, { value: 'AUTHORIZATION_CODE', label: '授权码' }]} />
       </Form.Item></Col>
       <Col xs={24} sm={12}><Form.Item name="clientAuthentication" label="客户端认证" dependencies={['grantType']} rules={[{ required: true }, clientAuthenticationRule]}>
         <Select options={[
           { value: 'CLIENT_SECRET_BASIC', label: 'HTTP Basic' },
           { value: 'CLIENT_SECRET_POST', label: '请求体密钥' },
           { value: 'PRIVATE_KEY_JWT', label: '私钥 JWT' },
           { value: 'NONE', label: '无客户端认证' }
         ]} />
       </Form.Item></Col>
     </Row>
     <Divider orientation="left" plain>端点与授权范围</Divider>
     {registration?.callbackUri && <Descriptions size="small" column={1} items={[
       { key: 'callback', label: '提供方回调地址', children: <CopyableText style={{ overflowWrap: 'anywhere' }} label="提供方回调地址" value={registration.callbackUri} /> }
     ]} />}
     <Form.Item name="token" label="Token 端点" rules={[{ required: true }, endpointRule()]}><Input /></Form.Item>
     {grant === 'AUTHORIZATION_CODE' && <Form.Item name="authorization" label="授权端点" rules={[{ required: true }, endpointRule()]}><Input /></Form.Item>}
     <Form.Item name="revocation" label="撤销端点（可选）" rules={[endpointRule()]}><Input /></Form.Item>
     <Row gutter={12}>
       <Col xs={24} sm={12}><Form.Item name="scopes" label="允许 Scope（空格分隔）" rules={[scopeRule]}><Input /></Form.Item></Col>
       <Col xs={24} sm={12}><Form.Item name="audiences" label="允许 Audience（空格分隔）" dependencies={['audienceParameter']} rules={[audienceRule]}><Input /></Form.Item></Col>
     </Row>
     <Collapse size="small" activeKey={advancedOpen ? ['advanced'] : []} onChange={keys => setAdvancedOpen(keys.includes('advanced'))}
       items={[{ key: 'advanced', label: 'Token、证书与回调设置', forceRender: true, children: <>
       <Row gutter={12}>
         <Col xs={24} sm={12}><Form.Item name="audienceParameter" label="Audience 传递方式">
           <Select options={[{ value: 'NONE', label: '不传递' }, { value: 'AUDIENCE', label: 'audience 参数' }, { value: 'RESOURCE', label: 'resource 参数' }]} />
         </Form.Item></Col>
         <Col xs={24} sm={12}><Form.Item name="timeoutSeconds" label="Token 请求超时（秒）" rules={[{ required: true, type: 'integer', min: 1, max: 30, message: '请输入 1 至 30 的整数' }]}><InputNumber inputMode="numeric" aria-valuemin={1} aria-valuemax={30} style={{ width: '100%' }} /></Form.Item></Col>
         <Col xs={24} sm={12}><Form.Item name="maximumResponseBytes" label="响应上限（字节）" rules={[{ required: true, type: 'integer', min: 1, max: 262144, message: '请输入 1 至 262144 的整数' }]}><InputNumber inputMode="numeric" aria-valuemin={1} aria-valuemax={262144} style={{ width: '100%' }} /></Form.Item></Col>
         <Col xs={24} sm={12}><Form.Item name="fixedTtlSeconds" label="无 expires_in 时的期限（秒）" rules={[expiryRule]}><Input /></Form.Item></Col>
       </Row>
       {registration && canWrite && <OAuthCertificateBindings registration={registration} pending={pending}
         run={lock.run} tokenId={tokenId} onTokenId={id => {
           form.setFieldValue('tlsBindingId', id);
           editor.markDirty();
         }} />}
       <Form.Item name="tlsBindingId" label="Token TLS 绑定 ID（可选）" dependencies={['certificateBoundAccessTokens']} rules={[tlsBindingRule]} extra="只接受本客户端已授权、目标完全一致的证书用途绑定。"><Input /></Form.Item>
       <Row gutter={12}>
         <Col xs={24} sm={12}><Form.Item name="certificateBoundAccessTokens" label="证书绑定 Access Token" valuePropName="checked"><Switch /></Form.Item></Col>
         <Col xs={24} sm={12}><Form.Item name="allowPrivateNetwork" label="允许私网" valuePropName="checked"><Switch disabled={!canPrivate || !canWrite || pending || registration === undefined} /></Form.Item></Col>
         {grant === 'AUTHORIZATION_CODE' && <>
           <Col xs={24} sm={12}><Form.Item name="responseMode" label="回调方式">
             <Select options={[{ value: 'QUERY', label: 'URL 查询参数' }, { value: 'FORM_POST', label: '表单 POST' }]} />
           </Form.Item></Col>
           <Col xs={24} sm={12}><Form.Item name="supportsIssuerParameter" label="验证回调 issuer" valuePropName="checked"><Switch /></Form.Item></Col>
           <Col xs={24} sm={12}><Form.Item name="accessType" label="access_type（可选）" rules={[oauthTextRule()]}><Input /></Form.Item></Col>
           <Col xs={24} sm={12}><Form.Item name="prompt" label="prompt（可选）" rules={[oauthTextRule()]}><Input /></Form.Item></Col>
         </>}
       </Row>
       {authentication === 'PRIVATE_KEY_JWT' &&
         <Form.Item name="assertionKeyId" label="private_key_jwt Key ID（可选）" rules={[oauthTextRule(128)]}><Input /></Form.Item>}
     </> }]} />
     <Button ref={saveButton} htmlType="submit" type="primary" loading={editor.pending} style={{ marginTop: 12 }}>保存 OAuth 配置</Button>
   </Form>
 </ConfigProvider>;
 const connectionPanel = <Space direction="vertical" style={{ width: '100%' }}>
   {revocation && <Alert type="info" showIcon message={revocation} />}
   {previousAttempt && <Typography.Text type="secondary">上一版配置的授权记录 · {attemptStatuses[previousAttempt.status] ?? previousAttempt.status} · {formatDateTime(previousAttempt.endedAt)} 已失效</Typography.Text>}
   {activeAttempt?.url && <Typography.Link href={activeAttempt.url} target="_blank" rel="noopener noreferrer">打开授权页面</Typography.Link>}
   {activeAttempt && <Alert type="info" showIcon message={`当前授权：${attemptStatuses[activeAttempt.status] ?? activeAttempt.status}`}
     description="在授权窗口完成后，此处自动更新；失败时可重新发起授权。" />}
   <ResponsiveTable
     recordLayout={{ title: 'code', status: 'status' }}
     size="small" rowKey="id" loading={loading} pagination={false} dataSource={connections} scroll={{ x: 620 }} columns={[
     { title: '连接', dataIndex: 'code' },
     { title: '状态', dataIndex: 'status', render: (status: CredentialConnection['status']) => <Tag color={status === 'READY' ? 'success' : 'default'}>{connectionStatuses[status]}</Tag> },
     { title: '操作', key: 'actions', render: (_, c: CredentialConnection) => <Space wrap>
       {canStart && c.status !== 'REVOKED' && <Button disabled={pending} onClick={() => void authorize(c)}>开始授权</Button>}
       {canAuthorize && c.status !== 'REVOKED' && <ActionPopconfirm title="本地立即撤销，并尝试提供方撤销？"
         onConfirm={() => action(async () => {
           const result = await revokeCredentialConnection(c, true);
           setAttempt(current => current?.connectionId === c.id ? undefined : current);
           setRevocation(`已在本地撤销连接 ${c.code}。远端状态：${result.remoteStatus}`);
         })}><Button danger disabled={pending}>撤销</Button></ActionPopconfirm>}
     </Space> }
   ]} />
   {canWrite && registration?.configuration.grantType === 'AUTHORIZATION_CODE' && <Collapse size="small"
     activeKey={connectionOpen ? ['create'] : []} onChange={keys => setConnectionOpen(keys.includes('create'))}
     items={[{ key: 'create', label: '创建授权连接', children: <ConfigProvider theme={denseFormTheme}>
       <Form name="credential-oauth-connection" form={connectionForm} onValuesChange={() => setConnectionDirty(true)} layout="vertical" disabled={pending}
         scrollToFirstError={{ focus: true }} onFinish={v => action(async () => {
           await createCredentialConnection(credential.id, v.code, words(v.scopes), words(v.audiences), v.primaryAudience || undefined);
           resetConnectionDraft();
         })}>
         <Form.Item name="code" label="连接编码" rules={[{ required: true, whitespace: true, max: 128 }]}><Input /></Form.Item>
         <Row gutter={12}>
           <Col xs={24} sm={12}><Form.Item name="scopes" label="授权 Scope（空格分隔）"
             rules={[permittedValuesRule(registration.configuration.allowedScopes, 'Scope')]}><Input /></Form.Item></Col>
           <Col xs={24} sm={12}><Form.Item name="audiences" label="授权 Audience（空格分隔）"
             rules={[permittedValuesRule(registration.configuration.allowedAudiences, 'Audience')]}><Input /></Form.Item></Col>
         </Row>
         <Form.Item name="primaryAudience" label="主要 Audience" dependencies={['audiences']} rules={[primaryAudienceRule]}><Input /></Form.Item>
         <Button htmlType="submit" type="primary" loading={lock.pending}>创建连接</Button>
       </Form>
     </ConfigProvider> }]} />}
 </Space>;
 return <Space direction="vertical" style={{ width: '100%' }}>
   {navigation.hasRouter && <DraftRouteGuard blocked={dirty} pending={pending} />}
   <Space wrap>
     <Button ref={statusButton} disabled={pending || registration === undefined} loading={loading}
       onClick={() => void lock.run(async () => { await refreshStatus(true); })}>刷新 OAuth 状态</Button>
     <Button disabled={pending} onClick={() => void editor.discard(() => void load())}>{registration === undefined ? '重试加载配置' : '重载客户端配置'}</Button>
   </Space>
   {!active && <Alert type="warning" showIcon message="凭据未启用，无法修改配置、创建连接或发起授权。" />}
   {error && <Alert type="error" showIcon message={error} />}
   <ConsoleTabs tabListLabel="OAuth 凭据设置" items={[{ key: 'config', label: '客户端配置', children: config },
     { key: 'connections', label: '授权连接', children: connectionPanel }]} />
 </Space>;
}
