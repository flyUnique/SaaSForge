import { FilterPanel } from '../../../shared/design/FilterPanel';
import { ConsolePageHeader } from '../../../shared/design/ConsolePageHeader';
import { useDrawerFocusReturn } from '../../../shared/hooks/useDrawerFocusReturn';
import { useState } from 'react';
import { Button, Form, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ReloadOutlined } from '@ant-design/icons';
import { fileParseStageCodes } from '../../../entities/file-parsing/types';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { stageLabel } from '../profile-editor/fileParseProfileEditorOptions';
import { capabilityLabels, dependencyLabels, toolPresentation } from './fileParseToolCatalogModel';
import { usePermission } from '../../permissions/usePermission';
import { FileParseToolDebugDrawer } from '../tool-debug/FileParseToolDebugDrawer';
import { FileParseToolDetail } from './FileParseToolDetail';
import { useFileParseToolCatalog, type ToolCatalogFilters } from './useFileParseToolCatalog';

export function FileParseToolCatalog({ identity }: { identity: string }) {
  const catalog = useFileParseToolCatalog(identity);
  const canExecute = usePermission(['file-parsing:tool-debug:execute']);
  const canRead = usePermission(['file-parsing:tool-debug:read']);
  const [debug, setDebug] = useState<{ identity: string; tool: FileParseToolOption }>();
  const [form] = Form.useForm<ToolCatalogFilters>();
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(catalog.selected || debug?.identity === identity));
  const columns: ColumnsType<FileParseToolOption & { id: string }> = [
    { title: '工具 / 用途', key: 'purpose', width: 320, render: (_, tool) => {
      const presentation = toolPresentation(tool);
      return <Space direction="vertical" size={2} style={{ maxWidth: 320 }}><Typography.Text strong>{presentation.name}</Typography.Text>
        <Typography.Text type="secondary">{presentation.description}</Typography.Text>{presentation.name !== tool.descriptor.code && <Typography.Text code>{tool.descriptor.code}</Typography.Text>}</Space>;
    } },
    { title: '版本', key: 'version', width: 90, render: (_, tool) => tool.descriptor.version },
    { title: '适用阶段', key: 'stages', width: 240, render: (_, tool) => <Space wrap>{tool.descriptor.allowedStages.map(stage => <Tag key={stage}>{stageLabel(stage)}</Tag>)}</Space> },
    { title: '所需依赖', key: 'dependencies', width: 230, render: (_, tool) => <Space wrap>{dependencyLabels(tool).map(label => <Tag key={label}>{label}</Tag>)}</Space> },
    { title: '操作', key: 'actions', width: 180, fixed: 'right', render: (_, tool) => <Space><Button aria-label={`查看 ${tool.descriptor.code}@${tool.descriptor.version}`} onClick={event => {
      captureOpener(event.currentTarget); catalog.select(tool);
    }}>查看</Button><Button aria-label={`调试 ${tool.descriptor.code}@${tool.descriptor.version}`} onClick={event => { captureOpener(event.currentTarget); setDebug({ identity, tool }); }}>调试</Button></Space> }
  ];
  function resetFilters() {
    form.resetFields();
    catalog.applyFilters({});
  }

  return <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
    <ConsolePageHeader title="文件解析工具目录" description="服务端通过代码注册工具。目录展示用途、精确版本、适用阶段、参数与执行依赖。实际可执行性在流程预览和发布时校验。"
      primaryAction={<Button aria-label="刷新目录" icon={<ReloadOutlined />} onClick={catalog.reload}>刷新目录</Button>} />
    <FilterPanel applied={{
      阶段: catalog.filters.stageCode && stageLabel(catalog.filters.stageCode),
      依赖: catalog.filters.capability && capabilityLabels[catalog.filters.capability]
    }} onClear={resetFilters}><Form form={form} layout="inline" onFinish={catalog.applyFilters} style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
      <Form.Item name="stageCode" label="适用阶段" style={{ margin: 0, minWidth: 0, flex: '0 1 280px' }}>
        <Select allowClear showSearch optionFilterProp="label" placeholder="全部阶段" style={{ width: '100%' }} notFoundContent="暂无阶段"
          options={fileParseStageCodes.map(code => ({ value: code, label: stageLabel(code) }))} />
      </Form.Item>
      <Form.Item name="capability" label="所需依赖" style={{ margin: 0, minWidth: 0, flex: '0 1 280px' }}>
        <Select allowClear showSearch optionFilterProp="label" placeholder="全部依赖" style={{ width: '100%' }} notFoundContent="暂无依赖"
          options={Object.entries(capabilityLabels).map(([value, label]) => ({ value, label }))} />
      </Form.Item>
      <Space wrap><Button type="primary" htmlType="submit" aria-label="查询">查询</Button><Button aria-label="重置" onClick={resetFilters}>重置</Button></Space>
    </Form></FilterPanel>
    <DataTableShell
      recordLayout={{ title: 'purpose', fields: ['version', 'stages'] }}
      ariaLabel="文件解析工具列表" columns={columns}
      loading={catalog.loading} error={catalog.error} onRetry={catalog.reload}
      emptyText={catalog.filters.stageCode || catalog.filters.capability ? '当前筛选没有匹配的工具' : '暂无已注册工具'}
      dataSource={(catalog.data?.items ?? []).map(tool => ({ ...tool, id: `${tool.descriptor.code}@${tool.descriptor.version}` }))}
      pagination={{ pageNo: catalog.pageNo, pageSize: catalog.pageSize, total: catalog.data?.total ?? 0, onChange: catalog.onPageChange }} />
    <FileParseToolDetail tool={catalog.selected} onDebug={tool => { catalog.select(undefined); setDebug({ identity, tool }); }} onClose={() => catalog.select(undefined)} returnFocusTo={returnFocusTo} />
    {debug?.identity === identity && <FileParseToolDebugDrawer tool={debug.tool} identity={identity} canExecute={canExecute} canRead={canRead} onClose={() => setDebug(undefined)} returnFocusTo={returnFocusTo} />}
  </Space>;
}
