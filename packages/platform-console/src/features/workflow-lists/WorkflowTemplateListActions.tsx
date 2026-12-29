import { CopyOutlined, DownloadOutlined, MoreOutlined, UploadOutlined } from '@ant-design/icons';
import { Space } from 'antd';
import { ActionMenu, type ActionMenuItem } from '../../shared/design/ActionMenu';
import { Link } from 'react-router-dom';

import type { WorkflowTemplateSummary } from '../../entities/workflow/types';
import { ApiError } from '../../shared/api/httpClient';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePermission } from '../permissions/usePermission';
import { WorkflowTemplateCopyOutcomeUnknownError } from './copyWorkflowTemplateAsDraft';

type Props = {
  template: WorkflowTemplateSummary;
  designerPath: string;
  returnTo: string;
  busy: boolean;
  onCopy: () => Promise<void>;
  onExport: () => Promise<void>;
  onPublish: () => Promise<void>;
  onArchive: () => Promise<void>;
};

export function WorkflowTemplateListActions({ template, designerPath, returnTo, busy, onCopy, onExport, onPublish, onArchive }: Props) {
  const confirmAction = useConfirmAction();
  const canEdit = usePermission(['workflow:template:edit']);
  const canPublish = usePermission(['workflow:template:publish']);
  const target = `${template.flowName || template.flowCode} v${template.latestVersion}`;
  const items: ActionMenuItem[] = [];

  if (canEdit) {
    items.push(
      { key: 'copy', label: '复制草稿', icon: <CopyOutlined />, onClick: () => {
        void confirmAction({
          title: `确认复制 ${target} 为新草稿？`, content: '新草稿可独立编辑，原版本保持不变。',
          okText: '确定复制', onConfirm: onCopy,
          canRetry: error => !(error instanceof WorkflowTemplateCopyOutcomeUnknownError),
          getErrorMessage: error => error instanceof WorkflowTemplateCopyOutcomeUnknownError ? error.message : '工作流模板复制失败'
        });
      } },
      { key: 'export', label: '导出', icon: <DownloadOutlined />, onClick: () => void onExport() }
    );
  }
  if (canPublish) {
    items.push(
      { key: 'publish', label: '发布', icon: <UploadOutlined />, disabled: template.latestStatus !== 'DRAFT', onClick: () => {
        void confirmAction({
          title: `确认发布 ${target}？`, content: '发布后该版本将用于新启动的流程，已有运行实例继续使用原发布版本。',
          okText: '确定发布', onConfirm: onPublish,
          getErrorMessage: error => error instanceof Error ? error.message : '工作流模板发布失败'
        });
      } },
      { key: 'archive', label: '归档', danger: true, disabled: template.latestStatus !== 'PUBLISHED', onClick: () => {
        void confirmAction({
          title: `确认归档 ${target}？`, content: '归档后该版本不能用于新启动的流程。请先确认该版本的实例已全部结束。',
          okText: '确定归档', danger: true, onConfirm: onArchive,
          getErrorMessage: error => error instanceof ApiError && error.code === 'WORKFLOW_TEMPLATE_IN_USE'
            ? '该版本仍有运行中的工作流，暂时无法归档' : '工作流模板归档失败'
        });
      } }
    );
  }

  return (
    <Space size={12}>
      {canEdit || canPublish ? (
        <Link to={designerPath} data-list-entry={designerPath} state={{ returnTo }}>
          {canEdit && template.latestStatus === 'DRAFT' ? '编辑草稿' : '查看模板'}
        </Link>
      ) : null}
      {items.length ? (
        <ActionMenu items={items} disabled={busy} type="text" size="small" icon={<MoreOutlined />}
          aria-label={`更多操作：${template.flowName || template.flowCode}`} loading={busy}>更多</ActionMenu>
      ) : null}
    </Space>
  );
}
