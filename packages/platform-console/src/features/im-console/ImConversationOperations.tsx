import { imDeliveryLabels, imDispatchLabels } from './imUi';
import { useState } from 'react';
import { Alert, Button, Card, Tag } from 'antd';
import type { ImOperations } from '../../entities/im/operations';
import { imApi } from '../../shared/api/im/imApi';
import { useAbortableTask } from '../../shared/hooks/useAbortableTask';
export function ImConversationOperations({ id, userId }: { id: string; userId: string }) {
  const [open, setOpen] = useState(false); const [data, setData] = useState<ImOperations>(); const task = useAbortableTask();
  async function current(signal: AbortSignal) { const a = await imApi.availability(signal); const c = await imApi.conversation(id, signal); if (!a.enabled || !a.canRead || !a.canReadDiagnostics || c.id !== id || c.mode !== 'HUMAN' || c.handlerId !== userId) throw new Error('仅当前指派的人工处理人可查看所选会话运营数据'); }
  function load() { setOpen(true); setData(undefined); void task.run(async signal => { await current(signal); const result = await imApi.operations(id, signal); if (result.conversationId !== id) throw new Error('运营概览会话不匹配'); await current(signal); return result; }, setData, () => setData(undefined)); }
  return <div className="im-operations"><Button onClick={load} disabled={task.busy}>所选会话运营概览</Button>{open && <Card className="im-panel" title="当前所选会话的运营事实" extra={<Button type="text" onClick={() => { task.cancel(); setOpen(false); setData(undefined); }}>关闭运营概览</Button>}><div className="im-toolbar"><Button onClick={load} disabled={task.busy}>刷新运营概览</Button></div>{task.error && <Alert type="error" showIcon message={task.error} />}{task.busy && <p role="status">核对当前指派与运营数据中</p>}{data && <>
    <p className="im-help">只统计当前选择的授权会话；调度完成与 Agent 执行成功分别计算。</p><section className="im-operations-section"><h2>执行结果</h2><p>Agent 执行总数 {data.runs.total}；成功 {data.runs.succeeded}；失败 {data.runs.failed}；过期 {data.runs.expired}；取消 {data.runs.cancelled}；未完成 {data.runs.unfinished}</p>
    <p>失败事件数 {data.failures} = 准入失败 {data.dispatchAdmissionFailures} + Agent 执行失败 {data.runs.failed} + Agent 执行过期 {data.runs.expired} + 投递拒绝 {data.deliveryRejections}。按事件累计，非去重消息比例；接受结果未知与取消不计入。</p>
    </section><section className="im-operations-section"><h2>接收与人工处理</h2><p>接受结果未知 {data.deliveryUnknownAcceptances}；人工接管 {data.handoffs}；评价修订 {data.feedbackRevisionCount}</p>
    {data.dispatches.map(r => <Tag key={r.state}>调度 {imDispatchLabels[r.state] ?? r.state}：{r.count}</Tag>)}{data.deliveries.map(r => <Tag key={r.state}>投递 {imDeliveryLabels[r.state]}：{r.count}</Tag>)}{data.currentFeedback.map(r => <Tag color={r.state === 'NEGATIVE' ? 'warning' : 'success'} key={r.state}>当前评价 {r.state === 'NEGATIVE' ? '负面反馈' : '正面反馈'}：{r.count}</Tag>)}
    </section><section className="im-operations-section"><h2>延迟与用量</h2>{([['排队延迟',data.queueLatency],['投递延迟',data.deliveryLatency],['实测首字延迟',data.ttft]] as const).map(([label, value]) => <p key={label}>{label}：样本 {value.observedCount}；平均 {value.averageMillis ?? '未知'}；最小 {value.minimumMillis ?? '未知'}；最大 {value.maximumMillis ?? '未知'} ms</p>)}<p className="im-help">货币费用：未记录</p></section>
  </>}</Card>}</div>;
}
