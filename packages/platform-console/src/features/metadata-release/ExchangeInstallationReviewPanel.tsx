import { CopyableText, CopyButton } from '../../shared/design/CopyableText';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { Alert, Button, Card, Checkbox, Descriptions, Input, List, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { decideExchangeInstallationCandidate, listExchangeInstallationCandidates, submitExchangeInstallationCandidate } from '../../shared/api/exchangeInstallationReviewApi';
import type { ExchangeInstallationCandidate, ExchangeInstallationCandidatePage } from '../../shared/api/exchangeInstallationReviewApi';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

type Props = {
  installationId: string; contextKey: string; onChanged?: () => void;
  onContinueInstallation?: () => Promise<void>;
};
const stateLabels = { NOT_SUBMITTED: '待提交', PENDING: '待审核', APPROVED: '审核通过', REJECTED: '已驳回' };
const typeLabels = { EXCHANGE_DATA_SOURCE: '数据源', EXCHANGE_QUERY_VERSION: '查询', EXCHANGE_TEMPLATE: '导入导出模板' };

export function ExchangeInstallationReviewPanel({ installationId, contextKey, onChanged, onContinueInstallation }: Props) {
  const [page, setPage] = useState<ExchangeInstallationCandidatePage>();
  const [pageNo, setPageNo] = useState(1);
  const [selected, setSelected] = useState<ExchangeInstallationCandidate>();
  const [reason, setReason] = useState('');
  const [override, setOverride] = useState(false);
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const [time, setTime] = useState(Date.now());
  const sequence = useRef(0);
  const lock = useSubmissionLock();

  useEffect(() => { setPageNo(1); setSelected(undefined); setReason(''); setOverride(false); }, [installationId, contextKey]);
  useEffect(() => {
    const seq = ++sequence.current;
    setPage(undefined); setError(undefined); setLoading(true);
    void listExchangeInstallationCandidates(installationId, pageNo).then((value) => {
      if (seq === sequence.current) { setPage(value); setSelected((current) => current && value.items.find((item) => item.versionId === current.versionId)); }
    }).catch((caught) => { if (seq === sequence.current) setError(message(caught, '安装候选加载失败')); })
      .finally(() => { if (seq === sequence.current) setLoading(false); });
    return () => { sequence.current += 1; };
  }, [installationId, contextKey, pageNo, refresh]);
  useEffect(() => { const timer = window.setInterval(() => setTime(Date.now()), 1000); return () => window.clearInterval(timer); }, []);

  function updated(value: ExchangeInstallationCandidate) {
    setPage((current) => current && { ...current, items: current.items.map((item) => item.versionId === value.versionId ? value : item) });
    setSelected(value); onChanged?.();
  }
  async function submit() {
    if (!selected) return;
    const subject = selected;
    const seq = sequence.current;
    await lock.run(async () => {
      setError(undefined);
      try { const value = await submitExchangeInstallationCandidate(installationId, subject.versionId, subject.subjectDigest); if (seq === sequence.current) updated(value); }
      catch (caught) { if (seq === sequence.current) setError(message(caught, '候选提交失败')); }
    });
  }
  async function decide(outcome: 'APPROVED' | 'REJECTED') {
    if (!selected) return;
    const subject = selected;
    const seq = sequence.current;
    await lock.run(async () => {
      setError(undefined);
      try {
        const value = await decideExchangeInstallationCandidate(installationId, subject.versionId, {
          subjectDigest: subject.subjectDigest, outcome, superAdministratorOverride: override, reason: reason.trim() || undefined
        });
        if (seq === sequence.current) updated(value);
      } catch (caught) { if (seq === sequence.current) setError(message(caught, '候选审核失败')); }
    });
  }
  async function continueInstallation() {
    const seq = sequence.current;
    await lock.run(async () => {
      setError(undefined);
      try { await onContinueInstallation?.(); if (seq === sequence.current) setRefresh((value) => value + 1); }
      catch (caught) { if (seq === sequence.current) setError(message(caught, '继续安装失败')); }
    });
  }
  const valid = selected?.validationState === 'VALID' && Boolean(selected.validationExpiresAt && Date.parse(selected.validationExpiresAt) > time);
  const decisionAllowed = selected?.review.state === 'PENDING' && (selected.canReview || (selected.canOverride && override && Boolean(reason.trim())));
  return <Card className="metadata-installation-review" title="数据交换候选审核" extra={<Space wrap>
    <Button disabled={loading || lock.pending} onClick={() => setRefresh((value) => value + 1)}>刷新候选</Button>
    {onContinueInstallation && <Button loading={lock.pending} disabled={loading} onClick={() => void continueInstallation()}>重新校验并继续安装</Button>}
  </Space>}>
    <Typography.Paragraph type="secondary">核对目标环境中的候选内容与绑定后提交审核。审核者须与创建者、最后编辑者和提交者不同；通过审核后继续安装。</Typography.Paragraph>
    {error && !selected && <Alert type="error" showIcon message={error} />}
    <List loading={loading} dataSource={page?.items ?? []} locale={{ emptyText: '没有可查看的 Exchange 安装候选' }}
      pagination={page ? { current: pageNo, pageSize: 10, total: Number(page.total), showSizeChanger: false,
        onChange: (value) => { setSelected(undefined); setPageNo(value); } } : false}
      renderItem={(item) => <List.Item key={item.versionId} actions={[<Button key="review" disabled={lock.pending} onClick={() => {
        setSelected(item); setReason(''); setOverride(false); setError(undefined);
      }}>查看并审核</Button>]}><List.Item.Meta title={<Space wrap><Typography.Text>{item.resourceCode}</Typography.Text>
        <Tag>{typeLabels[item.resourceType]}</Tag><Tag color={item.review.state === 'APPROVED' ? 'success' : item.review.state === 'REJECTED' ? 'error' : 'gold'}>{stateLabels[item.review.state]}</Tag>
      </Space>} description={`候选版本 ${item.versionId} · ${item.owner.scope === 'APP' ? '应用共享' : '租户 ' + item.owner.tenantId}`} /></List.Item>} />
    <Drawer title={selected ? `审核 ${selected.resourceCode}` : '安装候选审核'} open={Boolean(selected)} width={720}
      closable={!lock.pending} maskClosable={!lock.pending} keyboard={!lock.pending} onClose={() => setSelected(undefined)}
      footer={<Space wrap>
        <Button disabled={lock.pending} onClick={() => setSelected(undefined)}>关闭</Button>
        {selected?.review.state === 'NOT_SUBMITTED' && <Button type="primary" loading={lock.pending} disabled={!selected.canSubmit || !valid} onClick={() => void submit()}>提交独立审核</Button>}
        {selected?.review.state === 'PENDING' && <>
          <Button danger loading={lock.pending} disabled={!decisionAllowed} onClick={() => void decide('REJECTED')}>驳回候选</Button>
          <Button type="primary" loading={lock.pending} disabled={!decisionAllowed || !valid} onClick={() => void decide('APPROVED')}>审核通过</Button>
        </>}
      </Space>}>
      {selected && <Space direction="vertical" style={{ width: '100%' }} size="middle">
        {error && <Alert type="error" showIcon message={error} />}
        {!valid && <Alert type="warning" showIcon message="目标校验尚未通过或已过期" description="重新校验并继续安装后，刷新候选再提交或通过审核。" />}
        <Descriptions size="small" column={{ xs: 1, sm: 2 }} bordered>
          <Descriptions.Item label="候选版本"><CopyableText label="候选版本" value={selected.versionId} /></Descriptions.Item>
          <Descriptions.Item label="目标资源">{selected.resourceId}</Descriptions.Item>
          <Descriptions.Item label="审核状态">{stateLabels[selected.review.state]}</Descriptions.Item>
          <Descriptions.Item label="创建者 / 最后编辑者">{selected.createdBy} / {selected.lastEditedBy}</Descriptions.Item>
          {selected.review.submittedBy && <Descriptions.Item label="提交者">{selected.review.submittedBy}</Descriptions.Item>}
          {selected.review.reviewedBy && <Descriptions.Item label="审核者">{selected.review.reviewedBy} · {selected.review.authority === 'SUPER_ADMIN_OVERRIDE' ? '超级管理员例外' : '独立审核'}</Descriptions.Item>}
          {selected.review.reason && <Descriptions.Item label="审核记录">{selected.review.reason}</Descriptions.Item>}
          <Descriptions.Item label="校验有效期">{selected.validationExpiresAt ?? '尚未校验'}</Descriptions.Item>
          <Descriptions.Item label="审核对象摘要" span="filled"><CopyableText code style={{ overflowWrap: 'anywhere' }} label="审核对象摘要" value={selected.subjectDigest} /></Descriptions.Item>
        </Descriptions>
        <Card size="small" title="目标候选内容与绑定">
          <Typography.Paragraph
            style={{ fontFamily: 'monospace', whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', maxHeight: 360, overflow: 'auto', margin: 0 }}
          >
            {selected.inputJson}
            <CopyButton label="目标候选内容与绑定" value={selected.inputJson} />
          </Typography.Paragraph>
        </Card>
        {selected.review.state === 'PENDING' && <>
          {!selected.canReview && <Alert type="info" showIcon message="当前操作人不能进行普通独立审核" description="请由具备相应审核权限且未参与创建、编辑或提交的操作人审核。" />}
          {selected.canOverride && <Checkbox checked={override} disabled={lock.pending} onChange={(event) => setOverride(event.target.checked)}>使用超级管理员审核例外</Checkbox>}
          {override && <Alert type="warning" showIcon message="例外将记录实际审核者与原因" description="请说明参与者审核的原因与已完成的核实工作。" />}
          <label htmlFor="exchange-review-reason">审核意见</label>
          <Input.TextArea id="exchange-review-reason" value={reason} maxLength={2000} showCount disabled={lock.pending} rows={3}
            placeholder={override ? '填写使用审核例外的原因' : '记录已核实的内容或驳回原因'} onChange={(event) => setReason(event.target.value)} />
        </>}
      </Space>}
    </Drawer>
  </Card>;
}

function message(value: unknown, fallback: string) { return value instanceof Error ? value.message : fallback; }
