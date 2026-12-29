import { Alert, Button, Input, Modal, Radio, Space } from 'antd';
import type { InputRef } from 'antd';
import { useRef, useState } from 'react';
import { usePageStepFocus } from '../../shared/hooks/usePageStepFocus';
import { Link } from 'react-router-dom';
import { bindDirectoryIdentity, searchGlobalUserCandidates } from '../../shared/api/identitySyncApi';
import type { DirectoryIdentity, GlobalUserCandidate } from '../../shared/api/identitySyncApi';
import type { PageResult } from '../../shared/api/pageTypes';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';

export function IdentityBindingDialog({
  identity, open = true, afterClose, focusTriggerAfterClose = true, onClose, onBound, onBindingFailure
}: {
  identity: DirectoryIdentity;
  open?: boolean;
  afterClose?: () => void;
  focusTriggerAfterClose?: boolean;
  onClose: () => void;
  onBound: () => void;
  onBindingFailure?: (identity: DirectoryIdentity, userId: string, reason: unknown) =>
    Promise<'unbound' | 'closed' | 'rejected'>;
}) {
  const searchInput = useRef<InputRef>(null);
  const requests = useRequestEpoch(), lock = useSubmissionLock();
  const [keyword, setKeyword] = useState('');
  const [candidates, setCandidates] = useState<PageResult<GlobalUserCandidate>>();
  const { items: users = [], pageNo = 1, hasNext = false } = candidates ?? {};
  const [selected, setSelected] = useState<string>(), [loading, setLoading] = useState(false), [error, setError] = useState('');
  const [failedPage, setFailedPage] = useState<number>();
  const { pager } = usePageStepFocus(loading);

  function changeKeyword(value: string) {
    setFailedPage(undefined);
    requests.invalidate('search');
    setKeyword(value);
    setSelected(undefined);
    setCandidates(undefined);
    setError('');
    setLoading(false);
  }
  async function search(page = 1) {
    if (loading || lock.pending || !open) return;
    setFailedPage(undefined);
    const current = requests.begin('search'); setLoading(true); setError(''); setSelected(undefined);
    try {
      const result = await searchGlobalUserCandidates({ pageNo: page, pageSize: 20, keyword });
      if (current()) setCandidates(result);
    }
    catch { if (current()) { setCandidates(undefined); setFailedPage(page); setError('用户搜索失败，请重试'); } }
    finally { if (current()) setLoading(false); }
  }
  function submit() {
    if (!selected || !users.some(user => user.userId === selected) || loading) return;
    void lock.run(async () => {
      const current = requests.begin('bind'); setError('');
      try { await bindDirectoryIdentity(identity.sourceCode, identity.externalUuid, selected); if (current()) onBound(); }
      catch (reason) {
        if (!current()) return;
        const result = await onBindingFailure?.(identity, selected, reason);
        if (!current() || result === 'closed') return;
        setError(result === 'unbound' ? '当前尚未绑定，已保留所选用户，请确认后重试。' : '绑定失败，请检查用户状态或身份冲突后重试');
      }
    });
  }
  return (
    <Modal
      open={open}
      title="绑定本地用户"
      onCancel={onClose}
      afterClose={afterClose}
      afterOpenChange={(visible) => {
        if (visible && !document.activeElement?.matches('button, input, textarea, a')) searchInput.current?.focus();
      }}
      focusTriggerAfterClose={focusTriggerAfterClose}
      closable={!lock.pending}
      keyboard={!lock.pending}
      maskClosable={!lock.pending}
      styles={{ body: { display: 'flex', flexDirection: 'column', gap: 12 } }}
      footer={<Space>
        <Button onClick={onClose} disabled={lock.pending}>取消</Button>
        <Button type="primary" loading={lock.pending} disabled={!selected || loading} onClick={submit}>确认绑定</Button>
      </Space>}
    >
      <Alert type="info" message="仅建立登录身份关联，不分配租户或角色"
        description={<>绑定后请到<Link to="/platform/tenants">租户管理</Link>配置用户授权。</>} />
      <span>来源 UUID：{identity.externalUuid}</span>
      <div style={{ display: 'flex', gap: 8 }}>
        <Input aria-label="搜索本地用户" placeholder="搜索本地用户名或姓名"
          ref={searchInput} value={keyword} disabled={lock.pending}
          onChange={event => changeKeyword(event.target.value)}
          onPressEnter={event => { if (!event.nativeEvent.isComposing) void search(); }}
        />
        <Button onClick={() => void search()} loading={loading} disabled={lock.pending}>搜索用户</Button>
      </div>
      {error && <Alert type="error" message={error} />}
      {users.length > 0 && (
        <Radio.Group key={pageNo} aria-label="候选本地用户" value={selected}
          onChange={event => setSelected(event.target.value)} disabled={lock.pending || loading}
          style={{ overflowY: 'auto', maxHeight: 340, minHeight: 48, padding: 4 }}>
          <Space direction="vertical">
            {users.map(user => (
              <Radio key={user.userId} value={user.userId} style={{ overflowWrap: 'anywhere' }}>
                {user.displayName}（{user.username}）
              </Radio>
            ))}
          </Space>
        </Radio.Group>
      )}
      {!loading && !error && users.length === 0 && (
        <span>{candidates ? '未找到匹配的本地用户。' : '请搜索并选择有效的本地内部用户。'}</span>
      )}
      <Space wrap {...pager}>
        <Button disabled={pageNo === 1 || loading || lock.pending} onClick={() => void search(pageNo - 1)}>上一页</Button>
        {candidates && users.length > 0 && (
          <span aria-live="polite">第 {pageNo} / {candidates.totalPages} 页</span>
        )}
        <Button disabled={!hasNext || loading || lock.pending} onClick={() => void search(pageNo + 1)}>下一页</Button>
        {failedPage !== undefined && (
          <Button onClick={() => {
            searchInput.current?.focus();
            void search(failedPage);
          }}>重试</Button>
        )}
      </Space>
    </Modal>
  );
}
