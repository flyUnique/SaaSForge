import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { CopyableText } from '../../shared/design/CopyableText';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { ConfirmationError } from '../../shared/design/useFeedback';
import { HttpCallbackDialog } from './HttpCallbackDialog';
import { CredentialSelect } from '../credentials/CredentialSelect';
import { CredentialConnectionSelect } from '../credentials/CredentialConnectionSelect';
import type { CredentialKind } from '../../entities/credential/types';
import { Alert, App, Button, Card, Col, ConfigProvider, Form, Input, Modal, Row, Select, Space, Switch, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { HttpAuthType, HttpEndpointProfile, HttpMethod, HttpProfilePayload } from '../../entities/http-profile/types';
import { createHttpEndpointProfile, disableHttpEndpointProfile, enableHttpEndpointProfile, listHttpEndpointProfiles, updateHttpEndpointProfile } from '../../shared/api/httpProfileApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { ApiError } from '../../shared/api/httpClient';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { useHttpProfileAccess } from './useHttpProfileAccess';

type FormValues = Omit<HttpProfilePayload, 'allowedPathPatterns' | 'allowedHeaderNames' | 'scopes'> & { allowedPathPatterns:string;allowedHeaderNames:string;scopes?:string };
const empty: PageResult<HttpEndpointProfile> = { items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false };
const authKinds:Partial<Record<HttpAuthType,CredentialKind[]>>={BASIC:['USERNAME_PASSWORD'],BEARER:['BEARER_TOKEN'],API_KEY:['API_KEY'],OAUTH2_CLIENT_CREDENTIALS:['OAUTH2_CLIENT'],OAUTH2_AUTHORIZATION_CODE:['OAUTH2_CLIENT'],HTTP_MESSAGE_SIGNATURE:['SIGNING_KEY'],AWS_SIGV4:['AWS_ACCESS_KEY']};
const lines = (value?: string) => (value ?? '').split(/\r?\n/).map(value => value.trim()).filter(Boolean);
export function HttpProfileManager() {
  const access = useHttpProfileAccess();
  return <ProfilePanel key={access.identity} {...access} />;
}

function ProfilePanel({ canRead, canWrite, canUseMaterial, canPrivate }: ReturnType<typeof useHttpProfileAccess>) {
  const [invoking, setInvoking] = useState<HttpEndpointProfile>();
  const listRequest = useRef<AbortController>();
  const requests = useRequestEpoch();
  const { message } = App.useApp();
  const [form] = Form.useForm<FormValues>();
  const [page, setPage] = useState(empty);
  const [pageNo, setPageNo] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [keyword, setKeyword] = useState('');
  const [query, setQuery] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<HttpEndpointProfile>();
  const [statusAction, setStatusAction] = useState<string>();
  const statusLock = useSubmissionLock();
  const editor = useEditorInteraction({ open, identity: editing?.id, onClose: () => setOpen(false) });
  const authType = Form.useWatch('authType', form);
  const credentialId = Form.useWatch('credentialId', form);
  const load = useCallback(async () => {
    if (!canRead) return;
    listRequest.current?.abort();
    const request = new AbortController();
    listRequest.current = request;
    setLoading(true); setError(undefined);
    try {
      const result = await listHttpEndpointProfiles({ pageNo, pageSize, keyword: query || undefined }, request.signal);
      if (!request.signal.aborted) setPage(result);
    } catch {
      if (!request.signal.aborted) setError('HTTP 端点加载失败，请重试。');
    } finally {
      if (!request.signal.aborted) setLoading(false);
    }
  }, [canRead, pageNo, pageSize, query]);
  useEffect(() => {
    void load();
    return () => listRequest.current?.abort();
  }, [load]);
  function edit(profile?: HttpEndpointProfile) {
    if (!canWrite || (profile?.allowPrivateNetwork && !canPrivate)) return;
    setEditing(profile);
    form.resetFields();
    form.setFieldsValue(profile ? { ...profile, scopes:profile.scopes?.join(' '), allowedPathPatterns: profile.allowedPathPatterns.join('\n'), allowedHeaderNames: profile.allowedHeaderNames.join('\n') } : {
      profileCode: '', profileName: '', baseUrl: '', allowedPathPatterns: '/*', allowedMethods: ['POST'], allowedHeaderNames: '', allowPrivateNetwork: false, authType: 'NONE', timeoutSeconds: 20
    });
    setOpen(true);
  }
  async function save(values: FormValues) {
    if (!canWrite || (values.allowPrivateNetwork && !canPrivate)) return;
    const payload: HttpProfilePayload = { ...values, profileCode: values.profileCode.trim(), profileName: values.profileName.trim(), baseUrl: values.baseUrl.trim(),
      allowedPathPatterns: lines(values.allowedPathPatterns), allowedHeaderNames: lines(values.allowedHeaderNames), credentialId:values.authType==='NONE'?undefined:values.credentialId,oauthConnectionId:values.authType==='OAUTH2_AUTHORIZATION_CODE'?values.oauthConnectionId:undefined,scopes:values.authType.startsWith('OAUTH2_')?values.scopes?.split(/\s+/).filter(Boolean):undefined,audience:values.authType.startsWith('OAUTH2_')?values.audience:undefined,authOptions:values.authType==='API_KEY'?{apiKeyHeader:values.authOptions?.apiKeyHeader}:values.authType==='HTTP_MESSAGE_SIGNATURE'?{signingKeyId:values.authOptions?.signingKeyId,signedComponents:values.authOptions?.signedComponents}:values.authType==='AWS_SIGV4'?{awsRegion:values.authOptions?.awsRegion,awsService:values.authOptions?.awsService}:{} };
    return editor.submit(async isCurrent => {
      try {
        if (editing) await updateHttpEndpointProfile(editing.id, { ...payload, versionNo: editing.versionNo });
        else await createHttpEndpointProfile(payload);
      } catch (failure) {
        if (isCurrent() && failure instanceof ApiError && failure.code === 'HTTP_PROFILE_CONFLICT') {
          editor.setError('配置已被其他人更新，请保留所需输入，关闭后刷新再编辑。'); return;
        }
        throw failure;
      }
      if (!isCurrent()) return;
      editor.markClean(); setOpen(false); message.success('HTTP 端点已保存'); await load();
    }, form);
  }
  async function changeStatus(profile: HttpEndpointProfile) {
    if (!canWrite) return;
    return statusLock.run(async () => {
      const isCurrent = requests.begin('status');
      setStatusAction(profile.id);
      try {
        await (profile.enabled ? disableHttpEndpointProfile : enableHttpEndpointProfile)(profile.id, profile.versionNo);
        if (!isCurrent()) return;
        message.success(profile.enabled ? 'HTTP 端点已停用' : 'HTTP 端点已启用'); await load();
      } catch (failure) {
        if (!isCurrent()) return;
        setError(failure instanceof ApiError && failure.code === 'HTTP_PROFILE_CONFLICT' ? '配置已变更，请刷新后重试。' : 'HTTP 端点状态修改失败，请重试。');
        throw failure;
      } finally { if (isCurrent()) setStatusAction(undefined); }
    });
  }
  const columns: ColumnsType<HttpEndpointProfile> = [
    { title: 'HTTP 端点', key: 'name', render: (_, profile) => <Space direction="vertical" size={0}><Typography.Text strong>{profile.profileName}</Typography.Text><Typography.Text type="secondary">{profile.profileCode}</Typography.Text></Space> },
    { title: '地址', dataIndex: 'baseUrl', width: 280, render: value => <CopyableText label="地址" value={value} /> },
    { title: '方法', key: 'methods', width: 120, render: (_, profile) => profile.allowedMethods.join(' / ') },
    { title: '状态', dataIndex: 'enabled', width: 88, render: enabled => <StatusTag tone={enabled ? 'success' : 'default'}>{enabled ? '启用' : '停用'}</StatusTag> },
    { title: '超时', key: 'timeout', width: 96, render: (_, profile) => `${profile.timeoutSeconds} 秒` },
    { title: '操作', key: 'actions', width: 232, fixed: 'right', render: (_, profile) => canWrite ? <Space>
      <Button type="link" disabled={!profile.enabled || !canUseMaterial} onClick={() => setInvoking(profile)}>异步调用</Button>
      <Button type="link" disabled={profile.allowPrivateNetwork && !canPrivate} onClick={() => edit(profile)}>编辑</Button>
      <ActionPopconfirm title={`确认${profile.enabled ? '停用' : '启用'}该 HTTP 端点？`} okText="确认" cancelText="取消" onConfirm={() => changeStatus(profile)}>
        <Button type="link" danger={profile.enabled} loading={statusAction === profile.id} disabled={statusLock.pending || (!profile.enabled && profile.allowPrivateNetwork && !canPrivate)}>{profile.enabled ? '停用' : '启用'}</Button>
      </ActionPopconfirm>
    </Space> : null }
  ];
  if (!canRead) {
    return <ConsolePageHeader title="HTTP 端点"
      status={<Alert type="info" showIcon message="无权限查看 HTTP 端点" />} />;
  }
  function resetFilters() {
    setKeyword('');
    setQuery('');
    setPageNo(1);
  }

  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <ConsolePageHeader title="HTTP 端点" primaryAction={<Space><Button onClick={() => void load()}>刷新</Button>{canWrite && <Button type="primary" onClick={() => edit()}>新增端点</Button>}</Space>} />
    {invoking && <HttpCallbackDialog profile={invoking} onClose={() => setInvoking(undefined)} />}
    <FilterPanel applied={{ 关键词: query }} onClear={resetFilters}><Form layout="inline" onFinish={() => { setQuery(keyword.trim()); setPageNo(1); }}>
      <Form.Item label="编码 / 名称"><Input aria-label="编码 / 名称" value={keyword} onChange={event => setKeyword(event.target.value)} allowClear /></Form.Item>
      <Form.Item><Button htmlType="submit" type="primary">查询</Button></Form.Item>
      <Form.Item><Button onClick={resetFilters}>重置</Button></Form.Item>
    </Form></FilterPanel>
    <DataTableShell
      recordLayout={{ title: 'name', status: 'enabled', fields: ['baseUrl', 'methods'] }}
      ariaLabel="端点配置" columns={columns} dataSource={page.items} loading={loading} error={error} onRetry={() => void load()}
      pagination={{ pageNo, pageSize, total: page.total, onChange: (page, size) => { setPageNo(size === pageSize ? page : 1); setPageSize(size); } }} />
    <Modal open={open} title={editing ? '编辑 HTTP 端点' : '新增 HTTP 端点'} width={736} destroyOnHidden
      onCancel={() => void editor.close()} onOk={() => form.submit()} okText="保存" cancelText="取消" confirmLoading={editor.pending}
      maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending} cancelButtonProps={{ disabled: editor.pending }}>
      {!editor.pending && editor.error && <ConfirmationError message={editor.error} />}
      <ConfigProvider theme={{ components: { Form: { itemMarginBottom: 12 } } }}>
        <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
        <Form form={form} layout="vertical" disabled={editor.pending} onValuesChange={editor.markDirty} onFinish={save} scrollToFirstError={{ focus: true }}>
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            <Card size="small" title="端点信息" role="group" aria-label="端点信息">
              <Row gutter={12}>
                <Col xs={24} sm={12}>
                  <Form.Item label="Profile 编码" name="profileCode" rules={[{ required: true, message: '请输入编码' }]}>
                    <Input aria-label="Profile 编码" disabled={Boolean(editing) || editor.pending} />
                  </Form.Item>
                </Col>
                <Col xs={24} sm={12}>
                  <Form.Item label="Profile 名称" name="profileName" rules={[{ required: true, message: '请输入名称' }]}>
                    <Input aria-label="Profile 名称" />
                  </Form.Item>
                </Col>
              </Row>
              <Form.Item label="Base URL" name="baseUrl" rules={[{ required: true, message: '请输入 HTTPS 地址' }]}>
                <Input aria-label="Base URL" />
              </Form.Item>
            </Card>
            <Card size="small" title="请求约束" role="group" aria-label="请求约束">
              <Row gutter={12}>
                <Col xs={24} sm={12}>
                  <Form.Item label="允许路径" name="allowedPathPatterns" extra="每行一个路径模式，例如 /callbacks/*" rules={[{ required: true, message: '请输入允许路径' }]}>
                    <Input.TextArea aria-label="允许路径" autoSize={{ minRows: 2, maxRows: 4 }} />
                  </Form.Item>
                </Col>
                <Col xs={24} sm={12}>
                  <Form.Item label="允许业务请求头" name="allowedHeaderNames" extra="每行一个请求头名称。认证头由系统注入。">
                    <Input.TextArea aria-label="允许业务请求头" autoSize={{ minRows: 2, maxRows: 4 }} />
                  </Form.Item>
                </Col>
                <Col xs={24} sm={12}>
                  <Form.Item label="允许方法" name="allowedMethods" rules={[{ required: true, message: '请选择允许方法' }]}>
                    <Select aria-label="允许方法" mode="multiple" options={(['GET', 'POST', 'PUT', 'PATCH', 'DELETE'] as HttpMethod[]).map(value => ({ value, label: value }))} />
                  </Form.Item>
                </Col>
                <Col xs={24} sm={12}>
                  <IntegerFormItem name="timeoutSeconds" label="超时秒数" max={300}
                    extra="范围 1–300 秒。调用方默认最多接收 1 MiB 响应。"
                    inputProps={{ 'aria-label': '超时秒数', style: { width: '100%' } }} />
                </Col>
              </Row>
              <Form.Item label="允许私网" name="allowPrivateNetwork" valuePropName="checked" extra={!canPrivate ? '当前账号没有私网访问配置权限。' : undefined}>
                <Switch aria-label="允许私网" disabled={!canPrivate || editor.pending} />
              </Form.Item>
            </Card>
            <Card size="small" title="认证与传输" role="group" aria-label="认证与传输">
              <Row gutter={12}>
                <Col xs={24} sm={12}>
                  <Form.Item label="认证方式" name="authType" rules={[{ required: true }]}>
                    <Select aria-label="认证方式"
                      onChange={() => form.setFieldsValue({ credentialId: undefined, oauthConnectionId: undefined, scopes: undefined, audience: undefined, authOptions: {} })}
                      options={(['NONE', 'BASIC', 'BEARER', 'API_KEY', 'OAUTH2_CLIENT_CREDENTIALS', 'OAUTH2_AUTHORIZATION_CODE', 'HTTP_MESSAGE_SIGNATURE', 'AWS_SIGV4'] as HttpAuthType[]).map(value => ({ value, label: value === 'NONE' ? '无认证' : value }))} />
                  </Form.Item>
                </Col>
                {authType !== 'NONE' && <Col xs={24} sm={12}>
                  <Form.Item name="credentialId" label="认证凭据" rules={[{ required: true, message: '请选择凭据' }]}>
                    <CredentialSelect kinds={authKinds[authType as HttpAuthType]} label="认证凭据" onChange={() => form.setFieldValue('oauthConnectionId', undefined)} />
                  </Form.Item>
                </Col>}
                <Col xs={24} sm={12}>
                  <Form.Item name="tlsCredentialId" label="独立 mTLS 证书（可选）">
                    <CredentialSelect kinds={['CLIENT_CERTIFICATE']} label="独立 mTLS 证书" />
                  </Form.Item>
                </Col>
                {authType === 'OAUTH2_AUTHORIZATION_CODE' && <Col xs={24} sm={12}>
                  <Form.Item name="oauthConnectionId" label="OAuth 授权连接" rules={[{ required: true }]}><CredentialConnectionSelect credentialId={credentialId} /></Form.Item>
                </Col>}
                {authType?.startsWith('OAUTH2_') && <>
                  <Col xs={24} sm={12}><Form.Item name="scopes" label="请求 Scope（空格分隔）"><Input /></Form.Item></Col>
                  <Col xs={24} sm={12}><Form.Item name="audience" label="请求 Audience"><Input /></Form.Item></Col>
                </>}
                {authType === 'API_KEY' && <Col xs={24} sm={12}>
                  <Form.Item name={['authOptions', 'apiKeyHeader']} label="API Key 请求头" extra="默认 X-Api-Key"><Input /></Form.Item>
                </Col>}
                {authType === 'HTTP_MESSAGE_SIGNATURE' && <>
                  <Col xs={24} sm={12}><Form.Item name={['authOptions', 'signingKeyId']} label="签名 Key ID" rules={[{ required: true }]}><Input /></Form.Item></Col>
                  <Col xs={24} sm={12}><Form.Item name={['authOptions', 'signedComponents']} label="签名内容" rules={[{ required: true }]}>
                    <Select mode="multiple" options={['@method', '@authority', '@target-uri', 'content-digest', 'content-type'].map(value => ({ value, label: value }))} />
                  </Form.Item></Col>
                </>}
                {authType === 'AWS_SIGV4' && <>
                  <Col xs={24} sm={12}><Form.Item name={['authOptions', 'awsRegion']} label="AWS Region" rules={[{ required: true }]}><Input /></Form.Item></Col>
                  <Col xs={24} sm={12}><Form.Item name={['authOptions', 'awsService']} label="AWS Service" rules={[{ required: true }]}><Input /></Form.Item></Col>
                </>}
              </Row>
            </Card>
          </Space>
        </Form>
      </ConfigProvider>
    </Modal>
  </Space>;
}
