import { CopyableText } from '../../shared/design/CopyableText';
import { Alert, Button, Descriptions, Space, Spin, Typography } from 'antd';
import { useEffect, useState } from 'react';
import { getReleaseBundle, type ReleaseBundleView } from '../../shared/api/metadataReleaseApi';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { releaseDisplayCode } from './releaseResourceAdapters';
import { ReleaseDependencyTable } from './ReleaseDependencyTable';
import { ReleaseTargetPicker } from './ReleaseTargetPicker';
import { ReleasePushAction } from './ReleasePushAction';
import { useBundlePush } from './useBundlePush';
import { useReleaseBundleAccess, type ReleaseBundleAccess } from './useReleaseBundleAccess';
import { useReleaseTargetPages } from './useReleaseTargetPages';

type Props = {
  bundleId?: string;
  onClose: () => void;
  onPushed: () => void;
};

export function ReleaseBundleHistoryDrawer(props: Props) {
  const access = useReleaseBundleAccess();
  return <BundleHistory key={access.owner} access={access} {...props} />;
}

function BundleHistory({ bundleId, onClose, onPushed, access }: Props & { access: ReleaseBundleAccess }) {
  const [loaded, setLoaded] = useState<ReleaseBundleView>();
  const [retry, setRetry] = useState(0);
  const [error, setError] = useState<string>();
  const bundle = loaded?.bundleId === bundleId ? loaded : undefined;
  const pages = useReleaseTargetPages(Boolean(bundle), access);
  const submission = useBundlePush(bundle?.bundleId, access.canPush ? pages.selected : undefined, 'history', access.owner, onPushed);

  useEffect(() => {
    setLoaded(undefined);
    setError(undefined);
    if (!bundleId || access.unavailable) return;
    const controller = new AbortController();
    void getReleaseBundle(bundleId, controller.signal).then(saved => {
      if (controller.signal.aborted) return;
      if (saved.bundleId !== bundleId) throw new Error('发布包与所选记录不一致，请重试');
      setLoaded(saved);
    }).catch(caught => {
      if (!controller.signal.aborted) setError(caught instanceof Error ? caught.message : '发布包加载失败');
    });
    return () => controller.abort();
  }, [bundleId, access.unavailable, retry]);

  return <Drawer title="已保存发布包" width={960} open={Boolean(bundleId)}
    closable={!submission.pending} keyboard={!submission.pending} maskClosable={!submission.pending}
    onClose={() => { if (!submission.isLocked()) onClose(); }} destroyOnClose>
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {access.unavailable ? <Alert type="info" showIcon message={access.unavailable} /> : error ?
        <Alert type="error" showIcon message={error} action={
          <Button aria-label="重试加载发布包" onClick={() => setRetry(value => value + 1)}>重试</Button>} />
        : !bundle && <div role="status" aria-live="polite"><Spin /> 正在加载发布包…</div>}
      {bundle && <>
        <Descriptions size="small" bordered column={1}>
          <Descriptions.Item label="发布包 ID">{bundle.bundleId}</Descriptions.Item>
          <Descriptions.Item label="不可变摘要"><CopyableText code label="不可变摘要" value={bundle.bundle.bundleDigest} /></Descriptions.Item>
          <Descriptions.Item label="根资源">{bundle.bundle.roots.map(root => releaseDisplayCode(root.key)).join('、')}</Descriptions.Item>
          <Descriptions.Item label="资源数量">{bundle.bundle.artifacts.length}</Descriptions.Item>
        </Descriptions>
        <ReleaseDependencyTable artifacts={bundle.bundle.artifacts} />
        {access.canReadTargets ? <ReleaseTargetPicker pages={pages} disabled={submission.pending} />
          : <Typography.Text type="secondary">当前账号没有目标环境查看权限，无法选择推送目标。</Typography.Text>}
        <ReleasePushAction submission={submission} history />
      </>}
    </Space>
  </Drawer>;
}
