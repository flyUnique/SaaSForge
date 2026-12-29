import { ConsolePagination } from '../../shared/design/ConsolePagination';
import { Alert, Button, Form, Input, Select, Space, Typography } from 'antd';
import { useCallback, useMemo, useState } from 'react';

import type { MessagingResource, MessagingRevision, MessagingScope } from '../../entities/messaging/types';
import { listMessaging, listMessagingRevisions } from '../../shared/api/messagingApi';
import type { PageQuery } from '../../shared/api/pageTypes';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { usePaginationState } from '../../shared/hooks/usePaginationState';

export type MessagingReferenceSelection = { root: MessagingResource; revision: MessagingRevision; scope: MessagingScope };

type PickerProps = {
  kind: 'connections' | 'bindings';
  owner: MessagingScope;
  onChange: (value?: MessagingReferenceSelection) => void;
};

export function MessagingRevisionPicker({ kind, owner, onChange }: PickerProps) {
  const [scope, setScope] = useState<MessagingScope>(owner);
  const [keyword, setKeyword] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [root, setRoot] = useState<MessagingResource>();
  const [selectedRevision, setSelectedRevision] = useState<string>();
  const resourceName = kind === 'connections' ? '连接' : '发送目标';
  const { pageQuery, setPage } = usePaginationState();
  const { pageQuery: revisionQuery, setPage: setRevisionPage } = usePaginationState();
  const query = useMemo(() => ({
    ...pageQuery, keyword: submitted || undefined, status: 'ACTIVE'
  }), [pageQuery, submitted]);
  const load = useCallback((criteria: typeof query) => listMessaging(kind, scope, criteria), [kind, scope]);
  const roots = usePageRequest(true, load, query, '引用目录加载失败，请重试。', setPage);
  const loadRevisions = useCallback(async (criteria: PageQuery) => {
    if (!root) throw new Error('请选择资源');
    return listMessagingRevisions(kind, scope, root.id, criteria);
  }, [kind, scope, root]);
  const revisions = usePageRequest(
    Boolean(root), loadRevisions, revisionQuery, '修订加载失败，请重试。', setRevisionPage
  );

  function selectRoot(next?: MessagingResource) {
    setRoot(next);
    setSelectedRevision(undefined);
    setRevisionPage(1);
    if (root || next) onChange(undefined);
  }

  function search() {
    setSubmitted(keyword.trim());
    setPage(1);
    selectRoot();
  }

  return <Space direction="vertical" style={{ width: '100%' }}>
    <Form.Item label="引用范围">
      <Select
        aria-label="引用范围"
        value={scope}
        style={{ width: '100%' }}
        options={(owner === 'GLOBAL' ? ['GLOBAL'] : ['APP', 'GLOBAL']).map(value => ({
          value, label: value === 'APP' ? '当前应用' : '全局'
        }))}
        onChange={value => { setScope(value); setPage(1); selectRoot(); }}
      />
    </Form.Item>
    <Space.Compact style={{ width: '100%' }}>
      <Input
        aria-label="引用名称搜索"
        value={keyword}
        onChange={event => setKeyword(event.target.value)}
        onPressEnter={event => { event.preventDefault(); search(); }}
        placeholder="按名称或编码查找"
      />
      <Button onClick={search}>查找</Button>
    </Space.Compact>
    {roots.error && (
      <Alert type="error" message={roots.error} action={<Button onClick={() => void roots.reload()}>重试</Button>} />
    )}
    <Form.Item label={`已启用${resourceName}`}>
      <Select
        aria-label="引用资源"
        value={root?.id}
        loading={roots.loading}
        disabled={roots.page.items.length ? undefined : true}
        placeholder={roots.loading ? '正在加载…' : roots.hasResult && !roots.page.items.length
          ? `没有符合条件的${resourceName}` : '请选择资源'}
        style={{ width: '100%' }}
        options={roots.page.items.map(item => ({ value: item.id, label: `${item.name} (${item.code})` }))}
        onChange={id => selectRoot(roots.page.items.find(item => item.id === id))}
      />
    </Form.Item>
    <ConsolePagination
      loading={roots.loading}
      aria-label="引用资源分页"
      size="small"
      current={pageQuery.pageNo}
      pageSize={pageQuery.pageSize}
      total={roots.page.total}
      hideOnSinglePage
      showSizeChanger={false}
      onChange={page => { setPage(page); selectRoot(); }}
    />
    {root && <>
      {revisions.error && (
        <Alert type="error" message={revisions.error} action={<Button onClick={() => void revisions.reload()}>重试</Button>} />
      )}
      <Form.Item label="固定修订">
        <Select
          aria-label="固定修订"
          value={selectedRevision}
          style={{ width: '100%' }}
          loading={revisions.loading}
          disabled={revisions.page.items.length ? undefined : true}
          placeholder="请选择修订"
          options={revisions.page.items.map(item => ({
            value: item.id,
            label: `修订 ${item.revisionNo}${item.id === root.activeRevisionId ? ' · 当前激活' : ' · 历史 / 草稿'}`
          }))}
          onChange={id => {
            setSelectedRevision(id);
            const revision = revisions.page.items.find(item => item.id === id);
            onChange(revision ? { root, revision, scope } : undefined);
          }}
        />
      </Form.Item>
      <ConsolePagination
        loading={revisions.loading}
        aria-label="固定修订分页"
        size="small"
        current={revisionQuery.pageNo}
        pageSize={revisionQuery.pageSize}
        total={revisions.page.total}
        hideOnSinglePage
        showSizeChanger={false}
        onChange={page => { setRevisionPage(page); setSelectedRevision(undefined); onChange(undefined); }}
      />
      <Typography.Text type="secondary">保存时服务端验证该修订已激活且可被引用；已有消息固定原修订。</Typography.Text>
    </>}
  </Space>;
}
