import { CopyableText } from '../../../shared/design/CopyableText';
import { Space, Tag } from 'antd';

export type AnalyticsResourceStateProps = {
  enabled: boolean;
  publishedVersionId?: string | null;
  draftStatus?: string | null;
};

export function AnalyticsResourceState({
  enabled,
  publishedVersionId,
  draftStatus
}: AnalyticsResourceStateProps) {
  return (
    <Space size={8} wrap>
      <Tag color={enabled ? 'success' : 'default'}>{enabled ? '已启用' : '已停用'}</Tag>
      {publishedVersionId ? (
        <span>已发布版本 ID <CopyableText label="已发布版本 ID" value={publishedVersionId} /></span>
      ) : <Tag>未发布</Tag>}
      {draftStatus === 'DRAFT' ? <Tag color="processing">有草稿</Tag> : null}
    </Space>
  );
}
