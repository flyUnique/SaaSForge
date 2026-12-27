import { CopyableText } from '../../../shared/design/CopyableText';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { Descriptions, Tag } from 'antd';
import type { ReactNode } from 'react';

import type { BiId, BiVersionNo } from '../../../entities/bi/commonTypes';

type BiResourceDetail = {
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  versionNo: BiVersionNo;
};

type BiResourceDetailDrawerProps<T extends BiResourceDetail> = {
  resourceLabel: string;
  resource?: T;
  open: boolean;
  onClose: () => void;
  extraItems?: Array<{ key: string; label: string; children: ReactNode }>;
};

export function BiResourceDetailDrawer<T extends BiResourceDetail>({
  resourceLabel,
  resource,
  open,
  onClose,
  extraItems = []
}: BiResourceDetailDrawerProps<T>) {
  return (
    <Drawer
      title={`${resourceLabel}详情`}
      open={open}
      onClose={onClose}
      width={378}
      destroyOnClose
    >
      {resource && (
        <Descriptions
          column={1}
          bordered
          size="small"
          items={[
            { key: 'name', label: '名称', children: resource.name },
            { key: 'code', label: '编码', children: resource.code },
            { key: 'description', label: '说明', children: resource.description || '无' },
            {
              key: 'published',
              label: '当前发布版本 ID',
              children: resource.currentPublishedVersionId
                ? <CopyableText label="当前发布版本 ID" value={resource.currentPublishedVersionId} />
                : '无'
            },
            {
              key: 'enabled',
              label: '启用状态',
              children: <Tag color={resource.enabled ? 'green' : 'default'}>{resource.enabled ? '已启用' : '已停用'}</Tag>
            },
            { key: 'versionNo', label: '资源版本号', children: resource.versionNo },
            ...extraItems
          ]}
        />
      )}
    </Drawer>
  );
}
