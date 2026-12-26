import { Alert, Button, Form, Input, InputNumber, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { FileParseGoldenAssertions } from '../../../entities/file-parsing/debugTypes';
import { serializeFileParseGoldenAssertions } from '../../../shared/api/fileParsingDebugContract';

export function emptyGoldenAssertions(): FileParseGoldenAssertions {
  return { ignoredPaths: [], decimalTolerances: {}, arrayKeys: {}, requiredPaths: [], absentPaths: [], canonicalDatePaths: [], expectedErrorCode: null, maximumDifferences: 100, expectedPageCount: null, expectedCandidateCount: null };
}
type Props = { initial: FileParseGoldenAssertions; onChange: (value: FileParseGoldenAssertions) => void; onValidityChange: (valid: boolean) => void; disabled?: boolean };
const lists = [['ignoredPaths', '忽略路径'], ['requiredPaths', '必需路径'], ['absentPaths', '禁止路径'], ['canonicalDatePaths', '日期规范化路径']] as const;
/** Edits only assertion metadata. Decimal values remain exact numeric source tokens. */
export function GoldenAssertionsEditor({ initial, onChange, onValidityChange, disabled }: Props) {
  const [value, setValue] = useState(initial);
  const [decimals, setDecimals] = useState<string[][]>(Object.entries(initial.decimalTolerances));
  const [keys, setKeys] = useState<string[][]>(Object.entries(initial.arrayKeys));
  const [error, setError] = useState<string>();
  useEffect(() => {
    try {
      for (const [rows, label] of [[decimals, '数值容差'], [keys, '数组配对键']] as const) {
        if (new Set(rows.map(row => row[0])).size !== rows.length) {
          setError(`${label}路径不能重复`);
          onValidityChange(false);
          return;
        }
      }
      const next = { ...value, decimalTolerances: Object.fromEntries(decimals), arrayKeys: Object.fromEntries(keys) };
      serializeFileParseGoldenAssertions(next);
      setError(undefined); onValidityChange(true); onChange(next);
    } catch { setError('请检查 JSON Pointer、数值容差、数组配对键与计数；无效输入不会提交。'); onValidityChange(false); }
  }, [value, decimals, keys, onChange, onValidityChange]);
  return <Form layout="vertical" component="div" disabled={disabled}>
    <Typography.Paragraph>数组默认按原顺序比较；仅显式配置配对键或数值容差时改变比较方式。路径采用 JSON Pointer，空路径代表根。</Typography.Paragraph>
    {lists.map(([field, label]) => <Form.Item key={field} label={label}>
      <Space direction="vertical" style={{ width: '100%' }}>
        {value[field].map((path, index) => <Space.Compact key={index} style={{ width: '100%' }}><Input aria-label={`${label} ${index + 1}`} value={path} onChange={event => setValue(previous => ({ ...previous, [field]: previous[field].map((item, i) => i === index ? event.target.value : item) }))} /><Button aria-label={`删除${label} ${index + 1}`} onClick={() => setValue(previous => ({ ...previous, [field]: previous[field].filter((_, i) => i !== index) }))}>删除</Button></Space.Compact>)}
        <Button onClick={() => setValue(previous => ({ ...previous, [field]: [...previous[field], ''] }))}>添加{label}</Button>
      </Space>
    </Form.Item>)}
    <Form.Item label="数值容差（仅输入明确允许的非负差值）">
      <PairRows rows={decimals} setRows={setDecimals} pathLabel="容差路径" valueLabel="容差数值" addLabel="添加数值容差" />
    </Form.Item>
    <Form.Item label="数组唯一配对键（值也是 JSON Pointer）">
      <PairRows rows={keys} setRows={setKeys} pathLabel="数组路径" valueLabel="唯一键路径" addLabel="添加数组配对键" />
    </Form.Item>
    <Form.Item label="预期错误码"><Input aria-label="预期错误码" value={value.expectedErrorCode ?? ''} onChange={event => setValue(previous => ({ ...previous, expectedErrorCode: event.target.value || null }))} /></Form.Item>
    <Space wrap align="start">
      <Form.Item label="预期页数"><InputNumber aria-label="预期页数" min={0} precision={0} value={value.expectedPageCount} onChange={count => setValue(previous => ({ ...previous, expectedPageCount: count }))} /></Form.Item>
      <Form.Item label="预期候选数"><InputNumber aria-label="预期候选数" min={0} precision={0} value={value.expectedCandidateCount} onChange={count => setValue(previous => ({ ...previous, expectedCandidateCount: count }))} /></Form.Item>
      <Form.Item label="最多展示差异"><InputNumber aria-label="最多展示差异" min={1} max={1000} precision={0} value={value.maximumDifferences} onChange={count => setValue(previous => ({ ...previous, maximumDifferences: count ?? 0 }))} /></Form.Item>
    </Space>
    {error && <Alert type="error" showIcon message={error} />}
  </Form>;
}
function PairRows({ rows, setRows, pathLabel, valueLabel, addLabel }: { rows: string[][]; setRows: (rows: string[][]) => void; pathLabel: string; valueLabel: string; addLabel: string }) {
  return <Space direction="vertical" style={{ width: '100%' }}>
    {rows.map(([path, value], index) => <Space wrap key={index}>
      <Input aria-label={`${pathLabel} ${index + 1}`} value={path} onChange={event => setRows(rows.map((row, i) => i === index ? [event.target.value, value] : row))} />
      <Input aria-label={`${valueLabel} ${index + 1}`} value={value} onChange={event => setRows(rows.map((row, i) => i === index ? [path, event.target.value] : row))} />
      <Button aria-label={`删除${pathLabel} ${index + 1}`} onClick={() => setRows(rows.filter((_, i) => i !== index))}>删除</Button>
    </Space>)}
    <Button onClick={() => setRows([...rows, ['', '']])}>{addLabel}</Button>
  </Space>;
}
