import { LeftOutlined, RightOutlined } from '@ant-design/icons';
import { Button, Empty, Segmented, Table, Typography } from 'antd';
import { useRef, useState } from 'react';

import type { ReportOperationsTrendBucket } from '../../../entities/reporting/operationsTypes';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { formatReportBytes, trendMetrics, type TrendMetric } from './operationsPresentation';

const metricOptions = (Object.keys(trendMetrics) as TrendMetric[]).map(value => ({ value, label: trendMetrics[value].label }));

export function ReportTrendChart({ buckets }: { buckets: ReportOperationsTrendBucket[] }) {
  const [metric, setMetric] = useState<TrendMetric>('executions');
  const [time, setTime] = useState<string>();
  const [hovered, setHovered] = useState<string>();
  const [showTable, setShowTable] = useState(false);
  const bars = useRef<(HTMLElement | null)[]>([]);
  const selected = buckets.find(item => item.bucketStart === time) ?? buckets.at(-1);
  if (!selected) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="近 24 小时暂无趋势记录" />;

  const reading = buckets.find(item => item.bucketStart === hovered) ?? selected;
  function stepTime(direction: -1 | 1) {
    const index = buckets.findIndex(bucket => bucket === selected);
    setHovered(undefined);
    setTime(buckets[(index + direction + buckets.length) % buckets.length].bucketStart);
  }
  const peak = Math.max(1, ...buckets.map(bucket => Number(bucket[metric])));
  const intervals = Math.min(4, peak);
  const step = Math.ceil(peak / intervals);
  const max = step * intervals;
  const { color, label } = trendMetrics[metric];
  const ticks = new Set(Array.from({ length: Math.min(buckets.length, 5) }, (_, index) =>
    Math.round(index * (buckets.length - 1) / Math.min(4, Math.max(1, buckets.length - 1)))));
  return <>
    <div className="report-trend-controls">
      <Segmented<TrendMetric> aria-label="趋势指标" options={metricOptions} value={metric} onChange={setMetric} />
      <Button type="link" size="small" aria-expanded={showTable} onClick={() => setShowTable(!showTable)}>
        {showTable ? '查看图表' : '查看数据表'}
      </Button>
    </div>
    {showTable ? <Table<ReportOperationsTrendBucket> size="small" rowKey="bucketStart" dataSource={buckets}
      pagination={false} scroll={{ x: 540, y: 244 }}
      columns={[
        { title: '时间', dataIndex: 'bucketStart', render: formatDateTime, width: 164 },
        ...metricOptions.map(option => ({
          title: option.label, dataIndex: option.value, className: option.value === metric ? 'report-trend-table-selected' : undefined
        })),
        { title: '快照大小', dataIndex: 'snapshotBytes', render: formatReportBytes }
      ]} /> : <>
      <div className="report-trend-reading" aria-live="polite">
        <time dateTime={reading.bucketStart}>{formatDateTime(reading.bucketStart)}</time>
        <span>{label} <strong>{reading[metric]}</strong></span>
        {metric === 'snapshots' && <span>{formatReportBytes(reading.snapshotBytes)}</span>}
        {buckets.length > 1 && <div className="report-trend-stepper">
          <Button icon={<LeftOutlined />} aria-label="上一个时段" onClick={() => stepTime(-1)} />
          <Button icon={<RightOutlined />} aria-label="下一个时段" onClick={() => stepTime(1)} />
        </div>}
      </div>
      <div className="report-trend-plot" role="group" aria-label={`${label}趋势，按左右方向键切换时段`}>
        {Array.from({ length: intervals + 1 }, (_, index) => <div key={index} className="report-trend-gridline"
          aria-hidden style={{ bottom: `${index / intervals * 100}%` }}>
          <span>{axisLabel(index * step)}</span>
        </div>)}
        {buckets.map((bucket, index) => {
          const active = bucket === selected;
          const value = Number(bucket[metric]);
          const stamp = formatDateTime(bucket.bucketStart);
          return <Button key={bucket.bucketStart} type="text" className="report-trend-bar"
            ref={element => { bars.current[index] = element; }}
            tabIndex={active ? 0 : -1} aria-pressed={active}
            aria-label={`${stamp}，${label} ${bucket[metric]}`}
            onClick={() => setTime(bucket.bucketStart)}
            onFocus={() => { setHovered(undefined); setTime(bucket.bucketStart); }}
            onMouseEnter={() => setHovered(bucket.bucketStart)} onMouseLeave={() => setHovered(undefined)}
            onKeyDown={event => {
              const next = event.key === 'ArrowLeft' ? index - 1 : event.key === 'ArrowRight' ? index + 1
                : event.key === 'Home' ? 0 : event.key === 'End' ? buckets.length - 1 : undefined;
              if (next === undefined) return;
              event.preventDefault();
              bars.current[(next + buckets.length) % buckets.length]?.focus();
            }}>
            <span aria-hidden className="report-trend-value" style={{
              backgroundColor: color,
              height: `${Math.max(value ? 2 : 0, value / max * 100)}%`
            }} />
            {ticks.has(index) && <span aria-hidden className="report-trend-tick">{stamp.slice(11, 16)}</span>}
          </Button>;
        })}
      </div>
      <Typography.Text type="secondary" className="report-ops-note">仅显示有记录的小时，时间为本地时间。</Typography.Text>
    </>}
  </>;
}

const compactCounts = new Intl.NumberFormat('zh-CN', { notation: 'compact', maximumSignificantDigits: 3 });

function axisLabel(value: number) {
  return value >= 10000 ? compactCounts.format(value) : String(value);
}
