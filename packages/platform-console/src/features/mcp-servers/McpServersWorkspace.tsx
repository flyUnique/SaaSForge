import { CopyableText } from '../../shared/design/CopyableText';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { CloseOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Space, Spin, Tag, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { usePermission } from '../permissions/usePermission';
import { ApiError } from '../../shared/api/httpClient';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { deleteMcpServer, listMcpServers, listMcpTools, mcpServerUrl, updateMcpServer } from '../../shared/api/mcpServerApi';
import type { McpRegisteredTool, McpServer } from '../../shared/api/mcpServerApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import { findMcpServerPage } from './findMcpServerPage';
import { McpServerEditor } from './McpServerEditor';

export function McpServersWorkspace() {
  const canManage = usePermission(['mcp:server:manage']);
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const [tab, setTab] = useState('servers');
  const [toolFilter, setToolFilter] = useState<string>();
  const [loadedPage, setLoadedPage] = useState<{ queryKey: string; result: PageResult<McpServer> }>();
  const [serverLoading, setServerLoading] = useState(true);
  const [tools, setTools] = useState<McpRegisteredTool[]>();
  const [editing, setEditing] = useState<{ server?: McpServer }>();
  const editorTrigger = useRef<HTMLElement | null>(null);
  const creation = useRef<{ id: string; page?: PageResult<McpServer> }>();
  const createdEdit = useRef<HTMLButtonElement>(null);
  const [schema, setSchema] = useState<{ tool: McpRegisteredTool; trigger: HTMLElement }>();
  const [feedbackWarning, setFeedbackWarning] = useState<string>();
  const [serverError, setServerError] = useState<string>();
  const [toolError, setToolError] = useState<string>();
  const [serverReload, reloadServers] = useState(0);
  const refreshButton = useRef<HTMLButtonElement>(null);
  const clearFilterButton = useRef<HTMLButtonElement>(null);
  const focusUsageFilter = useRef(false);
  const [toolReload, reloadTools] = useState(0);
  const { pageQuery, setPage: setPageNo, onTablePageChange } = usePaginationState();
  const queryKey = `${pageQuery.pageNo}:${pageQuery.pageSize}:${toolFilter ?? ''}`;
  const page = loadedPage?.queryKey === queryKey ? loadedPage.result : undefined;

  useEffect(() => {
    if (tab !== 'servers') return;
    const request = new AbortController();
    setServerLoading(true);
    setServerError(undefined);
    const target = creation.current;
    async function loadPage() {
      if (!target) return listMcpServers({ ...pageQuery, toolName: toolFilter }, request.signal);
      if (target.page?.pageSize === pageQuery.pageSize) return target.page;
      const match = await findMcpServerPage(server => server.id === target.id, pageQuery.pageSize, request.signal);
      return match.page;
    }
    void loadPage().then(result => {
      if (request.signal.aborted) return;
      if (target && result.pageNo !== pageQuery.pageNo) {
        target.page = result;
        setPageNo(result.pageNo);
        return;
      }
      if (target && !result.items.some(server => server.id === target.id)) {
        creation.current = undefined;
        setFeedbackWarning('已创建 Server，列表中暂未找到新记录，请刷新核对。');
      }
      const lastPage = Math.max(1, result.totalPages);
      if (pageQuery.pageNo > lastPage) {
        setPageNo(lastPage);
        return;
      }
      setLoadedPage({ queryKey, result });
    }).catch(failure => {
      if (!request.signal.aborted) setServerError(loadError(failure, 'Server 列表'));
    }).finally(() => {
      if (!request.signal.aborted) setServerLoading(false);
    });
    return () => request.abort();
  }, [pageQuery, queryKey, serverReload, setPageNo, tab, toolFilter]);

  useEffect(() => {
    const edit = createdEdit.current;
    if (serverLoading || !page || !creation.current || !edit) return;
    creation.current = undefined;
    // A keyboard retry can leave focus on the containing tab panel. Respect a move to another control.
    const active = document.activeElement;
    if (active?.contains(edit) || active === editorTrigger.current || active === refreshButton.current) edit.focus();
  }, [page, serverLoading]);

  useEffect(() => {
    const request = new AbortController();
    setTools(undefined);
    setToolError(undefined);
    void listMcpTools(request.signal).then(result => {
      if (!request.signal.aborted) setTools(result);
    }).catch(failure => {
      if (!request.signal.aborted) setToolError(loadError(failure, '工具目录'));
    });
    return () => request.abort();
  }, [toolReload]);

  useEffect(() => {
    if (tab !== 'servers' || !focusUsageFilter.current) return;
    // rc-tabs reveals the previously hidden pane after the active key changes.
    const frame = window.requestAnimationFrame(() => {
      focusUsageFilter.current = false;
      clearFilterButton.current?.focus();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [tab, toolFilter]);

  function showToolUsage(toolName?: string) {
    if (toolName) creation.current = undefined;
    focusUsageFilter.current = Boolean(toolName);
    if (pageQuery.pageNo !== 1) setPageNo(1);
    setToolFilter(toolName);
    setTab('servers');
  }

  function refreshAfterFailure(failure: unknown, action: string, name: string) {
    if (failure instanceof ApiError && (failure.status === 404 || failure.status === 409)) {
      setFeedbackWarning('此 Server 已变更，请从刷新后的列表重新选择。');
    } else if (!isMutationRejected(failure)) {
      setFeedbackWarning(`未能确认${action}「${name}」的结果，请核对刷新后的列表。`);
    } else {
      throw failure;
    }
    reloadServers(value => value + 1);
  }

  function changeAvailability(server: McpServer) {
    const { id, version, name, description, toolNames } = server;
    const enabled = !server.enabled;
    const action = enabled ? '启用' : '停用';
    void confirm({
      title: `${action} Server「${name}」？`,
      content: enabled ? '启用后，客户端可通过连接地址调用自己有权限使用的已选工具。'
        : '停用后，客户端将无法通过此地址发起新的调用。',
      okText: `确认${action}`,
      danger: !enabled,
      returnFocusTo: () => refreshButton.current,
      onConfirm: async () => {
        try {
          await updateMcpServer(id, { version, name, description, toolNames, enabled });
        } catch (failure) {
          refreshAfterFailure(failure, action, name);
          return;
        }
        setFeedbackWarning(undefined);
        void message.success(`已${action} Server「${name}」`);
        reloadServers(value => value + 1);
      }
    });
  }

  function openEditor(trigger: HTMLElement, server?: McpServer) {
    setFeedbackWarning(undefined);
    editorTrigger.current = trigger;
    setEditing(server ? { server } : {});
  }

  function reloadAfterRemoval() {
    // Drop the obsolete opener before the closing overlay restores focus.
    setLoadedPage(undefined);
    if (page?.items.length === 1 && pageQuery.pageNo > 1) setPageNo(pageQuery.pageNo - 1);
    else reloadServers(value => value + 1);
  }

  function remove(server: McpServer) {
    void confirm({ title: `移除 ${server.name}？`, content: '此 Server 的连接地址与工具配置将被移除。',
      okText: '移除', cancelText: '取消', danger: true, returnFocusTo: () => refreshButton.current,
      onConfirm: async () => {
        try {
          await deleteMcpServer(server.id, server.version);
        } catch (failure) {
          refreshAfterFailure(failure, '移除', server.name);
          setLoadedPage(undefined);
          return;
        }
        setFeedbackWarning(undefined);
        void message.success(`已移除 ${server.name}`);
        reloadAfterRemoval();
      } });
  }

  return <>
    <ConsoleTabs tabListLabel="MCP 服务管理" activeKey={tab} onChange={setTab} items={[
      { key: 'servers', label: 'Server 管理', children: <Space direction="vertical" style={{ width: '100%' }}>
        <Space wrap>
          {canManage && <Button type="primary" aria-label="新建 Server" icon={<PlusOutlined aria-hidden />} disabled={!tools}
            onClick={event => openEditor(event.currentTarget)}>新建 Server</Button>}
          <Button ref={refreshButton} icon={<ReloadOutlined aria-hidden />} onClick={() => reloadServers(value => value + 1)}>刷新 Server</Button>
          {toolFilter && <Tag>包含 {toolFilter}
            <Button ref={clearFilterButton} size="small" type="text" aria-label={`清除工具筛选 ${toolFilter}`}
              icon={<CloseOutlined aria-hidden />} onClick={() => {
                showToolUsage();
                refreshButton.current?.focus();
              }} />
          </Tag>}
        </Space>
        {feedbackWarning && <Alert type="warning" showIcon message={feedbackWarning} closable onClose={() => setFeedbackWarning(undefined)} />}
        {toolError && canManage && <Alert type="warning" showIcon message={toolError}
          action={<Button size="small" onClick={() => reloadTools(value => value + 1)}>重新加载工具</Button>} />}
        {serverError ? <Alert type="error" showIcon message={serverError}
          action={<Button size="small" onClick={() => reloadServers(value => value + 1)}>重试</Button>} />
          : <ResponsiveTable<McpServer> recordLayout={{ title: 'name', status: 'status', actions: ['action'] }} rowKey="id" size="small" scroll={{ x: 880 }} loading={serverLoading || !page}
            dataSource={page?.items ?? []} locale={{ emptyText: !page ? null : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={toolFilter ? '没有 Server 选用该工具' : '暂无自定义 Server'} /> }}
            pagination={page && { current: pageQuery.pageNo, pageSize: pageQuery.pageSize, total: page.total,
              showSizeChanger: true, pageSizeOptions: [10, 20, 50, 100], onChange: onTablePageChange }}
            columns={[
              { title: '名称', key: 'name', width: 192, render: (_, server) => <Space direction="vertical" size={0}>
                <Typography.Text strong>{server.name}</Typography.Text>
                <Typography.Text type="secondary">{server.code}</Typography.Text>
                {server.description && <Typography.Text type="secondary">{server.description}</Typography.Text>}
              </Space> },
              { title: '状态', key: 'status', width: 86, render: (_, server) =>
                <Tag color={server.enabled ? 'success' : 'default'}>{server.enabled ? '已启用' : '已停用'}</Tag> },
              { title: '暴露工具', key: 'tools', width: 235, render: (_, server) => server.toolNames.length
                ? <Space wrap size={[4, 4]}>{server.toolNames.map(name => <Tag key={name}>{name}</Tag>)}</Space>
                : <Typography.Text type="secondary">未选择工具</Typography.Text> },
              { title: '连接地址', key: 'url', render: (_, server) => <CopyableText style={{ overflowWrap: 'anywhere' }}
                value={mcpServerUrl(server)} label={`${server.name}的连接地址`} copyLabel="复制连接地址" /> },
              ...(canManage ? [{ title: '操作', key: 'action', width: 192, render: (_: unknown, server: McpServer) => <Space size={0}>
                <Button type="link" aria-label={`编辑${server.name}`}
                  ref={server.id === creation.current?.id ? createdEdit : undefined}
                  onClick={event => openEditor(event.currentTarget, server)}>编辑</Button>
                <Button type="link" danger={server.enabled} aria-label={`${server.enabled ? '停用' : '启用'} Server ${server.name}`}
                  onClick={() => changeAvailability(server)}>{server.enabled ? '停用' : '启用'}</Button>
                {!server.enabled && <Button type="link" danger aria-label={`移除${server.name}`}
                  onClick={() => remove(server)}>移除</Button>}
              </Space>
              }] : [])
            ]} />}
      </Space> },
      { key: 'tools', label: '工具目录', children: <Space direction="vertical" style={{ width: '100%' }}>
        <Button icon={<ReloadOutlined aria-hidden />} onClick={() => reloadTools(value => value + 1)}>刷新工具</Button>
        {toolError ? <Alert type="error" showIcon message={toolError}
          action={<Button size="small" onClick={() => reloadTools(value => value + 1)}>重试</Button>} />
          : tools ? <ResponsiveTable<McpRegisteredTool> recordLayout={{ title: 'name', fields: ['permissionCode', 'authentication'] }} size="small" rowKey="name" dataSource={tools} scroll={{ x: 690 }}
            pagination={{ pageSize: 20, hideOnSinglePage: true }} locale={{ emptyText: '当前没有已注册的本地工具' }}
            columns={[
              { title: '工具', key: 'name', render: (_, tool) => <Space direction="vertical" size={0}>
                <Typography.Text strong>{tool.title || tool.name}</Typography.Text>
                {tool.title && <Typography.Text type="secondary">{tool.name}</Typography.Text>}
                {tool.description && <Typography.Text type="secondary">{tool.description}</Typography.Text>}
              </Space> },
              { title: '调用权限', dataIndex: 'permissionCode', width: 170 },
              { title: '认证方式', key: 'authentication', width: 160, render: (_, tool) => tool.authenticationMethods
                .map(method => <Tag key={method}>{method === 'API_KEY' ? 'API Key' : 'Bearer'}</Tag>) },
              { title: '操作', key: 'actions', width: 204, render: (_, tool) => <Space size={0}>
                <Button type="link" aria-label={`查看 ${tool.name} 参数结构`}
                  onClick={event => setSchema({ tool, trigger: event.currentTarget })}>参数结构</Button>
                <Button type="link" aria-label={`查看 ${tool.name} 使用情况`}
                  onClick={() => showToolUsage(tool.name)}>使用情况</Button>
              </Space> }
            ]} /> : <Spin tip="正在读取工具目录"><div style={{ minHeight: 96 }} /></Spin>}
      </Space> }
    ]} />
    {editing && canManage && <McpServerEditor server={editing.server} tools={tools}
      pageSize={pageQuery.pageSize} returnFocusTo={() => editorTrigger.current} onClose={refresh => {
        setEditing(undefined);
        if (refresh) {
          editorTrigger.current = refreshButton.current;
          setFeedbackWarning('请核对刷新后的列表，再继续操作。');
          reloadServers(value => value + 1);
        }
      }} onSaved={(saved, matchedPage) => {
        setEditing(undefined);
        if (matchedPage) setFeedbackWarning(`未收到保存回执。已找到与输入一致的配置「${saved.name}」，请核对。`);
        else void message.success(`已保存 ${saved.name}`);
        if (editing.server && toolFilter && !saved.toolNames.includes(toolFilter)) {
          editorTrigger.current = refreshButton.current;
          reloadAfterRemoval();
        } else {
          if (!editing.server) {
            creation.current = { id: saved.id, page: matchedPage };
            setLoadedPage(undefined);
            showToolUsage();
          }
          reloadServers(value => value + 1);
        }
      }} />}
    {schema && <DetailDrawer open title={schema.tool.title ?? schema.tool.name} width={600}
      returnFocusTo={() => schema.trigger} closable={{ 'aria-label': '关闭参数结构' }} onClose={() => setSchema(undefined)}>
      <Space direction="vertical" style={{ width: '100%' }}>
        <Typography.Title level={5}>输入 JSON Schema</Typography.Title>
        <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(schema.tool.inputSchema, null, 2)}</pre>
        <Typography.Title level={5}>输出 JSON Schema</Typography.Title>
        <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(schema.tool.outputSchema, null, 2)}</pre>
      </Space>
    </DetailDrawer>}
  </>;
}

function loadError(failure: unknown, label: string) {
  return failure instanceof ApiError && failure.status === 403 ? `当前账号没有权限查看${label}。` : `${label}加载失败。`;
}
