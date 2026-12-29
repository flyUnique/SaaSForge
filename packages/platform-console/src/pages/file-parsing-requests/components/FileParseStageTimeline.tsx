import { Button, Card, Collapse, ConfigProvider, Descriptions, Empty, Flex, List, Select, Steps, Typography } from 'antd';
import type { StepsProps } from 'antd';
import { useState } from 'react';
import type {
  FileParseStageCode,
  FileParseStageReceiptStatus,
  FileParseStageTimelineItem
} from '../../../entities/file-parsing/types';
import { stageLabel } from '../../../features/file-parsing/profile-editor/fileParseProfileEditorOptions';
import { retryableStageReceipt } from '../../../features/file-parsing/requests/fileParseRecovery';
import { FileParseFlowRuntime } from '../../../features/file-parsing/tool-flow/FileParseFlowRuntime';
import { FileParseProjectionRuntime } from '../../../features/file-parsing/tool-flow/FileParseProjectionRuntime';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { StatusTag } from '../../../shared/ui/StatusTag/StatusTag';
import type { StatusTone } from '../../../shared/ui/StatusTag/StatusTag';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { formatFileParseDuration } from './fileParseDuration';
import './FileParseStageTimeline.css';

type FileParseStageTimelineProps = {
  items: FileParseStageTimelineItem[];
  requestId?: string;
  canRetry?: boolean;
  retryLoadingStage?: FileParseStageCode;
  onRetryStage?: (stageCode: FileParseStageCode) => void;
};

type StageOption = { value: FileParseStageCode; label: string; receipt: FileParseStageTimelineItem };

const stageStatus: Record<FileParseStageReceiptStatus, { step: StepsProps['status']; tone: StatusTone }> = {
  PREPARED: { step: 'wait', tone: 'default' },
  DEFERRED: { step: 'wait', tone: 'warning' },
  DISPATCH_PENDING: { step: 'process', tone: 'processing' },
  WAITING_CALLBACK: { step: 'process', tone: 'warning' },
  WAITING_NODES: { step: 'process', tone: 'processing' },
  WAITING_CONFIRMATION: { step: 'process', tone: 'warning' },
  SUCCEEDED: { step: 'finish', tone: 'success' },
  FAILED: { step: 'error', tone: 'error' },
  CANCELLED: { step: 'wait', tone: 'default' }
};

export function FileParseStageTimeline({
  items,
  requestId,
  canRetry = false,
  retryLoadingStage,
  onRetryStage
}: FileParseStageTimelineProps) {
  const narrow = useMediaQuery('(max-width: 767px)');
  const [selectedCode, setSelectedCode] = useState<FileParseStageCode>();
  const retryTarget = canRetry && onRetryStage ? retryableStageReceipt(items) : undefined;

  // The detail query orders receipts by stage order, stage attempt and receipt ID.
  const byStage = new Map<FileParseStageCode, { receipts: FileParseStageTimelineItem[]; latest: FileParseStageTimelineItem }>();
  for (const item of items) {
    const stage = byStage.get(item.stageCode);
    if (stage) {
      stage.receipts.push(item);
      stage.latest = item;
    } else {
      byStage.set(item.stageCode, { receipts: [item], latest: item });
    }
  }
  const stages = [...byStage.entries()];
  const chosenIndex = stages.findIndex(([code]) => code === selectedCode);
  const current = chosenIndex < 0 ? stages.length - 1 : chosenIndex;

  return (
    <Card size="small" title="阶段时间线" className="file-parse-stage-timeline">
      {current < 0 ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无阶段回执" /> : (
        <div className="file-parse-stage-timeline__layout">
          <nav aria-label="解析阶段">
            {narrow ? (
              <Select<FileParseStageCode, StageOption>
                aria-label="当前解析阶段"
                className="file-parse-stage-timeline__select"
                value={stages[current]![0]}
                onChange={setSelectedCode}
                virtual={false}
                options={stages.map(([code, { latest }]) => ({
                  value: code,
                  label: stageLabel(code),
                  receipt: latest
                }))}
                optionRender={({ data }) => (
                  <Flex vertical gap={4}>
                    <span>{data.label}</span>
                    <StageSummary item={data.receipt} />
                  </Flex>
                )}
              />
            ) : (
              <Steps
                current={current}
                direction="vertical"
                responsive={false}
                size="small"
                onChange={index => setSelectedCode(stages[index]![0])}
                items={stages.map(([code, { latest }], index) => ({
                  title: stageLabel(code),
                  description: <StageSummary item={latest} />,
                  status: stageStatus[latest.status].step,
                  'aria-current': index === current ? 'step' : undefined
                }))}
              />
            )}
          </nav>
          <div className="file-parse-stage-timeline__details">
            {stages.map(([code, { latest, receipts }], index) => (
              <section key={code} aria-label={`${stageLabel(code)}阶段详情`} hidden={index !== current}>
                <Flex align="center" justify="space-between" wrap gap={8}>
                  <div>
                    <Typography.Title level={5} className="file-parse-stage-timeline__heading">{stageLabel(code)}</Typography.Title>
                    <Typography.Text type="secondary">{code}</Typography.Text>
                  </div>
                  <StageSummary item={latest} />
                </Flex>
                <List
                  size="small"
                  dataSource={receipts}
                  rowKey="receiptId"
                  renderItem={item => (
                    <List.Item>
                      <StageReceipt
                        item={item}
                        requestId={requestId}
                        narrow={narrow}
                        retryLoading={retryLoadingStage === item.stageCode}
                        onRetryStage={item === retryTarget ? onRetryStage : undefined}
                      />
                    </List.Item>
                  )}
                />
              </section>
            ))}
          </div>
        </div>
      )}
    </Card>
  );
}

function StageSummary({ item }: { item: FileParseStageTimelineItem }) {
  return (
    <Flex align="center" wrap gap={4} className="file-parse-stage-timeline__summary">
      <StatusTag tone={stageStatus[item.status].tone}>{item.status}</StatusTag>
      <Typography.Text type="secondary">{formatFileParseDuration(item.durationMs)}</Typography.Text>
    </Flex>
  );
}

function StageReceipt({ item, requestId, narrow, retryLoading, onRetryStage }: {
  item: FileParseStageTimelineItem;
  requestId?: string;
  narrow: boolean;
  retryLoading: boolean;
  onRetryStage?: (stage: FileParseStageCode) => void;
}) {
  return (
    <Flex vertical gap={8} className="file-parse-stage-timeline__receipt">
      <Flex align="center" justify="space-between" wrap gap={8}>
        <Flex align="center" wrap gap={8}>
          <Typography.Text strong>阶段 / 任务尝试 {item.stageAttempt}/{item.jobAttempt}</Typography.Text>
          <StageSummary item={item} />
        </Flex>
        {onRetryStage && (
          <Button size="small" loading={retryLoading} onClick={() => onRetryStage(item.stageCode)}>
            重试阶段
          </Button>
        )}
      </Flex>
      <Descriptions size="small" column={narrow ? 1 : 2} items={[
        { key: 'processor', label: '处理器', children: `${item.processorCode}@${item.processorVersion}` },
        { key: 'target', label: '执行目标', children: item.executionTarget },
        { key: 'error', label: '错误码', children: item.errorCode || '—' },
        { key: 'completed', label: '完成时间', children: formatDateTime(item.completedAt) }
      ]} />
      {/* The receipt grows as Flow data arrives. A fixed animated height can
          scroll the clicked node out from under the pointer while expanding. */}
      <ConfigProvider theme={{ token: { motion: false } }}>
        <Collapse size="small" items={[{
          key: item.receiptId,
          label: '回执诊断',
          children: (
            <Flex vertical gap={8} className="file-parse-stage-timeline__diagnostic">
              <Descriptions size="small" column={1} items={[
                { key: 'receipt', label: '回执 ID', children: item.receiptId },
                { key: 'invocation', label: 'invocationCode', children: item.invocationCode },
                { key: 'created', label: '创建时间', children: formatDateTime(item.createdAt) },
                { key: 'dispatched', label: '派发时间', children: formatDateTime(item.dispatchedAt) },
                { key: 'deadline', label: '回调截止', children: formatDateTime(item.callbackDeadline) }
              ]} />
              <pre className="file-parse-stage-timeline__metrics">{JSON.stringify(item.safeMetrics, null, 2)}</pre>
              {requestId && (
                <StageFlowDetails key={`${requestId}:${item.receiptId}`} requestId={requestId} item={item} />
              )}
            </Flex>
          )
        }]} />
      </ConfigProvider>
    </Flex>
  );
}

function StageFlowDetails({ requestId, item }: {
  requestId: string;
  item: FileParseStageTimelineItem;
}) {
  return (
    <>
      <FileParseFlowRuntime
        target={{ kind: 'PRODUCTION', requestId, receiptId: item.receiptId }}
      />
      {item.stageCode === 'BUSINESS_MATCH' && (
        <FileParseProjectionRuntime target={{ requestId, receiptId: item.receiptId }} />
      )}
    </>
  );
}
