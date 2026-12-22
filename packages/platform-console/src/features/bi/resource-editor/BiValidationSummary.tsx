import { formatDateTime } from '../../../shared/utils/dateTime';
import { Alert, Space, Tag, Typography } from 'antd';

import type { BiValidationResult } from '../../../entities/bi/commonTypes';

type BiValidationSummaryProps = {
  validation?: BiValidationResult;
  modified?: boolean;
};

function describeIssue(value: unknown) {
  if (typeof value === 'string') {
    return { message: value, path: undefined };
  }
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    const issue = value as Record<string, unknown>;
    return {
      message: typeof issue.message === 'string' ? issue.message
        : typeof issue.code === 'string' ? issue.code : '校验未通过',
      path: typeof issue.path === 'string' ? issue.path : undefined
    };
  }
  return { message: '校验未通过', path: undefined };
}

export function BiValidationSummary({ validation, modified }: BiValidationSummaryProps) {
  if (modified) {
    return <Typography.Text role="status">已修改，需重新校验。请先保存草稿。</Typography.Text>;
  }
  if (!validation) {
    return <Space wrap role="status"><Typography.Text type="secondary">尚未校验</Typography.Text><Typography.Text type="secondary">请先校验通过再发布。</Typography.Text></Space>;
  }

  return (
    <Space direction="vertical" size={8} style={{ width: '100%' }}>
      <Space wrap>
        <Tag color={validation.valid ? 'green' : 'red'}>
          {validation.valid ? '校验通过' : '校验失败'}
        </Tag>
        <Typography.Text type="secondary">内容摘要 {validation.contentDigest}</Typography.Text>
      </Space>
      <Typography.Text type="secondary">校验时间：{formatDateTime(validation.validatedAt)}</Typography.Text>
      {validation.issues.length > 0 && (
        <Alert
          type="warning"
          showIcon
          message="校验问题"
          description={<ul style={{ margin: 0, paddingInlineStart: 20 }}>
            {validation.issues.map((rawIssue, index) => {
              const issue = describeIssue(rawIssue);
              return <li key={index}>
                {issue.message}
                {issue.path ? <Typography.Text type="secondary">（{issue.path}）</Typography.Text> : null}
              </li>;
            })}
          </ul>}
        />
      )}
    </Space>
  );
}
