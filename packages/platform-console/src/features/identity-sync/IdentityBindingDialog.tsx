import { Alert, Button, Input, Modal, Radio, Space } from 'antd';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { bindDirectoryIdentity, searchGlobalUserCandidates } from '../../shared/api/identitySyncApi';
import type { DirectoryIdentity, GlobalUserCandidate } from '../../shared/api/identitySyncApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

export function IdentityBindingDialog({ identity, onClose, onBound }: { identity: DirectoryIdentity; onClose: () => void; onBound: () => void }) {
  const requests = useRequestEpoch(), lock = useSubmissionLock();
  const [keyword, setKeyword] = useState('');
  const [candidates, setCandidates] = useState<PageResult<GlobalUserCandidate>>();
  const { items: users = [], pageNo = 1, hasNext = false } = candidates ?? {};
  const [selected, setSelected] = useState<string>(), [loading, setLoading] = useState(false), [error, setError] = useState('');
  function changeKeyword(value: string) {
    requests.invalidate('search');
    setKeyword(value);
    setSelected(undefined);
    setCandidates(undefined);
    setError('');
    setLoading(false);
  }
  async function search(page = 1) {
    const current = requests.begin('search'); setLoading(true); setError(''); setSelected(undefined);
    try {
      const result = await searchGlobalUserCandidates({ pageNo: page, pageSize: 20, keyword });
      if (current()) setCandidates(result);
    }
    catch { if (current()) { setCandidates(undefined); setError('用户搜索失败，请重试'); } }
    finally { if (current()) setLoading(false); }
  }
  function submit() {
    if (!selected || !users.some(user => user.userId === selected) || loading) return;
    void lock.run(async () => {
      const current = requests.begin('bind'); setError('');
      try { await bindDirectoryIdentity(identity.sourceCode, identity.externalUuid, selected); if (current()) onBound(); }
      catch { if (current()) setError('绑定失败，请检查用户状态或身份冲突后重试'); }
    });
  }
  return <Modal open title="绑定本地用户" onCancel={onClose} closable={!lock.pending} keyboard={!lock.pending} maskClosable={!lock.pending}
    footer={<Space><Button onClick={onClose} disabled={lock.pending}>取消</Button><Button type="primary" loading={lock.pending} disabled={!selected || loading} onClick={submit}>确认绑定</Button></Space>}>
    <Alert type="info" message="仅建立登录身份关联，不分配租户或角色" description={<>绑定后请到<Link to="/platform/tenants">租户管理</Link>配置用户授权。</>} />
    <p>来源 UUID：{identity.externalUuid}</p>
    <Space wrap><Input aria-label="搜索本地用户" placeholder="搜索本地用户名或姓名" value={keyword} disabled={lock.pending} onChange={e => changeKeyword(e.target.value)} />
      <Button onClick={() => void search()} loading={loading} disabled={lock.pending}>搜索用户</Button></Space>
    {error && <Alert type="error" message={error} />}
    <Radio.Group value={selected} onChange={e => setSelected(e.target.value)} disabled={lock.pending || loading}>
      <Space direction="vertical">{users.map(user => <Radio key={user.userId} value={user.userId}>{user.displayName}（{user.username}）</Radio>)}</Space>
    </Radio.Group>
    {!loading && !error && users.length === 0 && <p>{candidates ? '未找到匹配的本地用户。' : '请搜索并选择有效的本地内部用户。'}</p>}
    <Space><Button disabled={pageNo === 1 || loading || lock.pending} onClick={() => void search(pageNo - 1)}>上一页</Button><Button disabled={!hasNext || loading || lock.pending} onClick={() => void search(pageNo + 1)}>下一页</Button></Space>
  </Modal>;
}
