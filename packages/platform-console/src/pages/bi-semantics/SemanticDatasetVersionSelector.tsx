import { usePagedCatalog } from '../../shared/hooks/usePagedCatalog';
import type { PageResult } from '../../shared/api/pageTypes';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { Alert, Card, Space, Typography , Select } from 'antd';
import { useCallback, useEffect, useState } from 'react';

import type { BiDatasetSummary, BiDatasetVersion } from '../../entities/bi/catalogTypes';
import { getDatasetVersion, listDatasets } from '../../shared/api/biApi';

type SemanticDatasetVersionSelectorProps = {
  initialDatasetVersionId?: string;
  onLoaded: (version: BiDatasetVersion | undefined) => void;
};

export function SemanticDatasetVersionSelector({
  initialDatasetVersionId,
  onLoaded
}: SemanticDatasetVersionSelectorProps) {
  const requests = useRequestEpoch();
  const [datasetPage, setDatasetPage] = useState<PageResult<BiDatasetSummary>>();
  const search = usePagedCatalog(datasetPage, query => listDatasets({ ...query, enabled: true, versionStatus: 'PUBLISHED' }), item => item.datasetId, '数据集');
  const datasets = search.items.filter(item => item.currentPublishedVersionId);
  const [datasetVersionId, setDatasetVersionId] = useState(initialDatasetVersionId ?? '');
  const [loadedVersion, setLoadedVersion] = useState<BiDatasetVersion>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);

  const loadDatasetVersion = useCallback(async (versionId: string) => {
    const isCurrent = requests.begin('loadDatasetVersion');
    const trimmed = versionId.trim();
    if (!trimmed) {
      setError('请选择 Dataset');
      setLoadedVersion(undefined);
      onLoaded(undefined);
      return;
    }
    setLoading(true);
    setError(undefined);
    try {
      const version = await getDatasetVersion(trimmed);
      if (!isCurrent()) return;
      if (version.status !== 'PUBLISHED') {
        setError('请选择已发布 Dataset Version');
        setLoadedVersion(undefined);
        onLoaded(undefined);
        return;
      }
      setLoadedVersion(version);
      onLoaded(version);
    } catch (caught) {
      if (!isCurrent()) return;
      setError(caught instanceof Error ? caught.message : 'Dataset Version 加载失败');
      setLoadedVersion(undefined);
      onLoaded(undefined);
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, onLoaded]);

  useEffect(() => {
    let alive = true;
    async function loadDatasets() {
      setLoading(true);
      try {
        const page = await listDatasets({
          pageNo: 1,
          pageSize: 50,
          enabled: true,
          versionStatus: 'PUBLISHED'
        });
        if (alive) {
          setDatasetPage(page);
        }
      } catch (caught) {
        if (alive) {
          setError(caught instanceof Error ? caught.message : 'Dataset 列表加载失败');
        }
      } finally {
        if (alive) {
          setLoading(false);
        }
      }
    }
    void loadDatasets();
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    if (initialDatasetVersionId) {
      void loadDatasetVersion(initialDatasetVersionId);
    }
  }, [initialDatasetVersionId, loadDatasetVersion]);

  return (
    <Card title="选择已发布 Dataset">
      <Space direction="vertical" size={12} style={{ width: '100%' }}>
        {error && <Alert type="error" showIcon message={error} />}
        <Select {...search.selectProps} style={{ width: 220, maxWidth: '100%' }} placeholder="请选择Dataset"
          aria-label="Dataset"
          value={datasetVersionId || undefined}
          disabled={loading}
          allowClear
              onChange={(nextValue: string | undefined) => {
                const value = nextValue ?? '';
            setDatasetVersionId(value);
            void loadDatasetVersion(value);
          }}
        >
          {datasets.map((dataset) => (
            <Select.Option label={[dataset.name, " (", dataset.code, ")"].join('')}
              key={dataset.currentPublishedVersionId ?? dataset.datasetId}
              value={dataset.currentPublishedVersionId ?? ''}
            >
              {dataset.name} ({dataset.code})
            </Select.Option>
          ))}
          {!search.selectProps.searchValue && initialDatasetVersionId && loadedVersion?.versionId === initialDatasetVersionId && !datasets.some((dataset) => dataset.currentPublishedVersionId === initialDatasetVersionId) && (
            <Select.Option label={["URL Dataset Version ", initialDatasetVersionId].join('')} value={initialDatasetVersionId}>URL Dataset Version {initialDatasetVersionId}</Select.Option>
          )}
        </Select>
        {search.footer}
        {loadedVersion && (
          <Typography.Text type="secondary">
            已加载 Dataset Version {loadedVersion.versionId}，Revision {loadedVersion.revisionNo}
          </Typography.Text>
        )}
      </Space>
    </Card>
  );
}
