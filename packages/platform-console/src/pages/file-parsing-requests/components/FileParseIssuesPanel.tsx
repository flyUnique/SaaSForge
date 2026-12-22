import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { Card, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';

import type { FileParseIssue } from '../../../entities/file-parsing/types';

type FileParseIssuesPanelProps = {
  issues: FileParseIssue[];
};

const issueCodeSemantics: Record<string, string> = {
  LOW_CONFIDENCE: '置信度低',
  FILE_PARSE_LOW_CONFIDENCE: '文件解析置信度低',
  FILE_PARSE_PDF_ENCRYPTED: 'PDF 已加密',
  FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED: 'PDF 页数超限',
  FILE_PARSE_PDF_RENDER_REQUIRES_REMOTE: 'PDF 需要远程渲染'
};

const issueSeverityLabels: Record<string, string> = {
  INFO: '提示',
  WARNING: '警告',
  BLOCKING: '阻塞'
};

export function FileParseIssuesPanel({ issues }: FileParseIssuesPanelProps) {
  const columns: ColumnsType<FileParseIssue> = [
    {
      title: '问题编码',
      dataIndex: 'issueCode',
      width: 180
    },
    {
      title: '问题说明', key: 'meaning',
      dataIndex: 'issueCode',
      width: 180,
      render: (value: string) => issueCodeSemantics[value] ?? '-'
    },
    {
      title: '级别',
      dataIndex: 'severity',
      width: 110,
      render: (value: string) => issueSeverityLabels[value] ?? value
    },
    {
      title: '是否阻塞',
      dataIndex: 'blocking',
      width: 110,
      render: (value: boolean) => value ? <Tag color="red">是</Tag> : '否'
    },
    {
      title: '可重试',
      dataIndex: 'retryable',
      width: 100,
      render: (value: boolean) => value ? '是' : '否'
    },
    {
      title: '关联记录',
      key: 'ref',
      width: 260,
      render: (_, issue) => [
        issue.groupId ? `分组 ${issue.groupId}` : undefined,
        issue.artifactId ? `工件 ${issue.artifactId}` : undefined,
        issue.candidateItemId ? `候选项 ${issue.candidateItemId}` : undefined
      ].filter(Boolean).join(' / ') || '-'
    },
    {
      title: '安全消息',
      dataIndex: 'safeMessage'
    }
  ];

  return (
    <Card size="small" title="问题">
      <ResponsiveTable
        recordLayout={{ title: 'issueCode', status: 'severity', fields: ['meaning', 'safeMessage', 'blocking', 'retryable'] }}
        size="small"
        rowKey="issueId"
        columns={columns}
        dataSource={issues}
        pagination={false}
        scroll={{ x: 1160 }}
      />
    </Card>
  );
}
