import { CopyableText } from '../../shared/design/CopyableText';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Collapse, Descriptions, Form, Input, List, Select, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { getNotificationHttpDetail, reconcileNotificationHttp } from '../../shared/api/notificationHttpApi';
import type { HttpReconciliationDecision, NotificationHttpDetail } from '../../shared/api/notificationHttpApi';
import type { MessageDeliveryStatus } from '../../shared/api/notificationApi';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

type Props = { deliveryId: string; status: MessageDeliveryStatus; canReconcile: boolean; onChanged: () => void };
type DecisionValues = { decision: HttpReconciliationDecision; evidenceReference: string };
const labels: Record<HttpReconciliationDecision,string> = {
  CONFIRM_ACCEPTED: '确认已接受，仅更新本地结果', CONTINUE_UNKNOWN: '继续保留未知', ABANDON: '放弃此投递，保留未知事实', RESUME_NOT_ACCEPTED: '凭可验证的未受理证明恢复发送'
};
export function NotificationHttpDeliveryDetail({ deliveryId, status, canReconcile, onChanged }: Props) {
  const [detail, setDetail] = useState<NotificationHttpDetail>();
  const [error, setError] = useState<string>();
  const [form] = Form.useForm<DecisionValues>();
  const epochs = useRequestEpoch();
  const lock = useSubmissionLock();
  const actionKey = useRef<string>();
  const load = useCallback(async () => {
    const current = epochs.begin('detail');
    try { const next = await getNotificationHttpDetail(deliveryId); if (current()) { setDetail(next); setError(undefined); } }
    catch (failure) { if (current()) setError(failure instanceof Error ? failure.message : '发送事实加载失败'); }
  }, [deliveryId, epochs]);
  useEffect(() => { setDetail(undefined); actionKey.current = undefined; void load(); return () => { epochs.invalidate('detail'); epochs.invalidate('reconcile'); }; }, [epochs, load]);
  async function submit(values: DecisionValues) {
    if (!detail) return;
    const current = epochs.begin('reconcile');
    actionKey.current ??= globalThis.crypto.randomUUID();
    const key = actionKey.current;
    await lock.run(async () => {
      try {
        const next = await reconcileNotificationHttp(deliveryId, { expectedVersion:detail.binding.versionNo, actionKey:key,
          decision:values.decision, evidenceReference:values.evidenceReference.trim() });
        if (current()) { setDetail(next); setError(undefined); actionKey.current = undefined; onChanged(); }
      } catch (failure) { if (current()) setError(failure instanceof Error ? failure.message : '核对提交失败'); }
    });
  }
  return <Space direction="vertical" size={12} style={{ width:'100%' }}>
    {error && <Alert type="error" showIcon message={error} />}
    {status === 'UNKNOWN' && <Alert type="warning" showIcon message="自动重试已停止，远端效果待核对"
      description="普通派发和通用任务重试不能解除保护。需要依据原调用核对；无可验证的终态未受理证明时不能恢复发送。" />}
    {detail ? <>
      <Typography.Link href={`/platform/async-jobs?jobId=${encodeURIComponent(detail.binding.activeJobId)}`}>异步任务 {detail.binding.activeJobId}</Typography.Link>
      <Alert type="info" showIcon message="SENT 表示 HTTP 接收端已接受；任务完成不表示业务送达或处理完成。" />
      <Collapse size="small" items={[
        ...(status === 'UNKNOWN' && canReconcile ? [{
          key: 'reconciliation',
          label: '记录核对',
          children: (
            <Form form={form} layout="vertical" scrollToFirstError={{ focus: true }} initialValues={{ decision: 'CONFIRM_ACCEPTED' }}
              disabled={lock.pending} onValuesChange={() => { actionKey.current = undefined; }} onFinish={values => void submit(values)}>
              <Form.Item label="核对结论" name="decision" rules={[{ required: true }]}>
                <Select options={(Object.entries(labels) as Array<[HttpReconciliationDecision, string]>)
                  .filter(([value]) => value !== 'RESUME_NOT_ACCEPTED' || detail.safeResumeAvailable)
                  .map(([value, label]) => ({ value, label }))} />
              </Form.Item>
              <Form.Item label="核对依据" name="evidenceReference" rules={[{ required: true, whitespace: true, message: '请填写与原幂等键或调用关联的依据' }]}>
                <Input.TextArea rows={2} maxLength={1000} placeholder={`例如关联 ${detail.binding.idempotencyKey} 的接收方记录或工单引用`} />
              </Form.Item>
              <Button type="primary" htmlType="submit" loading={lock.pending}>提交核对</Button>
            </Form>
          )
        }] : []),
        {
          key: 'delivery-attempts',
          label: `发送事实与尝试（${detail.attempts.length}）`,
          children: (
            <Space direction="vertical" size={8} style={{ width: '100%' }}>
              <Descriptions size="small" column={{ xs: 1, sm: 2 }} bordered>
                <Descriptions.Item label="接收目标">{detail.binding.origin}{detail.binding.finalPath}</Descriptions.Item>
                <Descriptions.Item label="固定幂等键">{detail.binding.idempotencyKey}</Descriptions.Item>
                <Descriptions.Item label="执行代次">{detail.binding.generation}</Descriptions.Item>
                <Descriptions.Item label="固定截止">{detail.binding.generationDeadline}</Descriptions.Item>
                <Descriptions.Item label={detail.binding.secret ? '密文内容承诺' : '请求摘要'} span="filled"><CopyableText label={detail.binding.secret ? '密文内容承诺' : '请求摘要'} value={detail.binding.bodyDigest} /></Descriptions.Item>
              </Descriptions>
              <ResponsiveTable recordLayout={{ title: 'generation', showTitleLabel: true, status: 'phase' }} rowKey="id" size="small" pagination={false} scroll={{ x: 'max-content' }} dataSource={detail.attempts} columns={[
                { title: '代次', dataIndex: 'generation' }, { title: '物理尝试', dataIndex: 'physicalAttempt' },
                { title: '发送阶段', dataIndex: 'phase' }, { title: 'HTTP 状态', dataIndex: 'statusCode', render: value => value ?? '—' },
                { title: '结果摘要', dataIndex: 'resultDigest', ellipsis: true, render: value => value ?? '—' }
              ]} />
            </Space>
          )
        },
        ...(detail.actions.length ? [{
          key: 'reconciliation-history',
          label: `核对记录（${detail.actions.length}）`,
          children: <List size="small" rowKey="id" dataSource={detail.actions} renderItem={action => (
            <List.Item>
              <List.Item.Meta title={labels[action.decision]} description={<Space direction="vertical" size={4}>
                <Space wrap><Typography.Text type="secondary">{action.occurredAt}</Typography.Text><Typography.Text type="secondary">用户 {action.actorId}</Typography.Text></Space>
                <Typography.Text style={{ overflowWrap: 'anywhere' }}>{action.evidenceReference}</Typography.Text>
              </Space>} />
            </List.Item>
          )} />
        }] : [])
      ]} />
    </> : !error ? <Typography.Text type="secondary">发送事实加载中</Typography.Text> : null}
    <Button loading={lock.pending} onClick={() => { void load(); onChanged(); }}>刷新发送事实</Button>
  </Space>;
}
