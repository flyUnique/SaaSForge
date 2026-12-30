import { choiceGroupLabel } from '../../shared/design/choiceGroupLabel';
import { Alert, Button, Checkbox, Form, Input, type InputRef, Space } from 'antd';
import { useEffect, useId, useRef, useState } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import type { PageResult } from '../../shared/api/pageTypes';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { findMcpServerPage } from './findMcpServerPage';
import { ApiError } from '../../shared/api/httpClient';
import { createMcpServer, updateMcpServer } from '../../shared/api/mcpServerApi';
import type { McpRegisteredTool, McpServer, McpServerSettings } from '../../shared/api/mcpServerApi';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';

type FormValues = Omit<McpServerSettings, 'enabled'> & { code: string };

type Submission = McpServerSettings & { code: string };

function matchesSubmission(candidate: McpServer, input: Submission) {
  const names = [...input.toolNames].sort();
  return candidate.code === input.code && candidate.name === input.name && candidate.description === input.description
    && candidate.enabled === input.enabled && candidate.toolNames.length === names.length
    && [...candidate.toolNames].sort().every((name, index) => name === names[index]);
}

export function McpServerEditor({ server, tools, returnFocusTo, pageSize, onClose, onSaved }: {
  pageSize: number;
  server?: McpServer;
  tools?: McpRegisteredTool[];
  returnFocusTo: DrawerFocusReturnTarget;
  onClose: (refresh: boolean) => void;
  onSaved: (server: McpServer, matchedPage?: PageResult<McpServer>) => void;
}) {
  const [form] = Form.useForm<FormValues>();
  const formId = useId();
  const nameField = useRef<InputRef>(null);
  const [unconfirmed, setUnconfirmed] = useState<Submission>();
  const [stale, setStale] = useState(false);
  const lookup = useRef<AbortController>();
  const retry = useRef<HTMLButtonElement>(null);
  const editor = useEditorInteraction({ open: true, identity: server?.code, onClose: () => onClose(stale || !!unconfirmed) });
  useEffect(() => () => lookup.current?.abort(), []);
  useEffect(() => {
    if (unconfirmed && !editor.pending) retry.current?.focus();
  }, [unconfirmed, editor.pending]);
  const guard = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const missing = (server?.toolNames ?? []).filter(name => !tools?.some(tool => tool.name === name));

  function rejectStaleEdit() {
    setStale(true);
    editor.setError('此 Server 已被其他操作更新或移除。请复制需要保留的输入，关闭后从刷新后的列表重新选择。');
  }

  async function verify(input: Submission, isCurrent: () => boolean) {
    const request = new AbortController();
    lookup.current = request;
    let result;
    try {
      result = await findMcpServerPage(
        item => server ? item.id === server.id : item.code === input.code, pageSize, request.signal
      );
    } catch {
      if (isCurrent()) {
        setUnconfirmed(input);
        editor.setError('未能确认保存结果。请核对列表后再操作，核对不会重复提交。');
      }
      return;
    }
    if (!isCurrent()) return;
    setUnconfirmed(undefined);
    const current = result.server;
    if (!current) {
      if (server) rejectStaleEdit();
      else editor.setError('列表中暂未找到此标识，输入已保留。请确认后再提交。');
    } else if (server && current.version === server.version) {
      editor.setError('列表仍是原版本，输入已保留。请确认后再提交。');
    } else if (matchesSubmission(current, input) && (!server || BigInt(current.version) === BigInt(server.version) + 1n)) {
      editor.markClean();
      onSaved(current, result.page);
    } else if (server) {
      rejectStaleEdit();
    } else {
      editor.reportFieldError(form, 'code', '此 Server 标识已存在。请核对列表或更换标识。');
    }
  }

  function save({ code, ...settings }: FormValues) {
    if (unconfirmed || stale) return;
    void editor.submit(async isCurrent => {
      const payload = { ...settings, name: settings.name.trim(), description: settings.description.trim(),
        enabled: server?.enabled ?? false };
      let saved: McpServer;
      try {
        saved = server
          ? await updateMcpServer(server.id, { ...payload, version: server.version })
          : await createMcpServer({ ...payload, code });
      } catch (failure) {
        if (!isCurrent()) return;
        if (failure instanceof ApiError && (failure.code === 'MCP_SERVER_VERSION_CONFLICT' || (server && failure.status === 404))) {
          rejectStaleEdit();
        } else if (failure instanceof ApiError && failure.code === 'MCP_SERVER_CODE_IN_USE') {
          editor.reportFieldError(form, 'code', '此 Server 标识已存在。');
        } else if (failure instanceof ApiError && failure.status === 403) {
          editor.setError('当前账号没有权限保存此 Server，输入已保留。');
        } else if (!isMutationRejected(failure)) {
          await verify({ ...payload, code }, isCurrent);
        } else {
          throw failure;
        }
        return;
      }
      if (isCurrent()) {
        editor.markClean();
        onSaved(saved);
      }
    }, form);
  }

  return <>
    {guard.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <DetailDrawer open title={server ? `编辑 ${server.name}` : '新建 Server'} width={600}
      returnFocusTo={returnFocusTo} closable={!editor.pending} maskClosable={false} onClose={() => void editor.close()}
      afterOpenChange={open => { if (open) focusDrawerResult(nameField.current?.input ?? null); }}
      footer={<Space>
        <Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button>
        <Button type="primary" aria-label="保存" form={formId} htmlType="submit" disabled={!!unconfirmed || stale}
          loading={editor.pending && !unconfirmed}>保存</Button>
      </Space>}>
      {(unconfirmed || editor.error) && <Alert type="error" showIcon message={editor.error ?? '正在核对保存结果…'}
        action={unconfirmed && <Button ref={retry} loading={editor.pending}
          onClick={() => void editor.submit(isCurrent => verify(unconfirmed, isCurrent))}>核对保存结果</Button>} />}
      <Form id={formId} form={form} layout="vertical" disabled={editor.pending || !!unconfirmed}
        initialValues={server ?? { name: '', code: '', description: '', toolNames: [] }}
        onValuesChange={editor.markDirty} onFinish={save}
        onFinishFailed={({ errorFields }) => form.scrollToField(errorFields[0].name, { focus: true })}>
        <Form.Item name="name" label="名称" rules={[{ required: true, whitespace: true, message: '请输入名称' }]}>
          <Input ref={nameField} maxLength={128} />
        </Form.Item>
        <Form.Item name="code" label="标识" extra={server ? '此标识用于连接地址。' : '用于连接地址，保存后固定。'}
          rules={[{ required: true, message: '请输入标识' }, {
            pattern: /^[a-z0-9][a-z0-9-]{0,63}$/, message: '请输入 1–64 位小写字母、数字或短横线，首位须为字母或数字'
          }]}>
          <Input maxLength={64} readOnly={!!server} placeholder="例如 sandbox" />
        </Form.Item>
        <Form.Item name="description" label="说明"><Input.TextArea rows={2} maxLength={1024} /></Form.Item>
        <Form.Item {...choiceGroupLabel} name="toolNames" label="暴露工具" extra="调用方仍需拥有所选工具的调用权限。"
          rules={[{ type: 'array', max: 100, message: '每个 Server 最多选择 100 个工具' }]}>
          <Checkbox.Group {...{ role: 'group' }} aria-label="暴露工具">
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
