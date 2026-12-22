import { useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { Alert, Button, Card, ConfigProvider, Select, Space, Typography } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { DesignProvider } from '../../packages/platform-console/src/shared/design/DesignProvider';
import { FileParseToolDebugDrawer } from '../../packages/platform-console/src/features/file-parsing/tool-debug/FileParseToolDebugDrawer';
import { createToolDebugFixtureTransport, fixtureTool, type ToolDebugFixtureScenario } from '../../packages/platform-console/src/features/file-parsing/tool-debug/toolDebugFixtureTransport';

function Prototype() {
  const [kind, setKind] = useState<'FILE' | 'JSON' | 'EXPRESSION'>('JSON');
  const [scenario, setScenario] = useState<ToolDebugFixtureScenario>('SUCCEEDED');
  const [open, setOpen] = useState(false);
  const [revision, setRevision] = useState(0);
  const tool = useMemo(() => fixtureTool(kind), [kind]);
  const api = useMemo(() => createToolDebugFixtureTransport(tool, kind, scenario), [tool, kind, scenario]);
  return <ConfigProvider locale={zhCN}><DesignProvider><main style={{ padding: 24, maxWidth: 960, margin: '0 auto', minWidth: 0 }}>
    <Typography.Title level={2}>单工具在线调试</Typography.Title>
    <Alert type="warning" showIcon message="可运行交互原型 · 全部数据为显式 fixture" description="复用正式调试 Drawer 与 Schema/JSON 编辑器。此页面不调用后端或 OCR/AI 供应商。" />
    <Card style={{ marginTop: 20 }} title="选择原型场景"><Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Typography.Text>切换输入和结果后点击在线调试。FILE 场景选择任意小型图片或 PDF，上传结果也是样例数据。</Typography.Text>
      <Select aria-label="原型输入类型" style={{ width: '100%' }} value={kind} options={[{ value: 'FILE', label: '文件工具 · PDF 页面渲染' }, { value: 'JSON', label: 'JSON 工具 · 候选清理' }, { value: 'EXPRESSION', label: '表达式 · 定义与变量' }]} onChange={setKind} />
      <Select aria-label="原型结果场景" style={{ width: '100%' }} value={scenario} options={[{ value: 'SUCCEEDED', label: '执行成功' }, { value: 'VALIDATION', label: '参数错误（保留输入）' }, { value: 'FAILED', label: '执行失败' }, { value: 'WAITING_RESOURCE', label: '等待资源' }, { value: 'UNKNOWN', label: '结果未知（不自动重发）' }]} onChange={setScenario} />
      <Button type="primary" onClick={() => { setRevision(value => value + 1); setOpen(true); }}>在线调试 {tool.descriptor.code}@{tool.descriptor.version}</Button>
    </Space></Card>
    {open && <FileParseToolDebugDrawer identity={`fixture-${revision}`} tool={tool} api={api} canExecute canRead onClose={() => setOpen(false)} fixtureLabel={`${kind} / ${scenario}`} />}
  </main></DesignProvider></ConfigProvider>;
}
const root = createRoot(document.getElementById('root')!);
root.render(<Prototype />);
if (import.meta.hot) import.meta.hot.dispose(() => root.unmount());
