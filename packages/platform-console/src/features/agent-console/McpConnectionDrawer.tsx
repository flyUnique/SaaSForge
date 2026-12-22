import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { Alert, Button, Checkbox, Form, Input, Select, Space } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type { AgentMcpConnection, AgentMcpCredentialSelection, AgentMcpAuthenticationScheme, UpdateAgentMcpConnectionRequest } from '../../entities/agent/types';
import { createAgentMcpConnection, updateAgentMcpConnection } from '../../shared/api/agentApi';
import {
  JsonObjectEditor,
  type JsonObjectEditorHandle
} from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { ApiError } from '../../shared/api/httpClient';
import { isAgentMutationRejected } from './mutationOutcome';
import { CreateWizardShell } from './CreateWizardShell';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { CredentialSelect } from '../credentials/CredentialSelect';

export type McpConnectionDrawerProps = {
  open: boolean;
  connection?: AgentMcpConnection;
  onClose: () => void;
  onSaved: () => Promise<void>;
};

const STEPS = ['连接', '认证与出站'];
const CREDENTIAL_PERMISSIONS = ['credential:record:read', 'credential:binding:write', 'credential:material:use'];

type CredentialRow = { id: number; header: string; scheme: AgentMcpAuthenticationScheme; credentialId: string | undefined };

export function McpConnectionDrawer({
  open,
  connection,
  onClose,
  onSaved
}: McpConnectionDrawerProps) {
  const [form] = Form.useForm();
  const { sessionVersion } = useAuth();
  const canBind = usePermission(CREDENTIAL_PERMISSIONS, 'all');
  const authSession = useRef(sessionVersion);
  const rowSequence = useRef(0);
  const egressRef = useRef<JsonObjectEditorHandle>(null);
  const [current, setCurrent] = useState(0);
  const [error, setError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const editor = useEditorInteraction({ open, identity: connection?.connectionId, busy: submitting, onClose });
  const [credentials, setCredentials] = useState<CredentialRow[]>([]);
  const [egressPolicy, setEgressPolicy] = useState<Record<string, unknown>>({});
  const editing = Boolean(connection);
  const [replaceCredentials, setReplaceCredentials] = useState(false);
  const [replaceEgress, setReplaceEgress] = useState(false);
  const session = useRef('');
  const saved = useRef(false);
  const pendingUpdate = useRef<UpdateAgentMcpConnectionRequest>();
  const [unknownCreate, setUnknownCreate] = useState(false);
  const locked = submitting || saved.current || Boolean(pendingUpdate.current);

  useEffect(() => {
    if (authSession.current !== sessionVersion) {
      authSession.current = sessionVersion;
      session.current = '';
      setCredentials([]);
      setReplaceCredentials(false);
      pendingUpdate.current = undefined;
      saved.current = false;
      if (open) onClose();
      return;
    }
    if (!open) { session.current = ''; return; }
    const identity = connection?.connectionId ?? 'new';
    if (session.current === identity) return;
    session.current = identity;
    saved.current = false; pendingUpdate.current = undefined; setUnknownCreate(false);
    setReplaceCredentials(false);
    setReplaceEgress(false);
    setError(undefined);
    setCurrent(0);
    setCredentials(connection?.credentialBindings.map(binding => ({
      ...binding, id: ++rowSequence.current, credentialId: binding.credentialId
    })) ?? []);
    setEgressPolicy(connection?.egressPolicy ?? {});
    form.setFieldsValue({
      code: connection?.connectionCode ?? '',
      name: connection?.connectionName ?? '',
      description: connection?.description ?? '',
      transport: connection?.transport ?? 'STREAMABLE_HTTP',
      endpointUri: connection?.endpointUri ?? ''
    });
  }, [connection, form, open, onClose, sessionVersion]);

  function updateCredential(id: number, change: Partial<CredentialRow>) {
    setCredentials(rows => rows.map(row => row.id === id ? { ...row, ...change } : row));
  }

  async function handleNext() {
    setError(undefined);
    if (current === 0) {
      try {
        await form.validateFields(['code', 'name', 'transport', 'endpointUri']);
        setCurrent(1);
      } catch {
        return;
      }
      return;
    }
    const selections: AgentMcpCredentialSelection[] = [];
    if (canBind && (!editing || replaceCredentials)) {
      const headers = new Set<string>();
      for (const row of credentials) {
        const header = row.header.trim().toLowerCase();
        if (!/^[a-z0-9-]{1,64}$/.test(header) || !row.credentialId || headers.has(header)) {
          setError('请填写有效且不重复的认证 Header，并为每项选择凭据。');
          return;
        }
        headers.add(header);
        selections.push({ header, scheme: row.scheme, credentialId: row.credentialId });
      }
    }
    let egress = egressPolicy;
    try {
      egress = egressRef.current?.validate() ?? egressPolicy;
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : 'JSON 配置无效');
      return;
    }
    const values = form.getFieldsValue(true) as {
      code: string;
      name: string;
      description?: string;
      transport: 'STREAMABLE_HTTP';
      endpointUri: string;
    };
    setSubmitting(true);
    const submission = session.current;
    const activeSubmission = () => session.current === submission && authSession.current === sessionVersion;
    try {
      if (saved.current) { await onSaved(); onClose(); return; }
      if (editing && connection) {
        pendingUpdate.current ??= {
          name: values.name,
          description: values.description?.trim() || undefined,
          transport: values.transport,
          endpointUri: values.endpointUri,
          ...(canBind && replaceCredentials ? { credentialBindings: selections } : {}),
          ...(replaceEgress ? { egressPolicy: egress } : {}),
          expectedVersionNo: connection.versionNo
        };
        await updateAgentMcpConnection(connection.connectionId, pendingUpdate.current);
      } else {
        await createAgentMcpConnection({
          code: values.code,
          name: values.name,
          description: values.description?.trim() || undefined,
          transport: values.transport,
          endpointUri: values.endpointUri,
          credentialBindings: selections,
          egressPolicy: egress
        });
      }
      if (!activeSubmission()) return;
      saved.current = true;
      await onSaved();
      onClose();
    } catch (caught) {
      if (!activeSubmission()) return;
      if (!editing && !saved.current && !isAgentMutationRejected(caught)) {
        setUnknownCreate(true); setError('MCP 创建结果未知，请在连接列表核对当前编码后继续编辑。');
      } else {
        if (!saved.current && isAgentMutationRejected(caught)) pendingUpdate.current = undefined;
        if (caught instanceof ApiError && caught.status === 409) {
          setUnknownCreate(true); setError('连接版本已变化，请关闭后刷新连接列表并核对配置。');
        } else setError(caught instanceof Error ? caught.message : 'MCP 保存失败');
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <CreateWizardShell
      title={editing ? '编辑 MCP' : '新建 MCP'}
      open={open}
      steps={STEPS}
      current={current}
      submitting={submitting}
      error={error}
      nextDisabled={unknownCreate}
      onClose={() => void editor.close()}
      onBack={current > 0 ? () => setCurrent(0) : undefined}
      onNext={() => void handleNext()}
    >
      {editing && <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="可以单独编辑连接信息。勾选替换后保存新的认证凭据或出站规则。"
        description={connection?.credentialBindings.length
          ? `当前认证：${connection.credentialBindings.map(binding => `${binding.header} · ${binding.scheme}`).join('、')}`
          : '当前连接无需认证'}
      />}
      <Form onValuesChange={editor.markDirty} scrollToFirstError={{ focus: true }} form={form} layout="vertical" disabled={locked || unknownCreate}>
        <div style={{ display: current === 0 ? 'block' : 'none' }}>
          <Form.Item label="编码" name="code" rules={[{ required: true }]}>
            <Input disabled={editing} />
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true }]}>
            <Input />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea autoSize={{ minRows: 2, maxRows: 4 }} />
          </Form.Item>
          <Form.Item label="传输" name="transport" rules={[{ required: true }]}>
            <Select options={[{ value: 'STREAMABLE_HTTP', label: 'Streamable HTTP' }]} />
          </Form.Item>
          <Form.Item label="Endpoint URI" name="endpointUri" rules={[{ required: true }]}>
            <Input placeholder="https://mcp.example.com/mcp" />
          </Form.Item>
          {connection && <Alert type="info" showIcon
            message={connection.status === 'ACTIVE' ? '连接已启用' : '连接已停用'}
            description="保存配置不会改变连接状态。启停操作需要单独授权，请在「资源与版本」中办理。" />}
        </div>
      </Form>
      <div style={{ display: current === 1 ? 'block' : 'none' }}>
        {canBind ? (
          <Space direction="vertical" style={{ width: '100%' }}>
            {editing && <Checkbox disabled={locked || unknownCreate} checked={replaceCredentials}
              onChange={event => { editor.markDirty(); setReplaceCredentials(event.target.checked); }}>
              替换认证凭据（留空表示无认证）
            </Checkbox>}
            {(!editing || replaceCredentials) && <>
              {credentials.map((row, index) => (
                <Space key={row.id} direction="vertical" style={{ width: '100%' }}>
                  <Input aria-label={`认证 Header ${index + 1}`} value={row.header} placeholder="例如 Authorization 或 X-API-Key"
                    disabled={locked || unknownCreate} maxLength={64}
                    onChange={event => { editor.markDirty(); updateCredential(row.id, { header: event.target.value }); }} />
                  <Select aria-label={`认证方式 ${index + 1}`} value={row.scheme} style={{ width: '100%' }}
                    disabled={locked || unknownCreate}
                    options={[{ value: 'API_KEY', label: 'API Key' }, { value: 'BEARER', label: 'Bearer' }]}
                    onChange={scheme => { editor.markDirty(); updateCredential(row.id, { scheme, credentialId: undefined }); }} />
                  <CredentialSelect label={`通用凭据 ${index + 1}`} scope="tenant"
                    kinds={row.scheme === 'API_KEY' ? ['API_KEY'] : ['BEARER_TOKEN']}
                    {...(row.credentialId ? { value: row.credentialId } : {})} disabled={locked || unknownCreate}
                    onChange={credentialId => { editor.markDirty(); updateCredential(row.id, { credentialId }); }} />
                  <Button type="link" disabled={locked || unknownCreate}
                    onClick={() => { editor.markDirty(); setCredentials(rows => rows.filter(item => item.id !== row.id)); }}>
                    移除认证 Header
                  </Button>
                </Space>
              ))}
              <Button disabled={locked || unknownCreate || credentials.length >= 8} onClick={() => {
                editor.markDirty();
                const id = ++rowSequence.current;
                setCredentials(rows => [...rows, { id, header: '', scheme: 'API_KEY', credentialId: undefined }]);
              }}>新增认证 Header</Button>
            </>}
          </Space>
        ) : <Alert type="info" showIcon message="选择认证凭据需要凭据读取、绑定和使用权限。" />}
        <div style={{ height: 16 }} />
        {editing ? <Checkbox disabled={locked || unknownCreate} checked={replaceEgress} onChange={(event) => { editor.markDirty(); setReplaceEgress(event.target.checked); }}>替换出站规则</Checkbox> : null}
        <JsonObjectEditor
          disabled={locked || unknownCreate || (editing && !replaceEgress)}
          ref={egressRef}
          value={egressPolicy}
          onEdit={editor.markDirty}
          onChange={setEgressPolicy}
          addButtonLabel="新增出站规则"
          emptyText="暂无 Egress Policy"
          ariaLabelPrefix="Egress Policy"
        />
      </div>
    </CreateWizardShell>
  );
}
