import { Alert, Button, Form, Input, InputNumber, Space, Typography } from 'antd';
import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import type { FileParseGoldenAssertions } from '../../../entities/file-parsing/debugTypes';
import { goldenAssertionLimitErrors, isGoldenPointer, isGoldenTolerance, serializeFileParseGoldenAssertions } from '../../../shared/api/fileParsingDebugContract';

export function emptyGoldenAssertions(): FileParseGoldenAssertions {
  return { ignoredPaths: [], decimalTolerances: {}, arrayKeys: {}, requiredPaths: [], absentPaths: [], canonicalDatePaths: [], expectedErrorCode: null, maximumDifferences: 100, expectedPageCount: null, expectedCandidateCount: null };
}
type Props = { initial: FileParseGoldenAssertions; onChange: (value: FileParseGoldenAssertions) => void; onValidityChange: (valid: boolean) => void; disabled?: boolean };
const lists = [['ignoredPaths', '忽略路径'], ['requiredPaths', '必需路径'], ['absentPaths', '禁止路径'], ['canonicalDatePaths', '日期规范化路径']] as const;
type AssertionDraft = Omit<FileParseGoldenAssertions, 'maximumDifferences'> & { maximumDifferences: number | null };
const countFields = [
  ['expectedPageCount', '预期页数'],
  ['expectedCandidateCount', '预期候选数'],
  ['maximumDifferences', '最多展示差异']
] as const;
/** Edits only assertion metadata. Decimal values remain exact numeric source tokens. */
export function GoldenAssertionsEditor({ initial, onChange, onValidityChange, disabled }: Props) {
  const id = useId();
  const [value, setValue] = useState<AssertionDraft>(initial);
  const invalid = goldenAssertionLimitErrors(value);
  const invalidLimits = Object.values(invalid).some(Boolean);
  const [decimals, setDecimals] = useState<string[][]>(Object.entries(initial.decimalTolerances));
  const [keys, setKeys] = useState<string[][]>(Object.entries(initial.arrayKeys));
  const [error, setError] = useState<string>();
  const paths = lists.map(([field, label]) => ({
    field, label, rows: value[field].map(path => [path]),
    errors: value[field].map(path => [pointerError(path)])
  }));
  const decimalErrors = pairErrors(decimals, '数值容差');
  const keyErrors = pairErrors(keys, '数组配对键');
  const invalidRows = [decimalErrors, keyErrors, ...paths.map(group => group.errors)]
    .some(rows => rows.some(row => row.some(Boolean)));
  useEffect(() => {
    if (invalidLimits || invalidRows) {
      setError(undefined);
      onValidityChange(false);
      return;
    }
    try {
      const next = { ...value, maximumDifferences: value.maximumDifferences ?? 0, decimalTolerances: Object.fromEntries(decimals), arrayKeys: Object.fromEntries(keys) };
      serializeFileParseGoldenAssertions(next);
      setError(undefined); onValidityChange(true); onChange(next);
    } catch { setError('请检查 JSON Pointer、数值容差和数组配对键。'); onValidityChange(false); }
  }, [value, decimals, keys, invalidLimits, invalidRows, onChange, onValidityChange]);
  return <Form layout="vertical" component="div" disabled={disabled}>
    <Typography.Paragraph>数组默认按原顺序比较；仅显式配置配对键或数值容差时改变比较方式。路径采用 JSON Pointer，空路径代表根。</Typography.Paragraph>
    {paths.map(({ field, label, rows, errors }) => <Form.Item key={field} label={label}>
      <AssertionRows rows={rows} errors={errors} pathLabel={label} addLabel={'添加' + label}
        setRows={items => setValue(previous => ({ ...previous, [field]: items.map(([path]) => path) }))} />
    </Form.Item>)}
    <Form.Item label="数值容差（仅输入明确允许的非负差值）">
      <AssertionRows rows={decimals} errors={decimalErrors} setRows={setDecimals} pathLabel="容差路径" valueLabel="容差数值" addLabel="添加数值容差" />
    </Form.Item>
    <Form.Item label="数组唯一配对键（值也是 JSON Pointer）">
      <AssertionRows rows={keys} errors={keyErrors} setRows={setKeys} pathLabel="数组路径" valueLabel="唯一键路径" addLabel="添加数组配对键" />
    </Form.Item>
    <Form.Item label="预期错误码" htmlFor={id + '-code'} validateStatus={invalid.expectedErrorCode ? 'error' : undefined}
      help={invalid.expectedErrorCode && <span id={id + '-code-help'}>请以大写字母开头，仅使用大写字母、数字和下划线，最多 128 个字符。</span>}>
      <Input id={id + '-code'} aria-label="预期错误码" value={value.expectedErrorCode ?? ''}
        aria-invalid={invalid.expectedErrorCode} aria-describedby={invalid.expectedErrorCode ? id + '-code-help' : undefined}
        onChange={event => setValue(previous => ({ ...previous, expectedErrorCode: event.target.value || null }))} />
    </Form.Item>
    <Space wrap align="start">
      {countFields.map(([field, label]) => {
        const controlId = id + '-' + field;
        return <Form.Item key={field} label={label} htmlFor={controlId} validateStatus={invalid[field] ? 'error' : undefined}
          help={invalid[field] && <span id={controlId + '-help'}>{field === 'maximumDifferences'
            ? '请输入 1 至 1000 的整数。' : '请输入 0 至 2147483647 的整数，或留空。'}</span>}>
          <InputNumber id={controlId} aria-label={label} value={value[field]} aria-invalid={invalid[field]}
            aria-describedby={invalid[field] ? controlId + '-help' : undefined}
            onChange={count => setValue(previous => ({ ...previous, [field]: count }))} />
        </Form.Item>;
      })}
    </Space>
    {error && <Alert type="error" showIcon message={error} />}
  </Form>;
}
function pointerError(path: string) {
  return isGoldenPointer(path) ? undefined : 'JSON Pointer 需以 / 开头，~ 仅能写作 ~0 或 ~1，最多 4096 个字符。';
}

function pairErrors(rows: string[][], kind: '数值容差' | '数组配对键') {
  const seen = new Set<string>();
  return rows.map(([path, value]) => {
    const duplicate = seen.has(path);
    seen.add(path);
    return [
      duplicate ? kind + '路径不能重复' : pointerError(path),
      kind === '数组配对键' ? pointerError(value) : isGoldenTolerance(value) ? undefined : '数值容差必须是非负数。'
    ];
  });
}

type AssertionRowsProps = {
  rows: string[][];
  errors: (string | undefined)[][];
  setRows: (rows: string[][]) => void;
  pathLabel: string;
  valueLabel?: string;
  addLabel: string;
};

function AssertionRows({ rows, errors, setRows, pathLabel, valueLabel, addLabel }: AssertionRowsProps) {
  const id = useId();
  const focus = useRef<string>();
  useLayoutEffect(() => {
    const target = focus.current;
    focus.current = undefined;
    if (target) restoreOverlayFocus(() => document.getElementById(target));
  }, [rows.length]);

  function remove(index: number) {
    focus.current = rows.length === 1 ? id + '-add' : id + '-' + Math.min(index, rows.length - 2) + '-0';
    setRows(rows.filter((_, i) => i !== index));
  }
  function add() {
    focus.current = id + '-' + rows.length + '-0';
    setRows([...rows, valueLabel ? ['', ''] : ['']]);
  }

  return <Space direction="vertical" style={{ width: '100%' }}>
    {rows.map((row, index) => (
      <div key={index} style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'start', gap: 8 }}>
        {row.map((value, column) => {
          const label = column ? valueLabel : pathLabel;
          const controlId = id + '-' + index + '-' + column;
          const error = errors[index][column];
          return <div key={column} style={{ flex: '1 1 150px', minWidth: 0 }}>
            <Input id={controlId} aria-label={label + ' ' + (index + 1)} placeholder={label}
              value={value} status={error ? 'error' : undefined}
              aria-invalid={!!error} aria-describedby={error ? controlId + '-help' : undefined}
              onChange={event => setRows(rows.map((item, i) =>
                i === index ? item.map((current, j) => j === column ? event.target.value : current) : item))} />
            {error && <Typography.Text id={controlId + '-help'} type="danger" role="alert">{error}</Typography.Text>}
          </div>;
        })}
        <Button aria-label={`删除${pathLabel} ${index + 1}`} onClick={() => remove(index)}>删除</Button>
      </div>
    ))}
    <Button id={id + '-add'} onClick={add}>{addLabel}</Button>
  </Space>;
}
