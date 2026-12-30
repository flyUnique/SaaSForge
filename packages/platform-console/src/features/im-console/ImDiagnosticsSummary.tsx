import type { ImDiagnostics } from '../../entities/im/operations';
import { imDeliveryLabels, imDispatchLabels } from './imUi';
import { imPageRow } from './useImPageFocus';

const executionLabels = {
  ASSOCIATED: '已关联运行记录', DISPATCH_ONLY: '仅有调度记录',
  NOT_APPLICABLE: '不适用', ASSOCIATION_UNAVAILABLE: '关联信息不可用'
} satisfies Record<ImDiagnostics['executionStatus'], string>;
const toolLabels = {
  PROPOSED: '已提议', WAITING_APPROVAL: '等待审批', APPROVED: '已批准', EXECUTING: '执行中', SUCCEEDED: '执行成功',
  FAILED: '执行失败', UNKNOWN: '结果未知', REJECTED: '已拒绝', EXPIRED: '已过期', CANCELLED: '已取消'
} satisfies Record<ImDiagnostics['tools']['items'][number]['status'], string>;
const reservationLabels = {
  RESERVED: '已预留', UNCERTAIN: '结算待确认', SETTLED: '已结算', RELEASED: '已释放'
} satisfies Record<ImDiagnostics['reservations'][number]['status'], string>;

export function ImDiagnosticsSummary({ data }: { data: ImDiagnostics }) {
  const { dispatch, run, delivery, invocations, ttftMillis, tools } = data;
  const runLabel = run && (run.status === 'FAILED' ? '运行失败' : run.status === 'EXPIRED' ? '已过期' : imDispatchLabels[run.status]);
  return <div className="im-diagnostics-summary">
    <dl>
      <dt>执行关联</dt><dd>{executionLabels[data.executionStatus]}</dd>
      <dt>队列</dt><dd>{dispatch ? imDispatchLabels[dispatch.state] : '无关联'}</dd>
      <dt>运行</dt><dd>{runLabel ?? '无关联'}</dd>
      <dt>投递</dt><dd>{delivery ? imDeliveryLabels[delivery.state] : '无关联'}</dd>
    </dl>
    <h3>模型调用</h3>
    <p>首字延迟：{ttftMillis === null ? '未知' : `${ttftMillis} ms`}</p>
    <p>调用总数：{invocations.total}</p>
    <p>状态观察：待定 {invocations.pending}；失败 {invocations.failed}</p>
    <p>用量观察：已测量 {invocations.measured}；其中明确为零 {invocations.knownZero}；未知 {invocations.unknown}</p>
    <p className="im-help">状态与用量观察可能重叠，不能相加</p>
    <h3>资源用量</h3>
    <dl>
      <dt>向量生成</dt><dd>{data.embedding.associationStatus === 'NOT_APPLICABLE' ? '不适用' : '没有精确的用量关联'}</dd>
      <dt>费用</dt><dd>未记录</dd>
    </dl>
    {data.settledUsage.map(usage => <p key={usage.unit}>已结算 {usage.unit}：{usage.amount}</p>)}
    {data.reservations.map(r => <p key={`${r.status}:${r.unit}`}>
      {reservationLabels[r.status]} · {r.unit}：预留 {r.reserved} / 消耗 {r.consumed}
    </p>)}
    <details>
      <summary>查看原始状态码</summary>
      <p>执行关联：{data.executionStatus}</p>
      <p>队列：{dispatch?.state ?? '无关联'}</p><p>运行：{run?.status ?? '无关联'}</p><p>投递：{delivery?.state ?? '无关联'}</p>
      <p>Embedding：{data.embedding.associationStatus}</p>
    </details>
    {tools.items.length > 0 && <h3>工具调用</h3>}
    {tools.items.map(tool => <p key={tool.id} {...imPageRow}>
      {tool.capabilityCode} v{tool.capabilityVersion} · {toolLabels[tool.status]} <span className="im-help">#{tool.id}</span>
    </p>)}
  </div>;
}
