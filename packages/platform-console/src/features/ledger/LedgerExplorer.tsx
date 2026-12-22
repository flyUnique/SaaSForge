import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Card, Checkbox, DatePicker, Empty, Input, Select, Space, Spin, Table, Typography } from 'antd';
import dayjs from 'dayjs';
import { formatLedgerValue } from './ledgerValues';
import { useLedgerExplorer } from './useLedgerExplorer';
import type { LedgerGateway, LedgerLineage, LedgerReference, LedgerRow, LedgerValue, LedgerValueType } from './types';
import './ledger.css';

export type LedgerExplorerProps = { gateway: LedgerGateway; initialLedgerCode?: string; initialLedgerVersion?: string };
export function LedgerExplorer({ gateway, initialLedgerCode, initialLedgerVersion }: LedgerExplorerProps) {
  const state = useLedgerExplorer(gateway, initialLedgerCode, initialLedgerVersion);
  const definition = state.selected;
  const page = state.page;
  const requiredUnits = new Set(definition?.metrics.filter(metric => metric.aggregate === 'SUM').flatMap(metric => metric.unitDimensions));
  const columns = page ? [
    ...page.definition.columns.filter(column => page.path.length >= page.groupBy.length || column.key === page.groupBy[page.path.length] || page.rows.some(row => Object.prototype.hasOwnProperty.call(row.values, column.key))).map(column => ({ title: column.label, key: column.key, render: (_: unknown, row: LedgerRow) => formatLedgerValue(row.values[column.key]) })),
    ...page.definition.metrics.map(metric => ({ title: metric.label, key: `metric:${metric.key}`, render: (_: unknown, row: LedgerRow) => formatLedgerValue(row.metrics[metric.key]) })),
    { title: '操作', key: 'actions', render: (_: unknown, row: LedgerRow) => <Space>{row.drillable && <Button size="small" aria-label="下钻" onClick={() => state.drill(row.key)}>下钻</Button>}{row.traceable && <Button size="small" onClick={() => state.showLineage(row.key)}>查看来源</Button>}</Space> }
  ] : [];
  const valueColumnCount = columns.length - (page?.definition.metrics.length ?? 0) - 1;

  return <section className="ledger-explorer" aria-label="台账">
    {state.catalogLoading ? <div role="status"><Spin /> 正在加载台账</div> : state.catalogError ? <Alert type="error" showIcon message="台账目录加载失败" action={<Button onClick={state.retryCatalog}>重试目录</Button>} /> : state.definitions.length === 0 ? <Empty description="暂无可用台账" /> : <>
      <Card size="small" title="台账查询">
        <div className="ledger-fields">
          <label className="ledger-field">台账
            <Select aria-label="台账定义" placeholder="请选择台账" value={definition ? `${definition.code}\n${definition.version}` : undefined}
              options={state.definitions.map(item => ({ value: `${item.code}\n${item.version}`, label: `${item.label}（${item.version}）` }))}
              onChange={value => { const next = state.definitions.find(item => `${item.code}\n${item.version}` === value); if (next) state.choose(next); }} />
          </label>
          {definition?.parameters.map(parameter => <div className="ledger-field" key={parameter.key}>
            <label htmlFor={`ledger-parameter-${parameter.key}`}>{parameter.key}</label>
            <ParameterField name={parameter.key} type={parameter.type} value={state.parameters[parameter.key]} onChange={value => state.changeParameter(parameter.key, value)} />
            {parameter.type !== 'NULL' && <Checkbox checked={state.parameters[parameter.key]?.type === 'NULL'} onChange={event => state.changeParameter(parameter.key, event.target.checked ? { type: 'NULL' } : undefined)}>{parameter.key} 为空</Checkbox>}
          </div>)}
        </div>
        {definition && <fieldset className="ledger-grouping"><legend>分组维度（按显示顺序下钻）</legend>
          <Space wrap>{definition.dimensions.map(key => <Checkbox key={key} checked={state.groupBy.includes(key)} disabled={requiredUnits.has(key)} onChange={event => state.changeGrouping(definition.dimensions.filter(dimension => dimension === key ? event.target.checked : state.groupBy.includes(dimension)))}>{definition.columns.find(column => column.key === key)?.label ?? key}</Checkbox>)}</Space>
          {requiredUnits.size > 0 && <Typography.Paragraph type="secondary">金额按币种或单位分别汇总，相关分组已保留。</Typography.Paragraph>}
          <Button size="small" onClick={() => state.changeGrouping(state.groupBy.length ? [] : definition.dimensions)}>{state.groupBy.length ? '直接查看明细' : '使用分组'}</Button>
        </fieldset>}
        <Button type="primary" disabled={!definition || state.busy} onClick={state.query}>查询台账</Button>
      </Card>
      {state.error && <Alert type="error" showIcon message={state.error} action={state.retry && <Button onClick={state.retry.run}>{state.retry.label}</Button>} />}
      {state.busy && <div role="status"><Spin /> 正在加载台账</div>}
      {!page && !state.busy && !state.error && <Empty description="选择查询条件后查看台账" />}
      {page && <Card size="small" title={page.definition.label}>
        <nav aria-label="台账层级"><Space wrap>{state.trail.map((item, index) => <Button key={item.viewId} aria-label={index === 0 ? '全部' : formatLedgerValue(item.path[item.path.length - 1])} type="link" disabled={index === state.trail.length - 1} onClick={() => state.back(index)}>{index === 0 ? '全部' : formatLedgerValue(item.path[item.path.length - 1])}</Button>)}</Space></nav>
        <Typography.Paragraph type="secondary">数据时间：{dayjs(page.refreshedAt).format('YYYY-MM-DD HH:mm:ss')} · 有效至：{dayjs(page.expiresAt).format('YYYY-MM-DD HH:mm:ss')}</Typography.Paragraph>
        <ResponsiveTable<LedgerRow> size="small" rowKey="key" columns={columns} dataSource={page.rows} pagination={false} scroll={{ x: 'max-content' }} locale={{ emptyText: '当前条件下暂无数据' }}
          summary={() => <Table.Summary.Row>
            {valueColumnCount > 0 && <Table.Summary.Cell index={0} colSpan={valueColumnCount}>合计</Table.Summary.Cell>}
            {page.definition.metrics.map((metric, index) => <Table.Summary.Cell index={valueColumnCount + index} key={metric.key}>{valueColumnCount === 0 && index === 0 ? '合计：' : ''}{formatLedgerValue(page.totals[metric.key])}</Table.Summary.Cell>)}
            <Table.Summary.Cell index={columns.length - 1}>{valueColumnCount === 0 && page.definition.metrics.length === 0 ? '合计' : ''}</Table.Summary.Cell>
          </Table.Summary.Row>} />
        {page.definition.metrics.some(metric => metric.aggregate === 'SUM' && metric.unitDimensions.length > 0) && <Typography.Paragraph type="secondary">不同单位的金额不合并；无可用合计时显示 —。</Typography.Paragraph>}
        <div className="ledger-pagination"><span>共 {page.total} 条 · 第 {page.pageNo} 页</span><Space>
          <Button disabled={page.pageNo === 1} onClick={() => state.paginate(page.pageNo - 1, page.pageSize)}>上一页</Button>
          <Button disabled={BigInt(page.pageNo) * BigInt(page.pageSize) >= BigInt(page.total)} onClick={() => state.paginate(page.pageNo + 1, page.pageSize)}>下一页</Button>
          <Select aria-label="每页条数" value={page.pageSize} options={[...new Set([page.pageSize, 20, 50, 100])].sort((a, b) => a - b).map(size => ({ value: size, label: `${size} 条/页` }))} onChange={size => state.paginate(1, size)} />
        </Space></div>
      </Card>}
    </>}
    <Drawer title="来源追溯" open={state.lineageOpen} onClose={state.closeLineage} width={560} destroyOnHidden footer={<Button onClick={state.closeLineage}>关闭来源</Button>}>
      {state.lineageLoading && <div role="status"><Spin /> 正在加载来源</div>}
      {state.lineageError && <Alert type="error" message="来源暂不可用或无访问权限" action={<Button onClick={state.retryLineage}>重试来源</Button>} />}
      {state.lineage && <LineageContent lineage={state.lineage} />}
    </Drawer>
  </section>;
}

function ParameterField({ name, type, value, onChange }: { name: string; type: LedgerValueType; value?: LedgerValue; onChange: (value: LedgerValue | undefined) => void }) {
  const id = `ledger-parameter-${name}`;
  if (type === 'NULL' || value?.type === 'NULL') return <Input id={id} aria-label={name} value="空值" disabled />;
  if (type === 'BOOLEAN') return <Select id={id} aria-label={name} allowClear placeholder="请选择" value={value?.value} options={[{ label: '是', value: 'true' }, { label: '否', value: 'false' }]} onChange={next => onChange(next === undefined ? undefined : { type, value: next })} />;
  if (type === 'DATE' || type === 'DATETIME') return <DatePicker id={id} aria-label={name} showTime={type === 'DATETIME'} value={value ? dayjs(value.value) : null} onChange={date => onChange(date ? { type, value: type === 'DATE' ? date.format('YYYY-MM-DD') : date.toISOString() } : undefined)} />;
  return <Input id={id} aria-label={name} inputMode={type === 'NUMBER' ? 'decimal' : 'text'} value={value?.value ?? ''} onChange={event => onChange(event.target.value === '' ? undefined : { type, value: event.target.value })} />;
}
function referenceKey(reference: LedgerReference) { return JSON.stringify([reference.type, reference.id, reference.version]); }
function LineageContent({ lineage }: { lineage: LedgerLineage }) {
  const labels = new Map(lineage.nodes.map(node => [referenceKey(node.reference), node.label]));
  return <Space direction="vertical" className="ledger-lineage">
    {lineage.nodes.length === 0 && <Empty description="暂无可查看的来源" />}
    {lineage.nodes.map(node => <Card size="small" key={referenceKey(node.reference)} title={node.label}>
      <Space direction="vertical"><span>{node.kind}</span>{node.occurredAt && <span>{dayjs(node.occurredAt).format('YYYY-MM-DD HH:mm:ss')}</span>}{node.actorLabel && <span>{node.actorLabel}</span>}</Space>
    </Card>)}
    {lineage.edges.filter(edge => labels.has(referenceKey(edge.from)) && labels.has(referenceKey(edge.to))).map((edge, index) => <p key={index}>{labels.get(referenceKey(edge.from))} → {labels.get(referenceKey(edge.to))}：{edge.relation}</p>)}
    {lineage.truncated && <Alert type="info" message="当前显示部分来源关系" />}
  </Space>;
}
