import { releaseStatusLabel, scopeLabels, stateLabels } from './agentEnumLabels';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { Button, Descriptions, Space } from 'antd';
import type { AgentDefinitionDetail, AgentReleaseDetail } from '../../entities/agent/types';
import { PermissionGate } from '../permissions/PermissionGate';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
export function DefinitionDetailDrawer({
  detail,
  actionKey,
  onClose,
  onPublish,
  onPublished
}: {
  detail: AgentDefinitionDetail | null;
  actionKey?: string;
  onClose: () => void;
  onPublished?: () => void;
  onPublish: (release: AgentReleaseDetail) => Promise<void>;
}) {
  return (
    <Drawer
      title="Agent Definition 详情"
      open={detail !== null}
      width={736}
      onClose={onClose}
      destroyOnHidden
    >
      {detail ? (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <MetadataVersionsAction identity={{ scope: detail.definition.metadataScope, resourceType: 'AGENT_RELEASE', resourceKey: detail.definition.definitionId }} onPublished={onPublished} />
          <Descriptions bordered size="small" column={2}>
            <Descriptions.Item label="Definition ID">{detail.definition.definitionId}</Descriptions.Item>
            <Descriptions.Item label="Code">{detail.definition.code}</Descriptions.Item>
            <Descriptions.Item label="名称">{detail.definition.name}</Descriptions.Item>
            <Descriptions.Item label="范围">{scopeLabels[detail.definition.metadataScope]}</Descriptions.Item>
            <Descriptions.Item label="状态">{stateLabels[detail.definition.status]}</Descriptions.Item>
            <Descriptions.Item label="版本">{detail.definition.versionNo}</Descriptions.Item>
          </Descriptions>
          <DataTableShell
            recordLayout={{ title: 'releaseNo', showTitleLabel: true, status: 'status', fields: ['releaseId', 'model', 'risk'] }}
            title="Release"
            columns={[
              { title: 'Release ID', dataIndex: 'releaseId', width: 140 },
              { title: 'No', dataIndex: 'releaseNo', width: 70 },
              { title: '状态', dataIndex: 'status', width: 100, render: releaseStatusLabel },
              {
                title: '模型',
                key: 'model',
                width: 160,
                render: (_, release) => release.content.modelProfileCode
              },
              {
                title: '风险',
                key: 'risk',
                width: 160,
                render: (_, release) => release.content.minimumRiskLevel
              },
              {
                title: '操作',
                key: 'actions',
                width: 110,
                render: (_, release) => (
                  <PermissionGate permissions={['agent:definition:publish']}>
                    <Button
                      type="link"
                      size="small"
                      disabled={release.status !== 'STAGED'}
                      loading={actionKey === `release:publish:${release.releaseId}`}
                      onClick={() => void onPublish(release)}
                    >
                      发布
                    </Button>
                  </PermissionGate>
                )
              }
            ]}
            dataSource={detail.releases.map((release) => ({ ...release, id: release.releaseId }))}
            emptyText="暂无 Release"
            scrollX={800}
          />
          <DataTableShell
            recordLayout={{ title: 'aliasCode', showTitleLabel: true, status: 'status' }}
            title="Alias"
            columns={[
              { title: 'Alias', dataIndex: 'aliasCode', width: 160 },
              { title: 'Release ID', dataIndex: 'releaseId', width: 160 },
              { title: '状态', dataIndex: 'status', width: 120, render: (value: string) => stateLabels[value] ?? value },
              { title: '版本', dataIndex: 'versionNo', width: 100 }
            ]}
            dataSource={detail.aliases.map((alias) => ({ ...alias, id: alias.aliasId }))}
            emptyText="暂无 Alias"
            scrollX={600}
          />
        </Space>
      ) : null}
    </Drawer>
  );
}
