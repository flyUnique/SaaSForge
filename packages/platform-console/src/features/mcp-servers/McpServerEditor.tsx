import { Alert, Button, Checkbox, Form, Input, Space } from 'antd';
import { useId } from 'react';
import { ApiError } from '../../shared/api/httpClient';
import { createMcpServer, updateMcpServer } from '../../shared/api/mcpServerApi';
import type { McpRegisteredTool, McpServer, McpServerSettings } from '../../shared/api/mcpServerApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';

type FormValues = Omit<McpServerSettings, 'enabled'> & { code: string };

export function McpServerEditor({ server, tools, returnFocusTo, onClose, onSaved }: {
  server?: McpServer;
  tools?: McpRegisteredTool[];
  returnFocusTo: HTMLElement;
  onClose: () => void;
  onSaved: (server: McpServer) => void;
}) {
  const [form] = Form.useForm<FormValues>();
  const formId = useId();
  const editor = useEditorInteraction({ open: true, identity: server?.code, onClose });
  const guard = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const missing = (server?.toolNames ?? []).filter(name => !tools?.some(tool => tool.name === name));

  function save({ code, ...settings }: FormValues) {
    void editor.submit(async isCurrent => {
      try {
        const payload = { ...settings, name: settings.name.trim(), description: settings.description.trim(),
          enabled: server?.enabled ?? false };
        const saved = server
          ? await updateMcpServer(server.id, { ...payload, version: server.version })
          : await createMcpServer({ ...payload, code });
        if (isCurrent()) {
          editor.markClean();
          onSaved(saved);
        }
      } catch (failure) {
        if (!isCurrent()) return;
        if (failure instanceof ApiError && failure.code === 'MCP_SERVER_VERSION_CONFLICT') {
          editor.setError('此 Server 已被其他操作更新。可复制当前输入，关闭后刷新列表，再从最新配置编辑。');
        } else if (failure instanceof ApiError && failure.code === 'MCP_SERVER_CODE_IN_USE') {
          form.setFields([{ name: 'code', errors: ['此 Server 标识已存在。'] }]);
          form.scrollToField('code', { focus: true });
        } else if (failure instanceof ApiError && failure.status === 403) {
          editor.setError('当前账号没有权限保存此 Server，输入已保留。');
        } else {
          throw failure;
        }
      }
    }, form);
  }

  return <>
    {guard.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <DetailDrawer open title={server ? `编辑 ${server.name}` : '新建 Server'} width={600}
      returnFocusTo={() => returnFocusTo} closable={!editor.pending} maskClosable={false} onClose={() => void editor.close()}
      afterOpenChange={open => { if (open) form.scrollToField('name', { focus: true }); }}
      footer={<Space>
        <Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button>
        <Button type="primary" aria-label="保存" form={formId} htmlType="submit" loading={editor.pending}>保存</Button>
      </Space>}>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form id={formId} form={form} layout="vertical" disabled={editor.pending}
        initialValues={server ?? { name: '', code: '', description: '', toolNames: [] }}
        onValuesChange={editor.markDirty} onFinish={save}
        onFinishFailed={({ errorFields }) => form.scrollToField(errorFields[0].name, { focus: true })}>
        <Form.Item name="name" label="名称" rules={[{ required: true, whitespace: true, message: '请输入名称' }]}>
          <Input maxLength={128} />
        </Form.Item>
        <Form.Item name="code" label="标识" extra={server ? '此标识用于连接地址。' : '用于连接地址，保存后固定。'}
          rules={[{ required: true, message: '请输入标识' }, {
            pattern: /^[a-z0-9][a-z0-9-]{0,63}$/, message: '请输入 1–64 位小写字母、数字或短横线，首位须为字母或数字'
          }]}>
          <Input maxLength={64} readOnly={!!server} placeholder="例如 sandbox" />
        </Form.Item>
        <Form.Item name="description" label="说明"><Input.TextArea rows={2} maxLength={1024} /></Form.Item>
        <Form.Item name="toolNames" label="暴露工具" extra="调用方仍需拥有所选工具的调用权限。"
          rules={[{ type: 'array', max: 100, message: '每个 Server 最多选择 100 个工具' }]}>
          <Checkbox.Group aria-label="暴露工具">
            <Space direction="vertical">
              {tools?.map(tool => <Checkbox key={tool.name} value={tool.name}>
                {tool.title ? `${tool.title} · ${tool.name}` : tool.name}
              </Checkbox>)}
              {missing.map(name => <Checkbox key={name} value={name} disabled={!tools}>
                {name}{tools ? '（当前未注册，可取消选择）' : ''}
              </Checkbox>)}
              {tools?.length === 0 && !missing.length && <span>当前没有已注册的工具。</span>}
              {!tools && <span>工具目录暂不可用。当前选择会随配置保留。</span>}
            </Space>
          </Checkbox.Group>
        </Form.Item>
      </Form>
    </DetailDrawer>
  </>;
}
