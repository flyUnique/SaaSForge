import { Alert, Button, Form, Input, Pagination, Select, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';
import type { MessagingResource, MessagingRevision, MessagingScope } from '../../entities/messaging/types';
import { listMessaging, listMessagingRevisions } from '../../shared/api/messagingApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
export type MessagingReferenceSelection = { root: MessagingResource; revision: MessagingRevision; scope: MessagingScope };
export function MessagingRevisionPicker({ kind, owner, onChange }: { kind: 'connections' | 'bindings'; owner: MessagingScope; onChange: (value?: MessagingReferenceSelection) => void }) {
  const requests = useRequestEpoch();
  const [scope, setScope] = useState<MessagingScope>(owner);
  const [keyword, setKeyword] = useState(''); const [query, setQuery] = useState('');
  const [pageNo, setPageNo] = useState(1); const [revisionPage, setRevisionPage] = useState(1);
  const [selectedRevision, setSelectedRevision] = useState<string>();
  const [root, setRoot] = useState<MessagingResource>();
  const [roots, setRoots] = useState<PageResult<MessagingResource>>(); const [revisions, setRevisions] = useState<PageResult<MessagingRevision>>();
  const [loading, setLoading] = useState(false); const [busy, setBusy] = useState(false); const [error, setError] = useState<string>(); const [retry, setRetry] = useState(0);
  useEffect(() => {
    const current = requests.begin('roots'); setLoading(true); setRoots(undefined); setError(undefined);
    void listMessaging(kind, scope, { pageNo, pageSize: 20, keyword: query, status: 'ACTIVE' }).then(result => { if (current()) setRoots(result); }).catch(() => { if (current()) setError('引用目录加载失败，请重试；不会替换为其他范围。'); }).finally(() => { if (current()) setLoading(false); });
    return () => requests.invalidate('roots');
  }, [kind, scope, query, pageNo, requests, retry]);
  useEffect(() => {
    const current = requests.begin('revisions'); setRevisions(undefined); if (!root) return;
    setBusy(true);
    void listMessagingRevisions(kind, scope, root.id, { pageNo: revisionPage, pageSize: 20 }).then(result => { if (current()) setRevisions(result); }).catch(() => { if (current()) setError('修订加载失败，请重试。'); }).finally(() => { if (current()) setBusy(false); });
    return () => requests.invalidate('revisions');
  }, [kind, scope, root, revisionPage, requests, retry]);
  return <Space direction="vertical" style={{ width: '100%' }}>
    {error && <Alert type="error" message={error} action={<Button onClick={() => setRetry(value => value + 1)}>重试</Button>} />}
    <Form.Item label="引用范围"><Select aria-label="引用范围" value={scope} style={{ width: '100%' }} options={(owner === 'GLOBAL' ? ['GLOBAL'] : ['APP', 'GLOBAL']).map(value => ({ value, label: value === 'APP' ? '当前应用' : '全局' }))} onChange={value => { setScope(value); setPageNo(1); setRoot(undefined); setSelectedRevision(undefined); onChange(undefined); }} /></Form.Item>
    <Space.Compact style={{ width: '100%' }}><Input aria-label="引用名称搜索" value={keyword} onChange={event => setKeyword(event.target.value)} onPressEnter={() => { setQuery(keyword.trim()); setPageNo(1); }} placeholder="按名称或编码查找" /><Button onClick={() => { setQuery(keyword.trim()); setPageNo(1); }}>查找</Button></Space.Compact>
    <Form.Item label={kind === 'connections' ? '已启用连接' : '已启用发送目标'}><Select aria-label="引用资源" value={root?.id} loading={loading} style={{ width: '100%' }} placeholder={loading ? '正在加载…' : '请选择资源'} options={roots?.items.map(item => ({ value: item.id, label: `${item.name} (${item.code})` }))} onChange={id => { setRoot(roots?.items.find(item => item.id === id)); setRevisionPage(1); setSelectedRevision(undefined); onChange(undefined); }} /></Form.Item>
    {roots && <Pagination size="small" current={pageNo} pageSize={20} total={roots.total} showSizeChanger={false} onChange={setPageNo} />}
    {root && <><Form.Item label="固定修订"><Select aria-label="固定修订" value={selectedRevision} style={{ width: '100%' }} loading={busy} placeholder="请选择修订" options={revisions?.items.map(item => ({ value: item.id, label: `修订 ${item.revisionNo}${item.id === root.activeRevisionId ? ' · 当前激活' : ' · 历史 / 草稿'}` }))} onChange={id => { setSelectedRevision(id); const revision = revisions?.items.find(item => item.id === id); onChange(revision ? { root, revision, scope } : undefined); }} /></Form.Item>
      {revisions && <Pagination size="small" current={revisionPage} pageSize={20} total={revisions.total} showSizeChanger={false} onChange={setRevisionPage} />}
      <Typography.Text type="secondary">保存时服务端验证该修订已激活且可被引用；已有消息固定原修订。</Typography.Text></>}
  </Space>;
}
