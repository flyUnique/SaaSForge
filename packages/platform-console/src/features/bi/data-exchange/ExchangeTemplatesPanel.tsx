import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Card, Form, Input, Modal, Select, Space, Tag } from 'antd';
import { useEffect, useState } from 'react';
import { createExchangeTemplate, exchangeMetadataScope, listExchangeTemplates, setExchangeTemplateEnabled } from '../../../shared/api/exchangeTemplateApi';
import type { ExchangeTemplate } from '../../../shared/api/exchangeTemplateApi';
import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import { usePermission } from '../../permissions/usePermission';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { useExchangeWorkspaceNavigation } from './ExchangeWorkspaceNavigation';
import { ExchangeTemplateDrawer } from './ExchangeTemplateDrawer';

export function ExchangeTemplatesPanel() {
  const workspaceNavigation = useExchangeWorkspaceNavigation();
  const [page, setPage] = useState(Number(workspaceNavigation?.params.get('templatePage')) || 1);
  const [refresh, setRefresh] = useState(0);
  const [items, setItems] = useState<ExchangeTemplate[]>([]);
  const [total, setTotal] = useState(0);
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [keyword, setKeyword] = useState(workspaceNavigation?.params.get('templateKeyword') ?? '');
  const [search, setSearch] = useState(workspaceNavigation?.params.get('templateKeyword') ?? '');
  const [createOpen, setCreateOpen] = useState(false);
  const [selected, setSelected] = useState<ExchangeTemplate>();
  const [form] = Form.useForm<Pick<ExchangeTemplate, 'templateCode' | 'direction' | 'metadataScope'>>();
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const canCreate = usePermission(['data-exchange:template:create']);
  const canDisable = usePermission(['data-exchange:template:disable']);
  const confirm = useConfirmAction();
  const editor = useEditorInteraction({ open: createOpen, onClose: () => setCreateOpen(false) });
  useEffect(() => {
    let active = true;
    setLoading(true); setItems([]); setError(undefined);
    void listExchangeTemplates({ pageNo: page, pageSize: 20, keyword }).then(result => {
      if (active) { setItems(result.items); setTotal(result.total); }
    }).catch(() => { if (active) setError('导入导出模板加载失败'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [page, refresh, keyword]);
  async function create() {
    await editor.submit(async current => {
      try {
        const input = await form.validateFields();
        const result = await createExchangeTemplate(input);
        if (!current()) return;
        editor.markClean(); setCreateOpen(false); setSelected(result); setRefresh(value => value + 1);
      } catch (caught) { if (current() && caught instanceof Error) editor.setError(caught.message); else throw caught; }
    }, form);
  }
  function toggle(item: ExchangeTemplate) {
    void lock.run(async () => {
      const current = requests.begin('toggle');
      if (!item.enabled || await confirm({ title: `停用模板 ${item.templateCode}？`, content: '停用后不能创建新导入导出任务。', okText: '停用', danger: true })) {
        try { await setExchangeTemplateEnabled(item.id, !item.enabled); if (current()) setRefresh(value => value + 1); }
        catch (caught) { if (current()) setError(caught instanceof Error ? caught.message : '模板状态更新失败'); }
      }
    });
  }
  return <Card size="small" role="region" aria-label="导入导出模板" extra={canCreate && <Button type="primary" onClick={() => { form.resetFields(); setCreateOpen(true); }}>新增模板</Button>}>
    <Space wrap style={{ marginBottom: 16 }}><Input.Search aria-label="模板编码筛选" value={search} allowClear placeholder="搜索模板编码" onChange={event => setSearch(event.target.value)}
      onSearch={() => { setKeyword(search.trim()); setPage(1); workspaceNavigation?.updateList({ tab: 'templates', templatePage: 1, templateKeyword: search.trim() }); }} /><Button onClick={() => { setSearch(''); setKeyword(''); setPage(1); workspaceNavigation?.updateList({ tab: 'templates', templatePage: 1, templateKeyword: '' }); }}>重置</Button></Space>
    {error && <Alert type="error" message={error} action={<Button onClick={() => setRefresh(value => value + 1)}>重试</Button>} />}
    <ResponsiveTable
      recordLayout={{ title: 'templateCode', status: 'state' }}
      size="small" scroll={{ x: 'max-content' }} rowKey="id" loading={loading} dataSource={items} pagination={{ current: page, pageSize: 20, total, showSizeChanger: false, onChange: next => { setPage(next); workspaceNavigation?.updateList({ tab: 'templates', templatePage: next, templateKeyword: keyword }); } }} columns={[
      { title: '模板编码', dataIndex: 'templateCode' },
      { title: '用途', key: 'use', render: (_, item) => item.direction === 'IMPORT' ? '导入' : '导出' },
      { title: '范围', key: 'scope', render: (_, item) => item.metadataScope === 'APP' ? 'App共享' : '当前租户' },
      { title: '状态', key: 'state', render: (_, item) => <Tag>{item.enabled ? '已启用' : '已停用'}</Tag> },
      { title: '当前发布版本', key: 'live', render: (_, item) => item.currentPublishedVersionId ?? '未发布' },
      { title: '操作', key: 'actions', render: (_, item) => <Space wrap><Button aria-label={`管理模板 ${item.templateCode}`} onClick={() => setSelected(item)}>管理</Button>
        <MetadataVersionsAction identity={{ resourceType: 'EXCHANGE_TEMPLATE', resourceKey: item.id, scope: exchangeMetadataScope(item.metadataScope) }} onPublished={() => setRefresh(value => value + 1)} />
        {canDisable && <Button disabled={lock.pending} danger={item.enabled} onClick={() => toggle(item)}>{item.enabled ? '停用' : '启用'}</Button>}</Space> }
    ]} />
    <Modal aria-label="新增交换模板" title="新增交换模板" open={createOpen} onCancel={() => void editor.close()} maskClosable={!editor.pending} closable={!editor.pending} keyboard={!editor.pending}
      footer={<Space><Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button><Button type="primary" loading={editor.pending} onClick={() => void create()}>创建模板</Button></Space>}>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form form={form} layout="vertical" initialValues={{ templateCode: '', direction: 'EXPORT', metadataScope: 'TENANT' }} onValuesChange={editor.markDirty} scrollToFirstError={{ focus: true }}>
        <Form.Item name="templateCode" label="模板编码" rules={[{ required: true, whitespace: true, message: '请输入模板编码' }]}><Input aria-label="模板编码" disabled={editor.pending} /></Form.Item>
        <Form.Item name="direction" label="用途"><Select aria-label="模板用途" disabled={editor.pending} options={[{ value: 'EXPORT', label: '导出' }, { value: 'IMPORT', label: '导入' }]} /></Form.Item>
        <Form.Item name="metadataScope" label="范围" extra="App共享模板由超级管理员维护。"><Select aria-label="模板范围" disabled={editor.pending} options={[{ value: 'TENANT', label: '当前租户' }, { value: 'APP', label: 'App共享' }]} /></Form.Item>
      </Form>
    </Modal>
    {selected && <ExchangeTemplateDrawer key={selected.id} template={selected} onClose={() => setSelected(undefined)} onOpenWorkspace={workspaceNavigation ? versionId => workspaceNavigation.open('template', selected, versionId) : undefined} onChanged={() => setRefresh(value => value + 1)} />}
  </Card>;
}
