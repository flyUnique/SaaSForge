import { CopyableText } from '../../../shared/design/CopyableText';
import { Alert, Button, Descriptions, Space, Tag, Typography } from 'antd';
import type { FileParsingToolDebugApi, ToolDebugCapability, ToolDebugRun } from '../../../shared/api/fileParsingToolDebugApi';
import { formatJsonWhitespace } from '../../../shared/utils/jsonFormatting';
import { ToolDebugArtifacts } from './ToolDebugArtifacts';
import { activeToolDebugStates } from './useFileParseToolDebug';

const labels = { PENDING: '已受理', WAITING_RESOURCE: '等待资源', RUNNING: '运行中', SUCCEEDED: '成功', FAILED: '失败', UNKNOWN: '结果未知' };
export function ToolDebugRunView({ run, output, history = false, api, capability, canUseAsInput, disabled, readDisabled = false, onRefresh, onUseAsInput }: {
  run: ToolDebugRun; output?: string; history?: boolean; api: FileParsingToolDebugApi; capability?: ToolDebugCapability; canUseAsInput: boolean; disabled: boolean; readDisabled?: boolean;
  onRefresh: () => void; onUseAsInput: (artifact: ToolDebugRun['artifacts'][number]) => void;
}) {
  const active = activeToolDebugStates.has(run.state);
  return <Space direction="vertical" size={12} style={{ width: '100%', minWidth: 0 }}>
    <Typography.Text strong style={{ overflowWrap: 'anywhere' }}>{history ? '历史来源工具' : '当前运行工具'}：{run.toolCode}@{run.toolVersion}</Typography.Text>
    <Tag color={run.state === 'SUCCEEDED' ? 'success' : run.state === 'FAILED' ? 'error' : run.state === 'UNKNOWN' ? 'warning' : 'processing'}>{labels[run.state]}</Tag>
    <Descriptions size="small" column={1}><Descriptions.Item label="运行编号"><CopyableText label="运行编号" value={run.runId} /></Descriptions.Item><Descriptions.Item label="开始时间">{run.startedAt ?? '尚未开始'}</Descriptions.Item><Descriptions.Item label="耗时">{run.elapsedMillis === null ? '尚未完成' : `${run.elapsedMillis} ms`}</Descriptions.Item></Descriptions>
    <Button disabled={readDisabled} onClick={onRefresh}>{history ? '刷新历史运行' : '刷新运行状态'}</Button>
    {run.state === 'SUCCEEDED' && !run.resultAvailable && <Alert type="info" message="结果当前不可读取，请刷新运行状态确认可用性。" />}
    {run.state === 'UNKNOWN' && <Alert type="warning" message="原调用结果尚未确定，系统不会自动重发。" />}
    {(run.errorCode || run.errorMessage) && <Alert type="error" message={run.errorCode} description={run.errorMessage} />}
    {active && <Typography.Text type="secondary">{history ? '此历史运行尚未结束，可刷新读取最新状态。' : '正在轮询此运行。关闭只结束查看，任务会继续执行。'}</Typography.Text>}
    {output && <pre aria-label={history ? '历史运行 JSON 输出' : '工具 JSON 输出'} className="file-parse-tool-debug-output">{formatJsonWhitespace(output)}</pre>}
    {run.resultAvailable && <ToolDebugArtifacts key={run.runId} run={run} api={api} inputCapability={capability} canUseAsInput={canUseAsInput} sourceDisabled={disabled} onUseAsInput={onUseAsInput} />}
  </Space>;
}
