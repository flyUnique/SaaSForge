import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { Card, Collapse, Descriptions, Space } from 'antd';
import type { ReactNode } from 'react';
import type { FileParseRequestRecord, FileParseStageCode } from '../../../entities/file-parsing/types';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { FileParseArtifactGraphPanel } from './FileParseArtifactGraphPanel';
import { FileParseCandidateItemsPanel } from './FileParseCandidateItemsPanel';
import { FileParseCheckpointPanel } from './FileParseCheckpointPanel';
import { FileParseGroupsPanel } from './FileParseGroupsPanel';
import { FileParseInputItemsPanel } from './FileParseInputItemsPanel';
import { FileParseIssuesPanel } from './FileParseIssuesPanel';
import { FileParseStageTimeline } from './FileParseStageTimeline';
import { FileParseTimingAnalysisPanel } from './FileParseTimingAnalysisPanel';

export function FileParseRequestDetail({ request, status, canReview, canDelete, canReadSensitive, pending, retryLoadingStage, onRetryStage, onChanged, onCheckpointPending, onCandidatePending, onCheckpointDirty, onCandidateDirty }: {
  request: FileParseRequestRecord; status: ReactNode; canReview: boolean; canDelete: boolean; canReadSensitive: boolean; pending: boolean;
  retryLoadingStage?: FileParseStageCode; onRetryStage?: (stage: FileParseStageCode) => void; onChanged: () => void | Promise<void>;
  onCheckpointPending: (pending: boolean) => void; onCandidatePending: (pending: boolean) => void;
  onCheckpointDirty?: (dirty: boolean) => void; onCandidateDirty?: (dirty: boolean) => void
}) {
  return <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
    <Descriptions size="small" column={{ xs: 1, sm: 2 }} items={[
      { key: 'status', label: '状态', children: status }, { key: 'profile', label: '解析配置', children: request.profileCode },
      { key: 'business', label: '业务引用', children: `${request.bizType} / ${request.bizId}` },
      { key: 'quality', label: '质量与问题', children: `${request.qualityScore ?? '—'} / ${Math.max(request.issueCount ?? 0, request.issues.length)} 个问题` },
      { key: 'created', label: '创建时间', children: formatDateTime(request.createdAt) },
      { key: 'counts', label: '处理范围', children: `${request.inputItemCount} 个输入 / ${request.groupCount} 个分组 / ${request.candidateItemCount} 个候选` }
    ]} />
    <ConsoleTabs tabListLabel="解析请求详情" defaultActiveKey="review" items={[
      { key: 'review', label: '结果与审核', forceRender: true, children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <FileParseCandidateItemsPanel requestId={request.requestId} requestStatus={request.status} requestVersionNo={request.versionNo} canReadSensitive={canReadSensitive} canReview={canReview} canDelete={canDelete} onChanged={onChanged} onPendingChange={onCandidatePending} onDirtyChange={onCandidateDirty} />
        <FileParseCheckpointPanel request={request} canReview={canReview} onChanged={onChanged} onPendingChange={onCheckpointPending} onDirtyChange={onCheckpointDirty} />
        <FileParseIssuesPanel issues={request.issues} />
      </Space> },
      { key: 'inputs', label: '输入与分组', children: <Space direction="vertical" size={16} style={{ width: '100%' }}><FileParseInputItemsPanel request={request} /><FileParseGroupsPanel groups={request.groups} /></Space> },
      { key: 'execution', label: '执行与恢复', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <FileParseStageTimeline requestId={request.requestId} items={request.stageTimeline} canRetry={request.retryEligible} retryLoadingStage={retryLoadingStage} onRetryStage={onRetryStage} />
        {request.timingAnalysis && <FileParseTimingAnalysisPanel analysis={request.timingAnalysis} />}
      </Space> },
      { key: 'proof', label: '技术证据', children: <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <FileParseArtifactGraphPanel requestId={request.requestId} artifacts={request.artifacts} />
        <Collapse items={[{ key: 'metadata', label: '技术引用与安全摘要', children: <>
          <Descriptions size="small" column={1} items={[{ key: 'job', label: '异步任务', children: request.asyncJobId },{ key: 'file', label: '输入文件', children: request.inputFileCode },{ key: 'version', label: '数据版本', children: request.versionNo }]} />
          <Card size="small" title="安全摘要"><pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify(request.safeSummary, null, 2)}</pre></Card>
        </> }]} />
      </Space> }
    ].map(item => ({ ...item, disabled: pending }))} />
  </Space>;
}
