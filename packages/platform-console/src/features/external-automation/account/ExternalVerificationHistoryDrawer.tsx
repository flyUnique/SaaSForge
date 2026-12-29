import { ConsolePagination } from '../../../shared/design/ConsolePagination';
import { Alert, Button, Empty, Space, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import type { ExternalSiteAccount } from '../../../entities/external-automation/types';
import type { AsyncJobSummary } from '../../../entities/async-job/types';
import { listAsyncJobs } from '../../../shared/api/asyncJobApi';
import type { PageResult } from '../../../shared/api/pageTypes';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';

export function ExternalVerificationHistoryDrawer({ account, onClose, onSelect }: {
  account: ExternalSiteAccount; onClose: () => void; onSelect: (jobId: string) => void;
}) {
  const requests = useRequestEpoch();
  const [pageNo, setPageNo] = useState(1);
  const [page, setPage] = useState<PageResult<AsyncJobSummary>>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const load = useCallback(async () => {
    const isCurrent = requests.begin('history');
    setLoading(true); setError(undefined); setPage(undefined);
    try {
      const result = await listAsyncJobs({ jobType: 'external-account-verify', bizType: 'external-site-account', bizId: account.accountId, pageNo, pageSize: 20 });
      if (isCurrent()) setPage(result);
    } catch (failure) {
      if (isCurrent()) setError(failure instanceof Error ? failure.message : '验证任务列表读取失败');
    } finally { if (isCurrent()) setLoading(false); }
  }, [requests, account.accountId, pageNo]);
  useEffect(() => { void load(); }, [load]);
  return <DetailDrawer open title={`验证记录 · ${account.accountAlias}`} width={640} onClose={onClose} destroyOnHidden>
    <Space direction="vertical" style={{ width: '100%' }}>
      <Button loading={loading} onClick={() => void load()}>刷新验证记录</Button>
      {error && <Alert type="error" showIcon message={error} />}
      {!loading && !error && !page?.items.length && <Empty description="暂无当前账号的验证任务" />}
      {page?.items.map(job => <Space key={job.jobId} wrap>
        <Typography.Text>{job.status} · {job.createdAt}</Typography.Text>
        <Button onClick={() => onSelect(job.jobId)}>查看任务 {job.jobId}</Button>
      </Space>)}
      {(page || loading) && <ConsolePagination key="history-pagination" loading={loading} current={page?.pageNo}
        pageSize={20} total={page?.total ?? 0} showSizeChanger={false} onChange={setPageNo} showTotal={total => `共 ${total} 条验证任务`} />}
    </Space>
  </DetailDrawer>;
}
