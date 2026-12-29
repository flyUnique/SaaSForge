import { Alert, Button, Descriptions, Space } from 'antd';
import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { getDirectorySyncRun, pageDirectorySyncItems } from '../../shared/api/identitySyncApi';
import type { DirectorySyncItem, DirectorySyncRun } from '../../shared/api/identitySyncApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
export const syncStatusLabels: Record<DirectorySyncRun['status'], string> = { QUEUED: '等待执行', RUNNING: '同步中', COMPLETED: '同步完成', COMPLETED_WITH_ISSUES: '完成，存在待处理项', FAILED: '同步失败' };
const outcomes: Record<DirectorySyncItem['outcome'], string> = { CREATED: '已创建', UPDATED: '已更新', UNCHANGED: '无变化', DEPARTED: '已离职', CONFLICT: '身份冲突', FAILED: '处理失败' };
export function IdentitySyncRunDetails({ runId, onBack }: { runId: string; onBack: () => void }) {
  const requests = useRequestEpoch();
  const back = useRef<HTMLButtonElement>(null);
  useLayoutEffect(() => restoreOverlayFocus(() => back.current), []);
  const [run, setRun] = useState<DirectorySyncRun>(), [items, setItems] = useState<PageResult<DirectorySyncItem>>();
  const [query, setQuery] = useState({ pageNo: 1, pageSize: 20 }), [loading, setLoading] = useState(false), [error, setError] = useState('');
  const load = useCallback(async () => {
    const current = requests.begin('detail'); setLoading(true); setError('');
    try { const [summary, page] = await Promise.all([getDirectorySyncRun(runId), pageDirectorySyncItems(runId, query)]); if (current()) { setRun(summary); setItems(page); } }
    catch { if (current()) setError('同步详情加载失败'); }
    finally { if (current()) setLoading(false); }
  }, [requests, runId, query]);
  useEffect(() => { void load(); }, [load]);
  return <Space direction="vertical" style={{ width: '100%' }}><Space><Button ref={back} onClick={onBack}>返回同步列表</Button><Button onClick={() => void load()} loading={loading}>刷新详情</Button></Space>
    {run && <Descriptions title={`同步详情 · ${syncStatusLabels[run.status]}`} column={{ xs: 1, sm: 2 }} items={[
      { key: 'run', label: '执行记录', children: run.runId }, { key: 'source', label: '来源', children: run.sourceCode },
      { key: 'count', label: '已处理 / 来源总数', children: `${run.processedCount} / ${run.sourceTotal ?? '未知'}` },
      { key: 'scan', label: '完整扫描', children: run.scanComplete ? '是' : '否' },
      { key: 'created', label: '新增 / 更新 / 无变化', children: `${run.createdCount} / ${run.updatedCount} / ${run.unchangedCount}` },
      { key: 'issues', label: '离职 / 冲突 / 失败', children: `${run.departedCount} / ${run.conflictCount} / ${run.failedCount}` }]} />}
    {run?.errorCode && <Alert type="warning" message={`执行异常：${run.errorCode}`} />}
    <DataTableShell
      recordLayout={{ title: 'externalUuid', status: 'outcome' }}
      title="逐项处理结果" loading={loading} error={error} onRetry={() => void load()} dataSource={(items?.items ?? []).map(item => ({ ...item, id: item.itemId }))}
      columns={[{ title: '来源 UUID', dataIndex: 'externalUuid' }, { title: '尝试次数', dataIndex: 'attempt' }, { title: '本地用户 ID', dataIndex: 'userId' }, { title: '结果', key: 'outcome', render: (_, item) => outcomes[item.outcome] }, { title: '异常代码', dataIndex: 'errorCode' }]}
      pagination={{ ...query, total: items?.total ?? 0, onChange: (pageNo, pageSize) => setQuery({ pageNo, pageSize }) }} />
  </Space>;
}
