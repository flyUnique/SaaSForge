import { Alert, Button, Card, Collapse, Empty, Space, Spin, Tag, Typography } from 'antd';
import { useEffect, useState, useSyncExternalStore } from 'react';
import { getAuthSessionVersion, subscribeAuthSession } from '../../shared/api/authSessionStorage';
import { listReleaseResourceTypes } from '../../shared/api/metadataReleaseApi';
import type { ReleaseResourceType } from '../../shared/api/metadataReleaseApi';
import { releaseResourceLabel } from './releaseResourceAdapters';

type CatalogState = { scope: string; rows?: ReleaseResourceType[]; error?: string };
const scopeLabels = { APP: '应用共享', TENANT: '租户专属', GLOBAL: '显式全局' };

export function ReleaseTypeCatalog({ appId }: { appId: string }) {
  const session = useSyncExternalStore(subscribeAuthSession, getAuthSessionVersion, getAuthSessionVersion);
  const scope = `${appId}:${session ?? ''}`;
  const [state, setState] = useState<CatalogState>({ scope: '' });
  const [revision, setRevision] = useState(0);
  const current = state.scope === scope ? state : undefined;
  const loading = Boolean(appId && !current?.rows && !current?.error);

  useEffect(() => {
    let active = true;
    setState({ scope });
    if (appId) {
      listReleaseResourceTypes().then((rows) => {
        if (active && session === getAuthSessionVersion()) setState({ scope, rows });
      }).catch((error: unknown) => {
        if (active && session === getAuthSessionVersion()) {
          setState({ scope, error: error instanceof Error ? error.message : '发布能力目录读取失败' });
        }
      });
    }
    return () => { active = false; };
  }, [appId, scope, session, revision]);

  return <Card title="发布能力目录" extra={<Button disabled={!appId || loading} loading={loading}
    onClick={() => setRevision((value) => value + 1)}>{current?.error ? '重试' : '刷新目录'}</Button>}>
    <div aria-busy={loading}>
      {!appId ? <Typography.Text type="secondary">请选择应用后查看发布能力</Typography.Text>
        : loading ? <Spin size="small" aria-label="加载发布能力目录" />
          : current?.error ? <Alert type="error" showIcon message={current.error} />
            : !current?.rows?.length ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前环境尚未启用发布能力" />
              : <>
                <Typography.Paragraph type="secondary">当前环境已装配 {current.rows.length} 类发布能力。实际发布仍需完成原生校验、资源绑定与审批。</Typography.Paragraph>
                <Collapse items={[{ key: 'types', label: '查看能力与撤销限制', children:
                <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 18rem), 1fr))', gap: 12 }}>
                  {current.rows.map((item) => <Card key={item.resourceType} size="small">
                    <Space direction="vertical" size={8} style={{ width: '100%', wordBreak: 'break-word' }}>
                      <Typography.Text strong>{releaseResourceLabel(item.resourceType)}</Typography.Text>
                      <Space wrap>{item.scopes.map((value) => <Tag key={value}>{scopeLabels[value]}</Tag>)}</Space>
                      <Space wrap>
                        <Tag>{item.preparationMode === 'NATIVE_CANDIDATE' ? '原生候选版本' : '安装材料'}</Tag>
                        <Tag>{item.rollbackMode === 'NATIVE_GUARDED' ? '受控撤销' : '不支持撤销'}</Tag>
                      </Space>
                      <Typography.Text type="secondary">契约版本：{item.contractVersion}</Typography.Text>
                    </Space>
                  </Card>)}
                </div> }]} />
              </>}
    </div>
  </Card>;
}
