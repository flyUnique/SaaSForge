import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Card, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type { FileParseGroup } from '../../../entities/file-parsing/types';
import { FileParseSafeSummary } from './FileParseSafeSummary';

type FileParseGroupsPanelProps = {
  groups: FileParseGroup[];
};

export function FileParseGroupsPanel({ groups }: FileParseGroupsPanelProps) {
  const columns: ColumnsType<FileParseGroup> = [
    {
      title: '分组编码',
      dataIndex: 'groupCode',
      width: 180
    },
    {
      title: '类型',
      dataIndex: 'groupType',
      width: 140
    },
    {
      title: '顺序',
      dataIndex: 'groupOrder',
      width: 90
    },
    {
      title: '状态',
      dataIndex: 'state',
      width: 130,
      render: (state: string) => <Tag>{state}</Tag>
    },
    {
      title: '置信度',
      dataIndex: 'confidence',
      width: 100,
      render: (value?: number) => value ?? '-'
    },
    {
      title: '安全摘要',
      dataIndex: 'safeSummary',
      render: (_, group) => <FileParseSafeSummary value={group.safeSummary} />
    }
  ];

  return (
    <Card size="small" title="分组">
      <ResponsiveTable
        recordLayout={{ title: 'groupCode', status: 'state' }}
        size="small"
        rowKey="groupId"
        columns={columns}
        dataSource={groups}
        pagination={false}
        scroll={{ x: 900 }}
      />
    </Card>
  );
}
