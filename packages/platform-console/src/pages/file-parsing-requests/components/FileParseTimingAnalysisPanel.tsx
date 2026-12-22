import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Card, Descriptions, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type {
  FileParseStageTiming,
  FileParseTimingAnalysis
} from '../../../entities/file-parsing/types';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { formatFileParseDuration } from './fileParseDuration';

type FileParseTimingAnalysisPanelProps = {
  analysis: FileParseTimingAnalysis;
};

export function FileParseTimingAnalysisPanel({ analysis }: FileParseTimingAnalysisPanelProps) {
  const columns: ColumnsType<FileParseStageTiming> = [
    { title: '阶段', dataIndex: 'stageCode', width: 180 },
    { title: '尝试次数', dataIndex: 'attemptCount', width: 110 },
    {
      title: '累计耗时',
      dataIndex: 'elapsedMs',
      width: 140,
      render: formatFileParseDuration
    },
    { title: '最新状态', dataIndex: 'latestStatus', width: 170 }
  ];

  return (
    <Card size="small" title="耗时分析">
      <Descriptions bordered size="small" column={{ xs: 1, sm: 2, lg: 3 }}>
        <Descriptions.Item label="解析链路耗时">
          {formatFileParseDuration(analysis.parseElapsedMs)}
        </Descriptions.Item>
        <Descriptions.Item label="生命周期耗时">
          {formatFileParseDuration(analysis.lifecycleElapsedMs)}
        </Descriptions.Item>
        <Descriptions.Item label="阶段累计耗时">
          {formatFileParseDuration(analysis.stageElapsedMs)}
        </Descriptions.Item>
        <Descriptions.Item label="非阶段耗时">
          {formatFileParseDuration(analysis.interStageWaitMs)}
        </Descriptions.Item>
        <Descriptions.Item label="最慢阶段">
          {analysis.slowestStageCode
            ? `${analysis.slowestStageCode} · ${formatFileParseDuration(analysis.slowestStageElapsedMs)}`
            : '-'}
        </Descriptions.Item>
        <Descriptions.Item label="统计时刻">
          {formatDateTime(analysis.calculatedAt)}
        </Descriptions.Item>
      </Descriptions>
      <Typography.Paragraph type="secondary" style={{ margin: '12px 0' }}>
        解析链路统计到候选就绪或终态，生命周期统计到终态并包含候选审核等待。阶段耗时从阶段记录创建起计算，
        包含外部回调和人工确认等待；非阶段耗时包含调度、重试间隔和终态推进等待，进行中的任务以统计时刻为截止时间。
      </Typography.Paragraph>
      <ResponsiveTable
        recordLayout={{ title: 'stageCode', status: 'latestStatus' }}
        size="small"
        rowKey="stageCode"
        columns={columns}
        dataSource={analysis.stages}
        pagination={false}
        scroll={{ x: 600 }}
        locale={{ emptyText: '暂无阶段耗时' }}
      />
    </Card>
  );
}
