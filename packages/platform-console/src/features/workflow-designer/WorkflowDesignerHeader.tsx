import { ArrowLeftOutlined, CheckCircleOutlined, CopyOutlined, ExclamationCircleOutlined, QuestionCircleOutlined, SaveOutlined, UploadOutlined } from '@ant-design/icons';
import { Alert, Button, Descriptions, Input, Modal, Space, Tag, Typography } from 'antd';
import { useState } from 'react';

import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { PermissionGate } from '../permissions/PermissionGate';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';

import './WorkflowDesignerHeader.css';

type WorkflowDesignerHeaderProps = {
  document: WorkflowDesignerDocument;
  editable: boolean;
  dirty: boolean;
  saving: boolean;
  validating: boolean;
  publishing: boolean;
  confirmingPublish: boolean;
  copying: boolean;
  loading: boolean;
  publishCandidate?: WorkflowTemplateDetail;
  onBack: () => void;
  onNameChange: (value: string) => void;
  onCheck: () => void;
  issueCount: number;
  onShowIssues: () => void;
  onConnect: () => void;
  onSave: () => void;
  onPreparePublish: () => void;
  onConfirmPublish: () => void;
  onCancelPublish: () => void;
  onCopy: () => void;
};

const ownerScopeLabels = { APP: '应用共享', TENANT: '当前租户' } as const;
const templateStatusLabels = { DRAFT: '草稿', PUBLISHED: '已发布', ARCHIVED: '已归档' } as const;
const templateStatusColors = { DRAFT: 'processing', PUBLISHED: 'success', ARCHIVED: 'default' } as const;

export function WorkflowDesignerHeader({
  document, editable, dirty, saving, validating, publishing, confirmingPublish, copying, loading,
  publishCandidate, onBack, onNameChange, onCheck, onConnect, onSave, onPreparePublish, onConfirmPublish,
  onCancelPublish, onCopy, issueCount, onShowIssues
}: WorkflowDesignerHeaderProps) {
  const [helpOpen, setHelpOpen] = useState(false);
  const isDraft = document.status === 'DRAFT';
  const busy = saving || validating || publishing || copying || loading;
  const saveStatus = saving ? '保存中' : confirmingPublish ? '发布中' : publishCandidate ? '等待发布确认' : publishing ? '准备发布中' : dirty ? '未保存' : '已保存';

  return (
    <>
      <section className="workflow-designer-header" aria-label="流程设计工具栏">
        <h1 className="console-visually-hidden">流程设计 · {document.flowName || '未命名流程'}</h1>
        <Button type="text" icon={<ArrowLeftOutlined />} aria-label="返回" title="返回模板列表" onClick={onBack} />
        <Input
          aria-label="流程名称"
          title={document.flowName}
          className="workflow-designer-header__name"
          variant="borderless"
          value={document.flowName}
          disabled={!editable}
          onChange={(event) => onNameChange(event.target.value)}
        />
        <Tag aria-label="模板范围">{ownerScopeLabels[document.metadataScope]}</Tag>
        <span className="workflow-designer-header__version">v{document.version}</span>
        <Tag color={templateStatusColors[document.status]}>{templateStatusLabels[document.status]}</Tag>
        {isDraft ? <span className="workflow-designer-header__save-state" role="status">{saveStatus}</span> : null}
        <div className="workflow-designer-header__actions">
          <Button type="text" icon={<QuestionCircleOutlined />} aria-label="使用帮助" title="使用帮助" onClick={() => setHelpOpen(true)} />
          <Button
            type="text"
            icon={<ExclamationCircleOutlined />}
            className="workflow-designer-header__issues"
            aria-label="查看检查结果"
            aria-description={issueCount ? `${issueCount} 项待检查` : undefined}
            title="查看检查结果"
            onClick={onShowIssues}
          >
            <span className="workflow-designer-header__issue-count" aria-hidden="true">{issueCount > 99 ? '99+' : issueCount || ''}</span>
          </Button>
          {isDraft ? (
            <>
              {editable && <Button disabled={busy} onClick={onConnect}>添加连线</Button>}
              <Button icon={<CheckCircleOutlined aria-hidden />} loading={validating} disabled={busy} onClick={onCheck}>检查问题</Button>
              <PermissionGate permissions={['workflow:template:edit']}>
                <Button icon={<SaveOutlined aria-hidden />} loading={saving} disabled={busy || !editable} onClick={onSave}>保存草稿</Button>
              </PermissionGate>
              <PermissionGate permissions={['workflow:template:publish']}>
                <Button type="primary" icon={<UploadOutlined aria-hidden />} loading={publishing && !publishCandidate} disabled={busy} onClick={onPreparePublish}>发布版本</Button>
              </PermissionGate>
            </>
          ) : (
            <PermissionGate permissions={['workflow:template:edit']}>
              <Button type="primary" icon={<CopyOutlined aria-hidden />} loading={copying} disabled={busy} onClick={onCopy}>创建新版本</Button>
            </PermissionGate>
          )}
        </div>
      </section>
      <Modal
        title="使用帮助"
        open={helpOpen}
        onCancel={() => setHelpOpen(false)}
        footer={<Button onClick={() => setHelpOpen(false)}>关闭帮助</Button>}
      >
        <Space direction="vertical" size={12}>
          <Typography.Text type="secondary">{document.flowCode} · {'图流程'}</Typography.Text>
          <Typography.Paragraph>修改顶部名称或选择步骤配置属性。未完成的配置也可以保存为草稿；检查通过后，确认版本摘要即可发布。</Typography.Paragraph>
          <Typography.Paragraph>已发布和已归档的版本仅供查看。创建新版本会复制完整配置为草稿，原版本保持不变。</Typography.Paragraph>
          <Typography.Paragraph>发布前会检查服务器版本是否已被其他人修改。发生冲突时保留本地草稿，请重新加载后合并修改；离开前请保存草稿。</Typography.Paragraph>
        </Space>
      </Modal>
      <Modal
        title="确认发布版本"
        open={Boolean(publishCandidate)}
        okText="确定发布"
        cancelText="继续编辑"
        confirmLoading={confirmingPublish}
        cancelButtonProps={{ disabled: confirmingPublish }}
        closable={!confirmingPublish}
        maskClosable={false}
        onOk={onConfirmPublish}
        onCancel={() => { if (!confirmingPublish) onCancelPublish(); }}
      >
        {publishCandidate ? (
          <Space direction="vertical" size={16} style={{ width: '100%' }}>
            <Alert type="success" showIcon message="草稿已保存，发布检查通过" />
            <Descriptions column={1} size="small" items={[
              { key: 'name', label: '流程名称', children: publishCandidate.flowName },
              { key: 'metadataScope', label: '范围', children: ownerScopeLabels[publishCandidate.metadataScope] },
              { key: 'version', label: '目标版本', children: `v${publishCandidate.version}` },
              { key: 'mode', label: '流程类型', children: '图流程' },
              { key: 'nodes', label: '配置摘要', children: `${publishCandidate.nodes.length} 个节点 · ${publishCandidate.graphDefinition.edges.length} 条${'连线'}` }
            ]} />
            <Typography.Text type="secondary">发布后此版本将只读。后续调整可通过创建新版本继续编辑。
              发布不会自动启动流程。按流程编码启动时，优先使用当前租户最新的已发布版本，找不到时才使用应用共享版本。</Typography.Text>
          </Space>
        ) : null}
      </Modal>
    </>
  );
}
