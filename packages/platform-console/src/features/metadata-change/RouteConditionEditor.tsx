import { useEffect, useRef, type ReactNode } from 'react';
import type { RouteFieldIssue } from './routePolicyValidation';
import { Button, Input, Select, Space, Typography } from 'antd';
import type { RouteCondition, RouteDescriptor, RouteOperator } from '../../entities/metadata-change/routingTypes';

const labels: Record<RouteOperator, string> = { EQ: '等于', IN: '属于列表', LT: '小于', LTE: '小于等于', GT: '大于', GTE: '大于等于', CONTAINS: '包含' };
type Props = { issue?: RouteFieldIssue; value: RouteCondition | null; descriptor: RouteDescriptor; onChange: (value: RouteCondition | null) => void; disabled?: boolean; depth?: number; emptyLabel?: string; valueEditor?: (condition: RouteCondition, onChange: (condition: RouteCondition) => void, disabled: boolean) => ReactNode };
export function RouteConditionEditor({ issue, value, descriptor, onChange, disabled, depth = 0, emptyLabel = '不限条件', valueEditor }: Props) {
  const invalid = value && issue?.condition === value ? issue : undefined;
  const control = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (invalid) control.current?.querySelector<HTMLElement>('input:not(:disabled), button:not(:disabled)')?.focus();
  }, [invalid]);
  const feedback = invalid && <Typography.Text type="danger" role="alert" style={{ display: 'block' }}>{invalid.message}</Typography.Text>;
  const first = descriptor.dimensions[0];
  function predicate(): RouteCondition {
    return { kind: 'PREDICATE', dimension: first?.key ?? '', operator: first?.operators[0] ?? 'EQ', values: [], children: [] };
  }
  if (!value) return <Space><Typography.Text type="secondary">{emptyLabel}</Typography.Text>
    <Button size="small" disabled={disabled || !first} onClick={() => onChange(predicate())}>添加条件</Button></Space>;
  const dimension = descriptor.dimensions.find(item => item.key === value.dimension);
  return <div style={{ borderLeft: '2px solid #e5e7eb', paddingLeft: 12, marginTop: 8 }}>
    <Space wrap style={{ width: '100%', marginBottom: 8 }}>
      <Select aria-label="条件关系" disabled={disabled} value={value.kind} style={{ width: 140 }}
        options={[{ value: 'PREDICATE', label: '单个条件' }, { value: 'ALL', label: '满足全部（且）', disabled: depth >= 3 }, { value: 'ANY', label: '满足任意（或）', disabled: depth >= 3 }]}
        onChange={kind => {
          const children = value.kind === 'PREDICATE' ? [value] : value.children;
          if (kind === 'PREDICATE') {
            onChange(children.length === 1 && children[0].kind === 'PREDICATE' ? children[0] : predicate());
          } else {
            onChange({ kind, dimension: null, operator: null, values: [], children: children.length ? children : [predicate()] });
          }
        }} />
      <Button size="small" type="text" disabled={disabled} onClick={() => onChange(null)}>移除条件</Button>
    </Space>
    {value.kind === 'PREDICATE' ? <Space wrap>
      <Select aria-label="匹配维度" disabled={disabled} value={value.dimension} style={{ width: 150 }}
        options={descriptor.dimensions.map(item => ({ value: item.key, label: item.label }))}
        onChange={key => onChange({ ...value, dimension: key, operator: descriptor.dimensions.find(item => item.key === key)?.operators[0] ?? 'EQ', values: [] })} />
      <Select aria-label="比较方式" disabled={disabled} value={value.operator} style={{ width: 120 }}
        options={dimension?.operators.map(op => ({ value: op, label: labels[op] }))}
        onChange={operator => onChange({ ...value, operator, values: value.values.length === 1 ? value.values : [] })} />
      <div ref={control} aria-invalid={invalid ? true : undefined}>{valueEditor?.(value,onChange,Boolean(disabled)) ?? (value.operator === 'IN' ? <Select aria-label="匹配值列表" disabled={disabled} mode="tags" style={{ minWidth: 240 }} value={value.values}
        placeholder="输入值后按回车" onChange={values => onChange({ ...value, values })} />
        : <Input aria-label="匹配值" disabled={disabled} value={value.values[0] ?? ''} style={{ width: 240 }}
          placeholder={dimension?.type === 'INSTANT' ? '2026-09-27T00:00:00Z' : dimension?.type === 'BOOLEAN' ? 'true / false' : '匹配值'}
          onChange={event => onChange({ ...value, values: [event.target.value] })} />)}{feedback}</div>
    </Space> : <>
      {value.children.map((child, index) => <RouteConditionEditor key={index} issue={issue} value={child} descriptor={descriptor} disabled={disabled} depth={depth + 1} valueEditor={valueEditor}
        onChange={next => onChange({ ...value, children: value.children.flatMap((item, i) => i !== index ? [item] : next ? [next] : []) })} />)}
      <div ref={control}><Button size="small" disabled={disabled || depth >= 3 || value.children.length >= 16} onClick={() => onChange({ ...value, children: [...value.children, predicate()] })}>添加子条件</Button>{feedback}</div>
    </>}
  </div>;
}
