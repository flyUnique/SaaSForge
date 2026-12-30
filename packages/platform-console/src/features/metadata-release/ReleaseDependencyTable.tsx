import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type { ArtifactRef, PortableArtifact } from '../../shared/api/metadataReleaseApi';
import { releaseDisplayCode } from './releaseResourceAdapters';
import { requirementNames } from './environmentRequirementLabel';
import './ReleaseDependencyTable.css';

function artifactIdentity(ref: ArtifactRef): string {
  return JSON.stringify([
    ref.key.resourceType, ref.key.metadataScope, ref.key.appCode ?? null, ref.key.tenantCode ?? null,
    ref.key.resourceCode, ref.originDomain, ref.version, ref.portableDigest
  ]);
}

export function ReleaseDependencyTable({ artifacts }: { artifacts: PortableArtifact[] }) {
  const name = requirementNames(artifacts.flatMap(item => item.environmentRequirements));
  const columns: ColumnsType<PortableArtifact> = [
    {
      title: '资源', key: 'resource',
      width: 260,
      render: (_, item) => (
        <>
          <Typography.Text strong>{releaseDisplayCode(item.ref.key)}</Typography.Text>
          <br />
          <Typography.Text type="secondary">{item.ref.key.resourceType} · {item.ref.version}</Typography.Text>
          <br />
          <Typography.Text type="secondary">
            {[item.ref.key.metadataScope, item.ref.key.appCode, item.ref.key.tenantCode].filter(Boolean).join(' · ')}
          </Typography.Text>
        </>
      )
    },
    {
      title: '依赖（先安装）', key: 'dependencies',
      width: 240,
      render: (_, item) => item.dependencies.length === 0
        ? <Typography.Text type="secondary">无</Typography.Text>
        : item.dependencies.map((dependency) => (
          <Tag key={artifactIdentity(dependency)}>
            {releaseDisplayCode(dependency.key)}@{dependency.version}
          </Tag>
        ))
    },
    {
      title: '环境依赖', key: 'environment',
      width: 200,
      render: (_, item) => item.environmentRequirements.length === 0
        ? <Typography.Text type="secondary">无</Typography.Text>
        : item.environmentRequirements.map((requirement) => <Tag color="orange" key={requirement.logicalKey} title={requirement.logicalKey}>{name(requirement.logicalKey)}</Tag>)
    },
    {
      title: '能力要求', key: 'capabilities',
      width: 200,
      render: (_, item) => item.capabilities.length === 0
        ? <Typography.Text type="secondary">无</Typography.Text>
        : item.capabilities.map((capability) => <Tag color="blue" key={`${capability.kind}:${capability.code}:${capability.contractVersion}`}>{capability.code}:{capability.contractVersion}</Tag>)
    }
  ];

  return (
    <>
      {artifacts.some((item) => item.environmentRequirements.length > 0) && (
        <Alert type="info" showIcon message="环境相关依赖需要在目标服务创建或修改配置修订，再将逻辑依赖绑定到该修订。" style={{ marginBottom: 12 }} />
      )}
      <ResponsiveTable className="release-dependency-table" rowKey={(item) => artifactIdentity(item.ref)}
        size="small" tableLayout="fixed" scroll={{ x: 900 }}
        pagination={{ pageSize: 10, showSizeChanger: false }} columns={columns} dataSource={artifacts} />
    </>
  );
}
