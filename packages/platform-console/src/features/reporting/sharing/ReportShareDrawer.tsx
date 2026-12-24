import { usePublicRoute } from '../../../shared/hooks/usePublicRoute';
import { CopyOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Form, Input, Radio, Space, Spin, Tag, Typography, type InputRef } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';

import type { ReportPresentation, ReportSnapshotId } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotShareView } from '../../../entities/reporting/shareTypes';
import { DEFAULT_PAGE_SIZE } from '../../../shared/api/pageTypes';
import { reportingApi } from '../../../shared/api/reportingApi';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { formatDateTime } from '../../../shared/utils/dateTime';
import './ReportShareDrawer.css';

type ShareProps = {
  snapshotId: ReportSnapshotId;
  viewType: ReportPresentation['viewType'];
  onClose: () => void;
};

export function ReportShareDrawer(props: ShareProps) {
  return <ShareEditor key={`${props.snapshotId}:${props.viewType}`} {...props} />;
}

function ShareEditor({ snapshotId, viewType, onClose }: ShareProps) {
  const shareBasePath = usePublicRoute('/share/reports/');
  const requests = useRequestEpoch();
  const submission = useSubmissionLock();
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const input = useRef<InputRef>(null);
  const created = useRef(0);
  const [hours, setHours] = useState<number>();
  const [link, setLink] = useState<{ id: string; url: string; expiresAt: string }>();
  const [shares, setShares] = useState<ReportSnapshotShareView[]>([]);
  const [nextPage, setNextPage] = useState<number>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [listError, setListError] = useState<string>();
  const [now, setNow] = useState(Date.now);

  const reload = useCallback(async (pageNo = 1) => {
    const isCurrent = requests.begin('list');
    const atStart = created.current;
    setLoading(true);
    setListError(undefined);
    try {
      const page = await reportingApi.listSnapshotShares(snapshotId, { pageNo, pageSize: DEFAULT_PAGE_SIZE });
      if (!isCurrent()) return;
      if (page.items.some(item => item.snapshotId !== snapshotId)) throw new Error('分享记录与当前快照不一致');
      // A pending history read may predate a link just created in this drawer.
      const added = created.current - atStart;
      setShares(previous => {
        const keep = pageNo === 1 ? previous.slice(0, added) : previous;
        const items = [...keep, ...page.items.map(item => ({ ...item, token: undefined }))];
        return [...new Map(items.map(item => [item.id, item])).values()];
      });
      setNextPage(page.hasNext ? page.pageNo + 1 : undefined);
      setLink(previous => {
        if (!previous) return;
        const item = page.items.find(item => item.id === previous.id);
        return item?.status === 'REVOKED' || (!item && !added && pageNo === 1 && !page.hasNext) ? undefined : previous;
      });
    } catch (caught) {
      if (isCurrent()) setListError(caught instanceof Error ? caught.message : '分享记录加载失败');
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [requests, snapshotId]);
  useEffect(() => { void reload(); }, [reload]);
  useEffect(() => {
    const remaining = shares.filter(share => share.status === 'ACTIVE')
      .map(share => Date.parse(share.expiresAt) - now).filter(time => time > 0);
    if (!remaining.length) return;
    const timer = window.setTimeout(() => setNow(Date.now()), Math.min(...remaining, 2_147_483_647));
    return () => window.clearTimeout(timer);
  }, [now, shares]);

  function createShare() {
    return submission.run(async () => {
      const isCurrent = requests.begin('write');
      setError(undefined);
      setLink(undefined);
      try {
        const share = await reportingApi.createSnapshotShare(snapshotId, {
          allowedViewType: viewType,
          ...(hours ? { expiresAt: new Date(Date.now() + hours * 3_600_000).toISOString() } : {})
        });
        if (!isCurrent()) return;
        if (share.snapshotId !== snapshotId || share.allowedViewType !== viewType || !share.token || share.status !== 'ACTIVE'
          || !(Date.parse(share.expiresAt) > Date.now())) {
          throw new Error('未能获取当前快照的有效链接，请先刷新分享记录。');
        }
        created.current += 1;
        setNow(Date.now());
        setLink({ id: share.id, expiresAt: share.expiresAt, url: shareBasePath + encodeURIComponent(share.token) });
        setShares(current => [{ ...share, token: undefined }, ...current.filter(item => item.id !== share.id)]);
      } catch (caught) {
        if (isCurrent()) setError(caught instanceof Error ? caught.message : '分享创建失败');
      }
    });
  }

  function revoke(share: ReportSnapshotShareView) {
    return confirm({
      title: '撤销此分享链接？',
      content: `撤销后，持有链接的人将无法再通过此链接查看快照 ${snapshotId}。`,
      danger: true, okText: '确认撤销',
      onConfirm: () => submission.run(async () => {
        const isCurrent = requests.begin('write');
        const revoked = await reportingApi.revokeSnapshotShare(snapshotId, share.id, share.versionNo);
        if (!isCurrent()) return;
        if (revoked.id !== share.id || revoked.snapshotId !== snapshotId || revoked.status !== 'REVOKED') {
          throw new Error('撤销结果与当前分享记录不一致');
        }
        requests.invalidate('list');
        setLoading(false);
        setError(undefined);
        setShares(current => current.map(item => item.id === share.id ? revoked : item));
        setLink(previous => previous?.id === share.id ? undefined : previous);
        void message.success('分享已撤销');
      }),
      getErrorMessage: () => '撤销失败，请刷新记录后重试。'
    });
  }

  async function copy() {
    if (!link || Date.parse(link.expiresAt) <= Date.now()) return;
    try {
      await navigator.clipboard.writeText(link.url);
      void message.success('分享链接已复制');
    } catch {
      input.current?.select();
      void message.warning('已选中链接，请手动复制。');
    }
  }

  return <DetailDrawer open title="报表分享" width={520} closable={!submission.pending}
    maskClosable={!submission.pending} keyboard={!submission.pending} onClose={onClose}
    footer={<Button autoInsertSpace={false} aria-label="关闭" disabled={submission.pending} onClick={onClose}>关闭</Button>}>
    <section className="report-share" aria-label="快照分享设置">
      <div>
        <Typography.Text strong>快照 {snapshotId} · {viewType === 'CUSTOM' ? '自定义页面' : '工作簿'}</Typography.Text>
        <p>有效期内，任何持有链接的人都能查看本次结果。请确认分享范围，按需选择有效期。</p>
      </div>
      <Form layout="vertical" component="div">
        <Form.Item label="链接有效期">
          <Radio.Group aria-label="链接有效期" disabled={submission.pending} value={hours ?? 0}
            onChange={event => setHours(event.target.value || undefined)}
            options={[{ value: 1, label: '1 小时' }, { value: 24, label: '1 天' }, { value: 0, label: '7 天' }]} />
        </Form.Item>
        <Button type="primary" aria-label="创建分享链接" loading={submission.pending} disabled={submission.pending}
          onClick={() => void createShare()}>创建分享链接</Button>
      </Form>
      {error && <Alert type="error" showIcon message={error} />}
      {link && Date.parse(link.expiresAt) > now && <div className="report-share-link">
        <Typography.Text strong role="status">已创建链接，有效至 {formatDateTime(link.expiresAt)}</Typography.Text>
        <Space.Compact block>
          <Input ref={input} aria-label="分享链接" readOnly value={link.url} onFocus={event => event.target.select()} />
          <Button icon={<CopyOutlined aria-hidden />} aria-label="复制分享链接" onClick={() => void copy()}>复制</Button>
        </Space.Compact>
        <Typography.Text type="secondary">请在关闭前复制，历史记录不显示完整链接。</Typography.Text>
      </div>}
      <div className="report-share-heading">
        <Typography.Text strong>分享记录</Typography.Text>
        <Button type="text" icon={<ReloadOutlined aria-hidden />} aria-label="刷新分享记录"
          disabled={submission.pending} loading={loading} onClick={() => void reload()}>刷新</Button>
      </div>
      {listError && <Alert type="error" showIcon message={listError} />}
      <Spin spinning={loading}>
        {shares.length === 0
          ? (!loading && !listError ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无分享记录" /> : null)
          : <ul>{shares.map(share => {
            const expired = !(Date.parse(share.expiresAt) > now);
            const active = share.status === 'ACTIVE' && !expired;
            return <li key={share.id}>
              <div>
                <Tag color={active ? 'green' : 'default'}>{share.status === 'REVOKED' ? '已撤销' : expired ? '已过期' : '生效中'}</Tag>
                {share.shareCode} · {share.id}
                <p>到期时间 {formatDateTime(share.expiresAt)}</p>
              </div>
              {active && <Button type="text" danger disabled={submission.pending || loading} onClick={() => void revoke(share)}>撤销分享</Button>}
            </li>;
          })}</ul>}
      </Spin>
      {nextPage && <Button disabled={loading || submission.pending} onClick={() => void reload(nextPage)}>加载更多分享记录</Button>}
    </section>
  </DetailDrawer>;
}
