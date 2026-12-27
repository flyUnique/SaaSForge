import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { DownOutlined, RightOutlined } from '@ant-design/icons';
import { Alert, Button, Collapse, Descriptions, Space, Tag, Tooltip, Typography } from 'antd';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import type { DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { stageLabel } from '../profile-editor/fileParseProfileEditorOptions';
import { dependencyLabels, effectLabels, targetLabels, toolPresentation, schemaFields, schemaLiteral } from './fileParseToolCatalogModel';

function ToolSchema({ title, schema }: { title: string; schema: Record<string, unknown> }) {
  return <Space direction="vertical" style={{ width: '100%' }}>
    <Typography.Paragraph type="secondary">按对象、数组项和分支展开或收起字段。摘要最多展示 8 层、200 项；完整声明见原始 Schema。</Typography.Paragraph>
    <div role="region" aria-label={`${title}字段`} style={{ overflowX: 'auto', maxWidth: '100%' }}>
      <ResponsiveTable size="small" rowKey="id" pagination={false} dataSource={schemaFields(schema)} scroll={{ x: 800 }}
        expandable={{ defaultExpandAllRows: true, indentSize: 16, expandIcon: ({ expanded, onExpand, record, expandable }) => expandable
          ? <Button type="text" size="small" style={{ padding: 0, width: 24, height: 24 }}
            aria-expanded={expanded}
            aria-label={`${expanded ? '收起' : '展开'} ${record.path === '$' ? record.name : record.path} 字段`}
            icon={expanded ? <DownOutlined /> : <RightOutlined />} onClick={event => onExpand(record, event)} />
          : <span aria-hidden="true" style={{ display: 'inline-block', width: 24 }} /> }} columns={[
        { title: '字段', dataIndex: 'name', width: 240, render: (name: string, field) => <Tooltip title={field.path}><Typography.Text style={{ overflowWrap: 'anywhere' }}>{name}</Typography.Text></Tooltip> }, { title: '类型', dataIndex: 'type', width: 100 },
        { title: '必填', dataIndex: 'required', width: 60, render: (value: boolean) => value ? '是' : '否' },
        { title: '约束', dataIndex: 'constraints', width: 240 }, { title: '说明', dataIndex: 'description', width: 160 }
      ]} />
    </div>
    <Collapse style={{ width: '100%' }} items={[{ key: 'source', label: `原始${title} Schema`, children:
      <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', margin: 0 }}>{schemaLiteral(schema)}</pre> }]} />
  </Space>;
}

export function FileParseToolDetail({ tool, onClose, returnFocusTo, onDebug }: {
  tool?: FileParseToolOption; onDebug?: (tool: FileParseToolOption) => void; onClose: () => void; returnFocusTo?: DrawerFocusReturnTarget;
}) {
  if (!tool) return null;
  const descriptor = tool.descriptor;
  const presentation = toolPresentation(tool);
  return <DetailDrawer open title={`工具详情：${descriptor.code}@${descriptor.version}`} width={980}
    styles={{ wrapper: { maxWidth: '100vw' } }} onClose={onClose} returnFocusTo={returnFocusTo} destroyOnHidden footer={<Space wrap><Button onClick={onClose}>关闭</Button>{onDebug && <Button type="primary" onClick={() => onDebug(tool)}>在线调试此版本</Button>}</Space>}>
    <Space direction="vertical" size={20} style={{ width: '100%' }}>
      <div><Typography.Title level={3} className="console-section-heading">{presentation.name}</Typography.Title><Typography.Paragraph>{presentation.description}</Typography.Paragraph></div>
      <Descriptions bordered size="small" column={1} styles={{ label: { whiteSpace: 'nowrap' } }}>
        <Descriptions.Item label="工具代码">{descriptor.code}</Descriptions.Item>
        <Descriptions.Item label="精确版本">{descriptor.version}</Descriptions.Item>
        <Descriptions.Item label="适用阶段">{descriptor.allowedStages.map(stage => stageLabel(stage)).join('、')}</Descriptions.Item>
        <Descriptions.Item label="执行目标">{descriptor.supportedTargets.map(target => targetLabels[target]).join('、')}</Descriptions.Item>
        <Descriptions.Item label="执行类型">{effectLabels[descriptor.effectClass]}</Descriptions.Item>
        <Descriptions.Item label="所需依赖"><Space wrap>{dependencyLabels(tool).map(label => <Tag key={label}>{label}</Tag>)}</Space></Descriptions.Item>
        <Descriptions.Item label="目标绑定">{tool.requiresTargetBinding ? '需要绑定原生执行目标' : '无需原生目标绑定'}</Descriptions.Item>
        <Descriptions.Item label="实现摘要"><Typography.Text style={{ overflowWrap: 'anywhere' }}>{descriptor.implementationDigest}</Typography.Text></Descriptions.Item>
      </Descriptions>
      <Alert type="info" showIcon message="依赖按工具注册声明展示；实际执行目标、配置与授权由流程预览和发布校验。" />
      <ConsoleTabs tabListLabel="工具定义" defaultActiveKey="parameters" items={[
        { key: 'parameters', label: '参数', children: <ToolSchema title="参数" schema={descriptor.parameterSchema} /> },
        { key: 'input', label: '输入', children: <ToolSchema title="输入" schema={descriptor.inputSchema} /> },
        { key: 'output', label: '输出', children: <ToolSchema title="输出" schema={descriptor.outputSchema} /> },
        { key: 'limits', label: '运行约束', children: <Descriptions bordered size="small" column={1} styles={{ label: { whiteSpace: 'nowrap' } }}>
          <Descriptions.Item label="最大输入字节">{descriptor.resourceLimits.maximumInputBytes}</Descriptions.Item>
          <Descriptions.Item label="最大输出字节">{descriptor.resourceLimits.maximumOutputBytes}</Descriptions.Item>
          <Descriptions.Item label="最大产物字节">{descriptor.resourceLimits.maximumArtifactBytes}</Descriptions.Item>
          <Descriptions.Item label="最大像素">{descriptor.resourceLimits.maximumPixels}</Descriptions.Item>
          <Descriptions.Item label="超时秒数">{descriptor.resourceLimits.timeoutSeconds}</Descriptions.Item>
          <Descriptions.Item label="最大尝试次数">{descriptor.retryContract.maximumAttempts}</Descriptions.Item>
          <Descriptions.Item label="允许重试">{descriptor.retryContract.retryableFailures.join('、') || '不重试'}</Descriptions.Item>
          <Descriptions.Item label="原生查询 / 幂等">{descriptor.retryContract.nativeQuerySupported ? '支持查询' : '不支持查询'} / {descriptor.retryContract.nativeIdempotencySupported ? '支持幂等' : '不支持幂等'}</Descriptions.Item>
          <Descriptions.Item label="重放契约">{descriptor.replayContract}</Descriptions.Item>
          <Descriptions.Item label="调试模式">{descriptor.debugSupport.map(mode => mode === 'PARSE_COMPARE' ? '解析对比' : '规则重放').join('、') || '未声明'}</Descriptions.Item>
          <Descriptions.Item label="产物角色">{descriptor.outputRoles.join('、') || '未声明'}</Descriptions.Item>
          <Descriptions.Item label="内容失败类型">{descriptor.supportedContentFailures.join('、') || '未声明'}</Descriptions.Item>
          <Descriptions.Item label="来源契约">{descriptor.provenanceContract}</Descriptions.Item>
        </Descriptions> }
      ]} />
    </Space>
  </DetailDrawer>;
}
