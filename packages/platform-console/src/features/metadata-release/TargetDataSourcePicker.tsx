import { Alert, Button, Input, List, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import { captureDataSourceConfigRevision, listExchangeDataSources } from '../../shared/api/dataExchangeApi';
import type { ExchangeDataSource } from '../../shared/api/dataExchangeApi';
import { usePermission } from '../permissions/usePermission';
import { isPublishedPlatformDataSource } from './targetDataSources';

export function TargetDataSourcePicker({ onFixed, onSelectionChanged, disabled }: {
  disabled?: boolean;
  onFixed: (targetResourceVersionId: string, configRevisionId: string) => void;
  onSelectionChanged?: () => void;
}) {
  const canRead = usePermission(['data-exchange:data-source:read']);
  const canCapture = usePermission(['data-exchange:data-source:update']);
  const [sources, setSources] = useState<ExchangeDataSource[]>([]);
  const [selected, setSelected] = useState<ExchangeDataSource>();
  const [loading, setLoading] = useState(false);
  const [capturing, setCapturing] = useState(false);
  const [error, setError] = useState<string>();
  const requestSeq = useRef(0);
  const captureSeq = useRef(0);

  useEffect(() => {
    if (!canRead) return;
    void search('');
    return () => { requestSeq.current += 1; captureSeq.current += 1; };
  }, [canRead]);

  async function search(keyword: string) {
    const seq = ++requestSeq.current;
    setLoading(true);
    setError(undefined);
    try {
      const page = await listExchangeDataSources({ pageNo: 1, pageSize: 50, keyword: keyword.trim() });
      if (seq !== requestSeq.current) return;
      setSources(page.items.filter(isPublishedPlatformDataSource));
    } catch (caught) {
      if (seq === requestSeq.current) setError(messageOf(caught, '目标数据源加载失败'));
    } finally {
      if (seq === requestSeq.current) setLoading(false);
    }
  }

  async function capture() {
    const versionId = selected?.currentPublishedVersionId;
    if (disabled || capturing || !versionId || !canCapture) return;
    const seq = ++captureSeq.current;
    setCapturing(true);
    setError(undefined);
    try {
      const revision = await captureDataSourceConfigRevision(versionId);
      if (seq === captureSeq.current) onFixed(versionId, revision.revisionId);
    } catch (caught) {
      if (seq === captureSeq.current) setError(messageOf(caught, '固定目标配置失败'));
    } finally {
      if (seq === captureSeq.current) setCapturing(false);
    }
  }

  if (!canRead || !canCapture) {
    return <Alert type="info" message="选择目标数据源需要数据源读取和维护权限" />;
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Typography.Text type="secondary">只列出目标服务中已发布且启用的平台数据源。连接配置由目标服务保存。</Typography.Text>
      <Input.Search disabled={disabled} aria-label="搜索目标数据源" placeholder="按数据源编码搜索" loading={loading}
        onSearch={(keyword) => {
          captureSeq.current += 1;
          if (selected) onSelectionChanged?.();
          setSelected(undefined);
          setCapturing(false);
          void search(keyword);
        }} />
      {error && <Alert type="error" showIcon message={error} />}
      <List size="small" bordered dataSource={sources} locale={{ emptyText: '没有可用的目标平台数据源' }}
        renderItem={(source) => (
          <List.Item actions={[<Button disabled={disabled} key="select" type={selected?.id === source.id ? 'primary' : 'link'}
            onClick={() => {
              if (selected?.id !== source.id) {
                captureSeq.current += 1;
                setCapturing(false);
                onSelectionChanged?.();
              }
              setSelected(source);
            }} aria-label={`选择 ${source.dataSourceCode}`}>
            选择
          </Button>]}>
            <List.Item.Meta title={source.dataSourceCode}
              description={`已发布版本 ${source.currentPublishedVersionId}`} />
          </List.Item>
        )} />
      <Button disabled={disabled || !selected} loading={capturing} onClick={() => void capture()}>固定当前配置</Button>
    </Space>
  );
}

function messageOf(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback;
}
