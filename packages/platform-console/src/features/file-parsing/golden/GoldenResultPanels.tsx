import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Collapse, Descriptions, Empty, Select, Space, Tag, Typography } from 'antd';
import { useState } from 'react';
import type { FileParseDebugDiff, FileParseDebugSide, FileParseDiagnosticEntry, FileParseGoldenComparison } from '../../../entities/file-parsing/debugTypes';
import { DiagnosticProof, DiagnosticValueState } from '../diagnostics/FileParseDiagnostics';
import { GoldenDifferenceValue } from './GoldenDifferenceValue';

type ComparisonKind = Exclude<keyof FileParseDebugDiff, 'schemaVersion'>;
type ComparisonProps = {
  value?: FileParseDebugDiff;
  side?: FileParseDebugSide;
  onDirectionChange?: () => void;
  onLocate?: (kind: ComparisonKind, path: string) => void;
};
export function GoldenComparisonPanel({ value, side, onDirectionChange, onLocate }: ComparisonProps) {
  const [kind, setKind] = useState<ComparisonKind>(side === 'BASELINE' ? 'baselineGolden' : 'candidateGolden');
  const comparison: FileParseGoldenComparison | undefined = value?.[kind];
  return <Space direction="vertical" className="golden-full-width" size="middle">
    <Select aria-label="比较方向" style={{ width: '100%' }} value={kind} onChange={next => { setKind(next); onDirectionChange?.(); }} options={[{ value: 'candidateGolden', label: '候选与 Golden 预期' }, { value: 'baselineGolden', label: '基线与 Golden 预期' }, { value: 'baselineCandidate', label: '基线与候选' }]} />
    {!comparison ? <Empty description="此运行没有该比较结果" /> : <>
      <Space><Tag color={comparison.status === 'PASS' ? 'green' : comparison.status === 'FAIL' ? 'gold' : 'red'}>{comparison.status}</Tag>{comparison.errorCode && <Typography.Text type="danger">{comparison.errorCode}</Typography.Text>}</Space>
      {comparison.truncated && <Alert type="warning" message="差异已截断，仅展示服务端实际采集的内容" />}
      <ResponsiveTable key={kind} rowKey="key" dataSource={comparison.differences.map((item, index) => ({ ...item, key: `${item.path}:${item.reason}:${index}` }))} pagination={{ pageSize: 20, showSizeChanger: false }} size="small" scroll={{ x: 500 }} columns={[
        { title: '字段路径', dataIndex: 'path', render: (path: string) => onLocate ? <Button type="link" aria-label={`定位差异字段 ${path || '(根)'}`} onClick={() => onLocate(kind, path)}>{path || '(根)'}</Button> : <Typography.Text code>{path || '(根)'}</Typography.Text> },
        { title: '原因', dataIndex: 'reason' },
        { title: '预期', dataIndex: 'expected', render: (node: FileParseGoldenComparison['differences'][number]['expected'], difference: FileParseGoldenComparison['differences'][number]) => <GoldenDifferenceValue kind={difference.expectedKind} value={node} /> },
        { title: '实际', dataIndex: 'actual', render: (node: FileParseGoldenComparison['differences'][number]['actual'], difference: FileParseGoldenComparison['differences'][number]) => <GoldenDifferenceValue kind={difference.actualKind} value={node} /> }
      ]} />
    </>}
  </Space>;
}
export function GoldenSourcePanel({ entry, onLocate }: { entry?: FileParseDiagnosticEntry; onLocate: () => void }) {
  if (!entry) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="选择一条有权限读取的诊断查看来源" />;
  return <Space direction="vertical" className="golden-full-width" size="middle">
    <DiagnosticValueState entry={entry} />
    {entry.geometry.unlocatableReason && <Alert type="warning" message={`证据不可定位：${entry.geometry.unlocatableReason}`} />}
    <Descriptions size="small" column={1} items={[
      { key: 'target', label: '提取目标', children: entry.target },
      { key: 'root', label: '结果范围', children: entry.rootCode ?? '普通阶段' },
      { key: 'location', label: '执行位置', children: entry.location },
      { key: 'state', label: '实际状态', children: `${entry.state} · ${entry.reason}` },
      { key: 'source', label: '原始来源', children: `${entry.geometry.artifactId} · ${entry.geometry.pageIndex === null ? '未提供原页索引' : `第 ${entry.geometry.pageIndex + 1} 页`}` },
      { key: 'chain', label: '派生处理', children: entry.geometry.chain.length ? entry.geometry.chain.map(step => step.kind).join(' → ') : '未记录派生步骤' }
    ]} />
    <Button onClick={onLocate}>定位原文</Button>
    <Collapse items={[{ key: 'proof', label: '完整规则、坐标与派生证明', children: <DiagnosticProof entry={entry} /> }]} />
  </Space>;
}
